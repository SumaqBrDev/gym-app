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

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RowLevelSecurityTest {

    private val database = MigratedDatabase()
    private lateinit var gymA: String
    private lateinit var gymB: String

    @BeforeAll
    fun seed() {
        database.system().use { conn ->
            gymA = insertGym(conn, "gyma")
            gymB = insertGym(conn, "gymb")
        }
    }

    @AfterAll
    fun stop() = database.close()

    private fun insertGym(conn: Connection, code: String): String = conn.createStatement().use { st ->
        st.executeQuery(
            "insert into gym (code, name, language, timezone, valid_until) " +
                "values ('$code', 'Gym $code', 'es', 'America/Lima', date '2027-01-31') returning id",
        ).use { rs ->
            rs.next()
            rs.getString(1)
        }
    }

    /** Runs [block] in a transaction on a `gym_app` connection with the given tenant settings. */
    private fun <T> asApp(gymId: String? = null, role: String? = null, block: (Connection) -> T): T =
        database.app().use { conn ->
            conn.autoCommit = false
            try {
                gymId?.let { conn.setting("app.gym_id", it) }
                role?.let { conn.setting("app.role", it) }
                block(conn)
            } finally {
                conn.rollback()
            }
        }

    private fun Connection.setting(name: String, value: String) =
        prepareStatement("select set_config(?, ?, true)").use {
            it.setString(1, name)
            it.setString(2, value)
            it.execute()
        }

    private fun Connection.visibleGyms(): List<String> = createStatement().use { st ->
        st.executeQuery("select code from gym order by code").use { rs ->
            generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
        }
    }

    @Test
    fun `raw SQL as gym_app without app gym_id returns zero rows`() {
        assertEquals(emptyList(), asApp { it.visibleGyms() })
    }

    @Test
    fun `an empty app gym_id fails closed`() {
        assertEquals(emptyList(), asApp(gymId = "") { it.visibleGyms() })
    }

    @Test
    fun `a tenant only sees its own gym`() {
        assertEquals(listOf("gyma"), asApp(gymId = gymA) { it.visibleGyms() })
        assertEquals(listOf("gymb"), asApp(gymId = gymB) { it.visibleGyms() })
    }

    @Test
    fun `SUPERADMIN and SYSTEM roles see every gym`() {
        listOf("SUPERADMIN", "SYSTEM").forEach { role ->
            assertEquals(listOf("gyma", "gymb"), asApp(role = role) { it.visibleGyms() })
        }
    }

    @Test
    fun `a gym scoped role string does not widen visibility`() {
        assertEquals(listOf("gyma"), asApp(gymId = gymA, role = "GYM_ADMIN") { it.visibleGyms() })
    }

    private fun assertRlsViolation(block: () -> Unit) {
        val failure = assertFailsWith<SQLException> { block() }
        assertEquals("42501", failure.sqlState)
        assertTrue(failure.message.orEmpty().contains("row-level security"), failure.message)
    }

    @Test
    fun `gym_app cannot write a gym without a tenant context`() {
        assertRlsViolation {
            asApp { conn ->
                conn.createStatement().use {
                    it.execute(
                        "insert into gym (code, name, language, timezone, valid_until) " +
                            "values ('gymc', 'Gym c', 'es', 'America/Lima', date '2027-01-31')",
                    )
                }
            }
        }
    }

    @Test
    fun `a delete without a tenant context affects no rows`() {
        val deleted = asApp { conn -> conn.createStatement().use { it.executeUpdate("delete from gym") } }
        assertEquals(0, deleted)
    }

    @Test
    fun `a tenant can update its own gym`() {
        val updated = asApp(gymId = gymA) { conn ->
            conn.createStatement().use { it.executeUpdate("update gym set name = 'renamed' where id = '$gymA'") }
        }
        assertEquals(1, updated)
    }

    @Test
    fun `WITH CHECK rejects a tenant writing a row for another gym`() {
        assertRlsViolation {
            asApp(gymId = gymA) { conn ->
                conn.createStatement().use {
                    it.execute(
                        "insert into gym (id, code, name, language, timezone, valid_until) " +
                            "values ('$gymB', 'gymd', 'Gym d', 'es', 'America/Lima', date '2027-01-31')",
                    )
                }
            }
        }
    }

    @Test
    fun `the table owner is subject to RLS because it is forced`() {
        database.owner().use { conn ->
            assertEquals(emptyList(), conn.visibleGyms())
        }
    }

    @Test
    fun `a tenant cannot update another tenant's gym`() {
        val updated = asApp(gymId = gymA) { conn ->
            conn.createStatement().use { it.executeUpdate("update gym set name = 'hijacked' where id = '$gymB'") }
        }
        assertEquals(0, updated)
    }
}
