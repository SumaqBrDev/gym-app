package com.stratai.gym.saas.db

import com.stratai.gym.saas.db.TestRoles.APP_USER
import com.stratai.gym.saas.db.TestRoles.BOOTSTRAP_PASSWORD
import com.stratai.gym.saas.db.TestRoles.BOOTSTRAP_USER
import com.stratai.gym.saas.db.TestRoles.OWNER_PASSWORD
import com.stratai.gym.saas.db.TestRoles.OWNER_USER
import com.stratai.gym.saas.shared.AppPasswordFormat
import com.stratai.gym.saas.shared.AppRolePasswordCallback
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/**
 * `plaintext` mode over a TLS connection (`sslmode=require`), the only way it is allowed. The Debian Postgres image
 * ships a self-signed certificate (`ssl-cert` snakeoil) readable by the postgres user, so TLS needs no extra files.
 */
class AppRolePasswordPlaintextTlsTest {

    private companion object {
        /** Quotes, a backslash, a dollar and a semicolon: everything that would break a naively built statement. */
        const val AWKWARD_PASSWORD = "p4ss'w\"ord;with\\quotes-and-\$dollar"
    }

    private lateinit var container: PostgreSQLContainer
    private val tlsUrl get() = container.jdbcUrl + (if (container.jdbcUrl.contains('?')) "&" else "?") + "sslmode=require"

    @BeforeEach
    fun start() {
        container = PostgreSQLContainer(DockerImageName.parse("postgres:15"))
            .withUsername(BOOTSTRAP_USER)
            .withPassword(BOOTSTRAP_PASSWORD)
            .withDatabaseName("gym")
            .withCommand(
                "postgres",
                "-c", "ssl=on",
                "-c", "ssl_cert_file=/etc/ssl/certs/ssl-cert-snakeoil.pem",
                "-c", "ssl_key_file=/etc/ssl/private/ssl-cert-snakeoil.key",
            )
            .apply { start() }
        TestRoles.provisionOwner(container)
    }

    @AfterEach
    fun stop() = container.stop()

    private fun migrate(password: String) {
        Flyway.configure()
            .dataSource(tlsUrl, OWNER_USER, OWNER_PASSWORD)
            .callbacks(AppRolePasswordCallback(APP_USER, password, AppPasswordFormat.PLAINTEXT))
            .load()
            .migrate()
    }

    private fun canConnectAsApp(password: String): Boolean = try {
        DriverManager.getConnection(tlsUrl, APP_USER, password).use { it.isValid(2) }
    } catch (_: SQLException) {
        false
    }

    private fun storedRolePassword(): String =
        DriverManager.getConnection(container.jdbcUrl, BOOTSTRAP_USER, BOOTSTRAP_PASSWORD).use { conn ->
            conn.createStatement().use { st ->
                st.executeQuery("select rolpassword from pg_authid where rolname = 'gym_app'").use { rs ->
                    rs.next()
                    rs.getString(1)
                }
            }
        }

    @Test
    fun `plaintext format over TLS lets the app role connect with the secret`() {
        migrate(AWKWARD_PASSWORD)

        assertTrue(canConnectAsApp(AWKWARD_PASSWORD))
        assertFalse(canConnectAsApp("a-wrong-password"))
    }

    @Test
    fun `plaintext format over TLS is idempotent and rotates the password`() {
        migrate("first-password")
        migrate("first-password")
        assertTrue(canConnectAsApp("first-password"))

        migrate("second-password")

        assertTrue(canConnectAsApp("second-password"))
        assertFalse(canConnectAsApp("first-password"))
    }

    @Test
    fun `plaintext format is stored by Postgres as a SCRAM verifier`() {
        migrate("plaintext-format-secret")

        val stored = storedRolePassword()
        assertTrue(stored.startsWith("SCRAM-SHA-256$"))
        assertFalse(stored.contains("plaintext-format-secret"))
    }

    @Test
    fun `plaintext format still refuses blank or non ASCII secrets without echoing them`() {
        assertFailsWith<RuntimeException> { migrate("   ") }

        val secret = "pásswörd-nonascii"
        val failure = assertFailsWith<RuntimeException> { migrate(secret) }
        assertTrue(generateSequence<Throwable>(failure) { it.cause }.none { it.message.orEmpty().contains(secret) })
    }
}
