package com.stratai.gym.saas.shared

import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.SQLException
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.flywaydb.core.api.callback.Callback
import org.flywaydb.core.api.callback.Context
import org.flywaydb.core.api.callback.Event
import org.slf4j.LoggerFactory

/**
 * Provisions the login password of the runtime role (`gym_app`) after every migration run. V1 creates the role
 * without a password and a migration must never carry a secret, so the deployment secret is applied here, as the
 * migration owner (`gym_owner`, which holds CREATEROLE and created the role, hence administers it).
 *
 * - Idempotent: it runs on every start, so a rotated secret takes effect on the next restart.
 * - By default never sends the plaintext: the server receives a SCRAM-SHA-256 verifier, so neither the statement log
 *   nor the catalog ever holds the password. Servers that refuse verifiers (Neon) need [AppPasswordFormat.PLAINTEXT],
 *   which is refused unless the client enforces TLS (sslmode) or the server reports a TLS session. The statement is
 *   composed by the server with `format('%I ... %L')`, so no value
 *   is ever spliced into SQL text by hand.
 * - Never logs the secret, and no failure message carries it.
 * - A role the owner may not alter (created by someone else, password managed by ops) is left untouched with a warning.
 *
 * @param role the runtime role whose password is managed.
 * @param password the secret; non-blank ASCII only (PostgreSQL normalises other characters differently from the JDK).
 * @param format what the `ALTER ROLE` statement carries: a client-side SCRAM verifier (default) or the secret itself.
 */
class AppRolePasswordCallback(
    private val role: String,
    password: String,
    private val format: AppPasswordFormat = AppPasswordFormat.SCRAM_VERIFIER,
) : Callback {

    /** The value placed in the statement: a verifier or, for [AppPasswordFormat.PLAINTEXT], the secret. */
    private val credential: String

    init {
        require(role.isNotBlank()) { "The application role name is blank" }
        require(password.isNotBlank() && password.all { it.code in PRINTABLE_ASCII }) {
            "The application role password must be non-blank printable ASCII"
        }
        credential = when (format) {
            AppPasswordFormat.SCRAM_VERIFIER -> scramVerifier(password)
            AppPasswordFormat.PLAINTEXT -> password
        }
    }

    override fun supports(event: Event, context: Context?): Boolean = event == Event.AFTER_MIGRATE

    /** Outside a transaction: a refused `ALTER ROLE` must not poison anything Flyway does next. */
    override fun canHandleInTransaction(event: Event, context: Context?): Boolean = false

    override fun handle(event: Event, context: Context) {
        val connection = context.connection
        try {
            if (format == AppPasswordFormat.PLAINTEXT && !isTlsEnforced(connection)) {
                throw IllegalStateException(
                    "Refusing to send the application role password in plaintext over a connection without TLS: " +
                        "use sslmode=require (or verify-full) in DB_URL, or switch ${AppPasswordFormat.PROPERTY} to scram-verifier",
                )
            }
            // The server builds the statement: format() quotes the identifier (%I) and the literal (%L), so nothing
            // is ever spliced into SQL by hand. The text it returns holds the credential, which is never logged.
            val statement = connection.prepareStatement("select format('alter role %I password %L', ?, ?)").use {
                it.setString(1, role)
                it.setString(2, credential)
                it.executeQuery().use { rs -> rs.next(); rs.getString(1) }
            }
            connection.createStatement().use { it.execute(statement) }
            log.info("Provisioned the login password of role {}", role)
        } catch (e: SQLException) {
            if (e.sqlState == INSUFFICIENT_PRIVILEGE) {
                log.warn("Role {} is not administered by the migration owner; its password was left untouched", role)
            } else {
                // SQL state only: the driver message is not guaranteed free of statement text.
                throw IllegalStateException("Could not provision the application role password (SQL state ${e.sqlState})")
            }
        }
    }

    /**
     * Plaintext is only sent when the hop from this client is encrypted. The decisive signal is the client's own
     * `sslmode`: with `require`, `verify-ca` or `verify-full` (or `ssl=true` without a weaker `sslmode`) pgjdbc
     * refuses to connect without TLS. The server's `pg_stat_ssl` is only an extra accept path (direct TLS to
     * Postgres): behind a TLS-terminating proxy (Neon, PgBouncer) the proxy-to-Postgres hop is not TLS, so the server
     * reports false for a session whose client connection is encrypted.
     */
    private fun isTlsEnforced(connection: java.sql.Connection): Boolean =
        clientEnforcesTls(connection.metaData?.url) || isTlsSession(connection)

    /** Whether the server reports this very session as TLS (`pg_stat_ssl`); false when it cannot tell. */
    private fun isTlsSession(connection: java.sql.Connection): Boolean =
        connection.createStatement().use {
            it.executeQuery(TLS_SESSION_QUERY).use { rs -> rs.next() && rs.getBoolean(1) }
        }

    override fun getCallbackName(): String = "AppRolePasswordCallback"

    private companion object {
        const val INSUFFICIENT_PRIVILEGE = "42501"
        const val TLS_SESSION_QUERY = "select coalesce((select ssl from pg_stat_ssl where pid = pg_backend_pid()), false)"
        val PRINTABLE_ASCII = 0x20..0x7E
        const val SCRAM_ITERATIONS = 4096
        const val SALT_BYTES = 16
        const val KEY_BITS = 256


        val log = LoggerFactory.getLogger(AppRolePasswordCallback::class.java)

        private val ENFORCING_SSL_MODES = setOf("require", "verify-ca", "verify-full")

        /** Reads `sslmode` / `ssl` from the query of a pgjdbc URL; true only when the driver refuses non-TLS. */
        fun clientEnforcesTls(jdbcUrl: String?): Boolean {
            val query = jdbcUrl?.substringAfter('?', "").orEmpty()
            val params = query.split('&').filter { it.contains('=') }
                .associate { it.substringBefore('=').lowercase() to it.substringAfter('=').lowercase() }
            val sslMode = params["sslmode"]
            return when {
                sslMode != null -> sslMode in ENFORCING_SSL_MODES
                else -> params["ssl"] == "true"
            }
        }

        /** RFC 5802 / PostgreSQL `SCRAM-SHA-256$<iterations>:<salt>$<StoredKey>:<ServerKey>`. */
        fun scramVerifier(password: String): String {
            val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
            val salted = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(PBEKeySpec(password.toCharArray(), salt, SCRAM_ITERATIONS, KEY_BITS)).encoded
            val clientKey = hmac(salted, "Client Key")
            val storedKey = MessageDigest.getInstance("SHA-256").digest(clientKey)
            val serverKey = hmac(salted, "Server Key")
            val b64 = Base64.getEncoder()
            return "SCRAM-SHA-256${'$'}$SCRAM_ITERATIONS:${b64.encodeToString(salt)}${'$'}" +
                "${b64.encodeToString(storedKey)}:${b64.encodeToString(serverKey)}"
        }

        private fun hmac(key: ByteArray, message: String): ByteArray =
            Mac.getInstance("HmacSHA256").run {
                init(SecretKeySpec(key, "HmacSHA256"))
                doFinal(message.toByteArray(Charsets.UTF_8))
            }
    }
}
