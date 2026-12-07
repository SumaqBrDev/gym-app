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
 * - Never sends the plaintext: the server receives a SCRAM-SHA-256 verifier, so neither the statement log nor the
 *   catalog ever holds the password. The verifier travels through a session setting and a constant `DO` block that
 *   quotes it with `format('%L')`, so no secret is ever spliced into SQL text by hand.
 * - Never logs the secret, and no failure message carries it.
 * - A role the owner may not alter (created by someone else, password managed by ops) is left untouched with a warning.
 *
 * @param role the runtime role whose password is managed.
 * @param password the secret; non-blank ASCII only (PostgreSQL normalises other characters differently from the JDK).
 */
class AppRolePasswordCallback(private val role: String, password: String) : Callback {

    private val verifier: String

    init {
        require(role.isNotBlank()) { "The application role name is blank" }
        require(password.isNotBlank() && password.all { it.code in PRINTABLE_ASCII }) {
            "The application role password must be non-blank printable ASCII"
        }
        verifier = scramVerifier(password)
    }

    override fun supports(event: Event, context: Context?): Boolean = event == Event.AFTER_MIGRATE

    /** Outside a transaction: a refused `ALTER ROLE` must not poison anything Flyway does next. */
    override fun canHandleInTransaction(event: Event, context: Context?): Boolean = false

    override fun handle(event: Event, context: Context) {
        val connection = context.connection
        try {
            connection.prepareStatement("select set_config(?, ?, false), set_config(?, ?, false)").use {
                it.setString(1, VERIFIER_SETTING)
                it.setString(2, verifier)
                it.setString(3, ROLE_SETTING)
                it.setString(4, role)
                it.execute()
            }
            connection.createStatement().use { it.execute(ALTER_ROLE) }
            log.info("Provisioned the login password of role {}", role)
        } catch (e: SQLException) {
            if (e.sqlState == INSUFFICIENT_PRIVILEGE) {
                log.warn("Role {} is not administered by the migration owner; its password was left untouched", role)
            } else {
                // Class and SQL state only: the driver message is not guaranteed free of statement parameters.
                throw IllegalStateException("Could not provision the application role password (SQL state ${e.sqlState})")
            }
        } finally {
            clear(connection)
        }
    }

    override fun getCallbackName(): String = "AppRolePasswordCallback"

    private fun clear(connection: java.sql.Connection) {
        try {
            connection.prepareStatement("select set_config(?, '', false), set_config(?, '', false)").use {
                it.setString(1, VERIFIER_SETTING)
                it.setString(2, ROLE_SETTING)
                it.execute()
            }
        } catch (e: SQLException) {
            log.warn("Could not clear the session settings used to provision role {} (SQL state {})", role, e.sqlState)
        }
    }

    private companion object {
        const val VERIFIER_SETTING = "gym.app_role_verifier"
        const val ROLE_SETTING = "gym.app_role_name"
        const val INSUFFICIENT_PRIVILEGE = "42501"
        val PRINTABLE_ASCII = 0x20..0x7E
        const val SCRAM_ITERATIONS = 4096
        const val SALT_BYTES = 16
        const val KEY_BITS = 256

        /** Constant text: the only inputs are the two session settings, quoted by the server. */
        const val ALTER_ROLE = """
            do ${'$'}${'$'}
            begin
                execute format('alter role %I password %L', current_setting('$ROLE_SETTING'), current_setting('$VERIFIER_SETTING'));
            end
            ${'$'}${'$'}
        """

        val log = LoggerFactory.getLogger(AppRolePasswordCallback::class.java)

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
