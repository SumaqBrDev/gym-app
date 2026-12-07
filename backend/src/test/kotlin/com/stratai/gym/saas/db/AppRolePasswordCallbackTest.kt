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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/**
 * The runtime role is created by V1 without a password; the Flyway `afterMigrate` callback provisions it from the
 * deployment secret. Runs against a database bootstrapped like production: Flyway is `gym_owner` (CREATEROLE).
 */
class AppRolePasswordCallbackTest {

    private companion object {
        /** Quotes, a backslash, a dollar and a semicolon: everything that would break a naively built statement. */
        const val AWKWARD_PASSWORD = "p4ss'w\"ord;with\\quotes-and-\$dollar"
    }

    private lateinit var container: PostgreSQLContainer

    @BeforeEach
    fun start() {
        container = PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
            .withUsername(BOOTSTRAP_USER)
            .withPassword(BOOTSTRAP_PASSWORD)
            .withDatabaseName("gym")
            .apply { start() }
        TestRoles.provisionOwner(container)
    }

    @AfterEach
    fun stop() = container.stop()

    private fun migrate(password: String, format: AppPasswordFormat = AppPasswordFormat.SCRAM_VERIFIER) {
        Flyway.configure()
            .dataSource(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD)
            .callbacks(AppRolePasswordCallback(APP_USER, password, format))
            .load()
            .migrate()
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

    private fun canConnectAsApp(password: String): Boolean = try {
        DriverManager.getConnection(container.jdbcUrl, APP_USER, password).use { it.isValid(2) }
    } catch (_: SQLException) {
        false
    }

    @Test
    fun `after migrate the app role connects with the configured password`() {
        migrate(AWKWARD_PASSWORD)

        assertTrue(canConnectAsApp(AWKWARD_PASSWORD))
    }

    @Test
    fun `a wrong password is refused`() {
        migrate("the-right-password")

        assertFalse(canConnectAsApp("a-wrong-password"))
    }

    @Test
    fun `a restart is idempotent and a changed secret rotates the password`() {
        migrate("first-password")
        migrate("first-password")
        assertTrue(canConnectAsApp("first-password"))

        migrate("second-password")

        assertTrue(canConnectAsApp("second-password"))
        assertFalse(canConnectAsApp("first-password"))
    }

    @Test
    fun `the password is stored only as a SCRAM verifier and never reaches the migration history`() {
        migrate("a-secret-that-must-not-leak")

        DriverManager.getConnection(container.jdbcUrl, BOOTSTRAP_USER, BOOTSTRAP_PASSWORD).use { conn ->
            val stored = conn.createStatement().use { st ->
                st.executeQuery("select rolpassword from pg_authid where rolname = 'gym_app'").use { rs ->
                    rs.next()
                    rs.getString(1)
                }
            }
            assertTrue(stored.startsWith("SCRAM-SHA-256$"))
            val history = conn.createStatement().use { st ->
                st.executeQuery("select string_agg(description || script, ' ') from flyway_schema_history").use { rs ->
                    rs.next()
                    rs.getString(1)
                }
            }
            assertFalse(history.contains("a-secret-that-must-not-leak"))
        }
    }

    @Test
    fun `a role the owner cannot alter is left alone and the migration still succeeds`() {
        TestRoles.provisionApp(container)

        migrate("ignored-because-ops-manages-it")

        assertTrue(canConnectAsApp(TestRoles.APP_PASSWORD))
        assertFalse(canConnectAsApp("ignored-because-ops-manages-it"))
    }

    @Test
    fun `a blank or non ASCII secret fails the migration without echoing it`() {
        assertFailsWith<RuntimeException> { migrate("   ") }

        val secret = "pásswörd-nonascii"
        val failure = assertFailsWith<RuntimeException> { migrate(secret) }
        assertTrue(generateSequence<Throwable>(failure) { it.cause }.none { it.message.orEmpty().contains(secret) })
    }

    @Test
    fun `plaintext format is refused over a connection without TLS and sets nothing`() {
        val secret = "plaintext-canary-77"
        val failure = assertFailsWith<RuntimeException> { migrate(secret, AppPasswordFormat.PLAINTEXT) }

        val messages = generateSequence<Throwable>(failure) { it.cause }.map { it.message.orEmpty() }.toList()
        assertTrue(messages.any { it.contains("TLS") })
        assertTrue(messages.none { it.contains(secret) })
        assertFalse(canConnectAsApp(secret))
    }

    @Test
    fun `the default format works over a connection without TLS and stores a SCRAM verifier`() {
        migrate("default-format-secret")

        assertTrue(canConnectAsApp("default-format-secret"))
        assertTrue(storedRolePassword().startsWith("SCRAM-SHA-256$"))
    }

    @Test
    fun `format names parse and an unknown name is rejected with a clear message`() {
        assertEquals(AppPasswordFormat.SCRAM_VERIFIER, AppPasswordFormat.parse("scram-verifier"))
        assertEquals(AppPasswordFormat.PLAINTEXT, AppPasswordFormat.parse("plaintext"))

        val failure = assertFailsWith<IllegalArgumentException> { AppPasswordFormat.parse("md5") }
        assertTrue(failure.message.orEmpty().contains("gym.database.app-password-format"))
        assertTrue(failure.message.orEmpty().contains("scram-verifier"))
        assertTrue(failure.message.orEmpty().contains("plaintext"))
    }

    @Test
    fun `an empty format value gets a friendly message`() {
        val failure = assertFailsWith<IllegalArgumentException> { AppPasswordFormat.parse("  ") }
        assertTrue(failure.message.orEmpty().contains("empty"))
        assertTrue(failure.message.orEmpty().contains("DB_APP_PASSWORD_FORMAT"))
    }
}
