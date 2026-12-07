package com.stratai.gym.saas.db

import java.sql.Connection
import java.sql.SQLException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * `gym`: the code, status, validity and timezone belong to the platform, so the database itself refuses a change of
 * them unless the transaction runs as a privileged role (defense in depth behind the use case).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GymProtectedColumnsMigrationTest {

    private val database = MigratedDatabase()
    private lateinit var gym: String

    @BeforeAll
    fun seed() {
        database.system().use { conn ->
            gym = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('gymx', 'X', 'es', 'America/Lima', date '2027-01-31') returning id")
        }
    }

    @AfterAll
    fun stop() = database.close()

    private fun scalar(conn: Connection, sql: String): String =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next().let { rs.getString(1) } } }

    private fun <T> asApp(role: String, block: (Connection) -> T): T = database.app().use { conn ->
        conn.autoCommit = false
        try {
            conn.prepareStatement("select set_config('app.gym_id', ?, true), set_config('app.role', ?, true)").use {
                it.setString(1, gym)
                it.setString(2, role)
                it.execute()
            }
            block(conn)
        } finally {
            conn.rollback()
        }
    }

    private fun Connection.update(set: String): Int = createStatement().use { it.executeUpdate("update gym set $set where id = '$gym'") }

    @Test
    fun `a gym admin session cannot change the code, status, validity or timezone`() {
        listOf(
            "code = 'hacked'",
            "status = 'INACTIVE'",
            "valid_until = date '2099-01-01'",
            "timezone = 'UTC'",
        ).forEach { set ->
            val failure = assertFailsWith<SQLException>(set) { asApp("GYM_ADMIN") { it.update(set) } }
            assertEquals("42501", failure.sqlState, failure.message)
            assertTrue(failure.message.orEmpty().contains("gym column change requires privilege"), failure.message)
        }
    }

    @Test
    fun `a gym admin session may still change the name and language`() {
        assertEquals(1, asApp("GYM_ADMIN") { it.update("name = 'Renamed', language = 'en', version = version + 1") })
    }

    @Test
    fun `an update that leaves the protected columns as they are is allowed`() {
        assertEquals(1, asApp("GYM_ADMIN") { it.update("name = 'Same', timezone = timezone, code = code") })
    }

    @Test
    fun `a superadmin session may change the protected columns`() {
        assertEquals(1, asApp("SUPERADMIN") { it.update("code = 'renamed', status = 'INACTIVE', valid_until = date '2099-01-01', timezone = 'UTC'") })
    }

    @Test
    fun `the system role may change the protected columns`() {
        assertEquals(1, asApp("SYSTEM") { it.update("status = 'INACTIVE'") })
    }
}
