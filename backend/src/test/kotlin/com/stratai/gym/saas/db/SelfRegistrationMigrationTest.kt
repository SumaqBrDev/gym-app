package com.stratai.gym.saas.db

import java.sql.Connection
import java.sql.SQLException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** V18: a self-registered account can never be ACTIVE without an approval timestamp, whatever code writes the row. */
class SelfRegistrationMigrationTest {
    private val database = MigratedDatabase()
    private val conn: Connection = database.system()

    @AfterTest
    fun close() {
        conn.close()
        database.close()
    }

    private fun seedGym(): String {
        conn.createStatement().use {
            it.execute("insert into gym (code, name, language, timezone, valid_until) values ('gymx', 'Gym X', 'es', 'America/Lima', date '2099-01-31')")
        }
        return "gymx"
    }

    private fun insertUser(origin: String, status: String, username: String) {
        conn.prepareStatement(
            "insert into app_user (gym_id, username, display_name, role, status, origin) " +
                "select id, ?, 'Someone', 'MEMBER', ?, ? from gym where code = 'gymx'",
        ).use {
            it.setString(1, username)
            it.setString(2, status)
            it.setString(3, origin)
            it.execute()
        }
    }

    private fun update(sql: String) = conn.createStatement().use { it.executeUpdate(sql) }

    @Test
    fun `a SELF row cannot be set ACTIVE without approved_at`() {
        seedGym()
        insertUser("SELF", "AWAITING_APPROVAL", "selfone")

        val failure = assertFailsWith<SQLException> { update("update app_user set status = 'ACTIVE' where username = 'selfone'") }

        assertEquals("23514", failure.sqlState, failure.message)
        assertTrue(failure.message.orEmpty().contains("app_user_self_approved"), failure.message)
    }

    @Test
    fun `a SELF row becomes ACTIVE once approved_at is set in the same statement`() {
        seedGym()
        insertUser("SELF", "AWAITING_APPROVAL", "selftwo")

        assertEquals(1, update("update app_user set status = 'ACTIVE', approved_at = now() where username = 'selftwo'"))
    }

    @Test
    fun `an ADMIN row needs no approval and the new statuses are accepted`() {
        seedGym()
        insertUser("ADMIN", "ACTIVE", "adminone")
        insertUser("SELF", "REJECTED", "selfthree")
        insertUser("SELF", "AWAITING_APPROVAL", "selffour")

        val statuses = conn.createStatement().use { st ->
            st.executeQuery("select username || ':' || status from app_user order by username").use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toList() }
        }
        assertEquals(listOf("adminone:ACTIVE", "selffour:AWAITING_APPROVAL", "selfthree:REJECTED"), statuses)
    }

    @Test
    fun `a SELF row cannot be inserted directly as ACTIVE without approved_at`() {
        seedGym()

        val failure = assertFailsWith<SQLException> { insertUser("SELF", "ACTIVE", "sneaky") }

        assertEquals("23514", failure.sqlState, failure.message)
        assertTrue(failure.message.orEmpty().contains("app_user_self_approved"), failure.message)
    }

    @Test
    fun `an ADMIN row cannot carry approved_at`() {
        seedGym()
        insertUser("ADMIN", "ACTIVE", "admintwo")

        val failure = assertFailsWith<SQLException> { update("update app_user set approved_at = now() where username = 'admintwo'") }

        assertEquals("23514", failure.sqlState, failure.message)
        assertTrue(failure.message.orEmpty().contains("app_user_approved_is_self"), failure.message)
    }

    @Test
    fun `an unknown origin is refused`() {
        seedGym()

        val failure = assertFailsWith<SQLException> { insertUser("OTHER", "PENDING", "weird") }

        assertEquals("23514", failure.sqlState, failure.message)
    }

    @Test
    fun `a gym inserted without the self-registration flag has it off`() {
        seedGym()

        val flag = conn.createStatement().use { st ->
            st.executeQuery("select member_self_registration from gym where code = 'gymx'").use { rs -> rs.next(); rs.getBoolean(1) }
        }

        assertEquals(false, flag)
    }
}
