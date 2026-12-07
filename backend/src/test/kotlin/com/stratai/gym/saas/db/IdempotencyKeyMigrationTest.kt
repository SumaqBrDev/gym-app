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

/** `idempotency_key`: row level security, one claim per gym and key, and removal with the user. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IdempotencyKeyMigrationTest {

    private val database = MigratedDatabase()
    private lateinit var gymA: String
    private lateinit var gymB: String
    private lateinit var userA: String

    @BeforeAll
    fun seed() {
        database.system().use { conn ->
            gymA = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('gyma', 'A', 'es', 'America/Lima', date '2027-01-31') returning id")
            gymB = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('gymb', 'B', 'es', 'America/Lima', date '2027-01-31') returning id")
            userA = scalar(conn, "insert into app_user (gym_id, username, display_name, role) values ('$gymA', 'ana', 'Ana', 'MEMBER') returning id")
            conn.createStatement().use { it.executeUpdate("insert into idempotency_key (gym_id, key, fingerprint, user_id) values ('$gymA', 'k1', 'f', '$userA')") }
        }
    }

    @AfterAll
    fun stop() = database.close()

    private fun scalar(conn: Connection, sql: String): String =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next().let { rs.getString(1) } } }

    private fun <T> asApp(gymId: String?, block: (Connection) -> T): T = database.app().use { conn ->
        conn.autoCommit = false
        try {
            gymId?.let { id -> conn.prepareStatement("select set_config('app.gym_id', ?, true)").use { it.setString(1, id); it.execute() } }
            block(conn)
        } finally {
            conn.rollback()
        }
    }

    private fun Connection.keyCount(): Int = scalar(this, "select count(*) from idempotency_key").toInt()

    @Test
    fun `the table enables and forces row level security`() {
        database.owner().use { conn ->
            assertEquals("true,true", scalar(conn, "select relrowsecurity || ',' || relforcerowsecurity from pg_class where relname = 'idempotency_key'"))
        }
    }

    @Test
    fun `a gym only sees its own keys and none without a tenant`() {
        assertEquals(0, asApp(null) { it.keyCount() })
        assertEquals(1, asApp(gymA) { it.keyCount() })
        assertEquals(0, asApp(gymB) { it.keyCount() })
    }

    @Test
    fun `a gym scoped session cannot claim a key for another gym`() {
        val failure = assertFailsWith<SQLException> {
            asApp(gymB) { conn ->
                conn.createStatement().use { it.executeUpdate("insert into idempotency_key (gym_id, key, fingerprint, user_id) values ('$gymA', 'k2', 'f', '$userA')") }
            }
        }
        assertEquals("42501", failure.sqlState, failure.message)
    }

    @Test
    fun `a key is claimed once per gym and removed with its user`() {
        val duplicate = assertFailsWith<SQLException> {
            database.system().use { conn ->
                conn.autoCommit = false
                try {
                    conn.createStatement().use { it.executeUpdate("insert into idempotency_key (gym_id, key, fingerprint, user_id) values ('$gymA', 'k1', 'f', '$userA')") }
                } finally {
                    conn.rollback()
                }
            }
        }
        assertTrue(duplicate.message.orEmpty().contains("idempotency_key_pkey"), duplicate.message)

        database.system().use { conn ->
            conn.autoCommit = false
            try {
                conn.createStatement().use { it.executeUpdate("delete from app_user where id = '$userA'") }
                assertEquals(0, conn.keyCount())
            } finally {
                conn.rollback()
            }
        }
    }
}
