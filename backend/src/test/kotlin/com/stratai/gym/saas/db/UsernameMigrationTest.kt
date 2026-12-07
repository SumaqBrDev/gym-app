package com.stratai.gym.saas.db

import com.stratai.gym.saas.db.TestRoles.OWNER_PASSWORD
import com.stratai.gym.saas.db.TestRoles.OWNER_USER
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/**
 * V15 narrows `app_user_username_format` to Clerk's alphabet (no dots). The migration must be safe on a database that
 * already holds rows: a row that violates the new rule stops the migration instead of being rewritten or ignored.
 */
class UsernameMigrationTest {

    private fun container() = PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
        .withUsername(TestRoles.BOOTSTRAP_USER)
        .withPassword(TestRoles.BOOTSTRAP_PASSWORD)
        .withDatabaseName("gym")
        .apply { start() }

    private fun flyway(container: PostgreSQLContainer, target: String) = Flyway.configure()
        .dataSource(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD)
        .target(target)
        .load()

    /** Seeds a gym and one user with [username] on a database migrated up to V14 (the owner acts as SYSTEM to pass RLS). */
    private fun seedAtV14(container: PostgreSQLContainer, username: String) {
        TestRoles.provisionOwner(container)
        flyway(container, "14").migrate()
        DriverManager.getConnection(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD).use { conn ->
            conn.prepareStatement("select set_config('app.role', 'SYSTEM', false)").use { it.execute() }
            conn.createStatement().use {
                it.execute("insert into gym (code, name, language, timezone, valid_until) values ('gyma', 'Gym A', 'es', 'America/Lima', date '2027-01-31')")
                it.execute(
                    "insert into app_user (gym_id, username, display_name, role) " +
                        "select id, '$username', 'Someone', 'MEMBER' from gym where code = 'gyma'",
                )
            }
        }
    }

    @Test
    fun `migrates a database whose usernames already fit the new rule and enforces it afterwards`() {
        container().use { c ->
            seedAtV14(c, "anasilva")

            flyway(c, "latest").migrate()

            DriverManager.getConnection(c.jdbcUrl, OWNER_USER, OWNER_PASSWORD).use { conn ->
                conn.prepareStatement("select set_config('app.role', 'SYSTEM', false)").use { it.execute() }
                val failure = assertFailsWith<SQLException> {
                    conn.createStatement().use {
                        it.execute(
                            "insert into app_user (gym_id, username, display_name, role) " +
                                "select id, 'ana.silva', 'X', 'MEMBER' from gym where code = 'gyma'",
                        )
                    }
                }
                assertEquals("23514", failure.sqlState, failure.message)
                assertTrue(failure.message.orEmpty().contains("app_user_username_format"), failure.message)
            }
        }
    }

    @Test
    fun `refuses to migrate while a row still holds a dot and leaves the old constraint in place`() {
        container().use { c ->
            seedAtV14(c, "ana.silva")

            val failure = assertFailsWith<FlywayException> { flyway(c, "latest").migrate() }

            assertTrue(failure.message.orEmpty().contains("app_user_username_format"), failure.message)
            DriverManager.getConnection(c.jdbcUrl, OWNER_USER, OWNER_PASSWORD).use { conn ->
                conn.createStatement().executeQuery(
                    "select pg_get_constraintdef(oid) from pg_constraint where conname = 'app_user_username_format'",
                ).use { rs ->
                    assertTrue(rs.next())
                    assertTrue(rs.getString(1).contains("a-z0-9.]"), "V3 constraint must remain: ${rs.getString(1)}")
                }
            }
        }
    }
}
