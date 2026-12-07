package com.stratai.gym.saas.db

import java.sql.Connection
import java.sql.SQLException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RolesAndGymMigrationTest {

    private val database = MigratedDatabase()

    @AfterAll
    fun stop() = database.close()

    private fun Connection.scalar(sql: String): String? =
        createStatement().use { st -> st.executeQuery(sql).use { rs -> if (rs.next()) rs.getString(1) else null } }

    private fun insertGym(conn: Connection, code: String) = conn.createStatement().use {
        it.execute(
            "insert into gym (code, name, language, timezone, valid_until) " +
                "values ('$code', 'Gym $code', 'es', 'America/Lima', date '2027-01-31')",
        )
    }

    @Test
    fun `migrations apply as gym_owner and the app connects as gym_app`() {
        database.app().use { conn ->
            assertEquals("gym_app", conn.scalar("select current_user"))
            assertEquals("gym_owner", conn.scalar("select tableowner from pg_tables where tablename = 'gym'"))
        }
    }

    @Test
    fun `gym_app can neither bypass RLS nor be superuser`() {
        database.owner().use { conn ->
            assertEquals(
                "false|false",
                conn.scalar("select rolbypassrls || '|' || rolsuper from pg_roles where rolname = 'gym_app'"),
            )
        }
    }

    @Test
    fun `gym_owner is a plain non-superuser role without RLS bypass`() {
        database.owner().use { conn ->
            assertEquals(
                "false|false|true",
                conn.scalar(
                    "select rolsuper || '|' || rolbypassrls || '|' || rolcreaterole from pg_roles where rolname = 'gym_owner'",
                ),
            )
        }
    }

    @Test
    fun `gym defaults to ACTIVE with a generated id and version`() {
        database.system().use { conn ->
            insertGym(conn, "fitcentral")
            assertEquals(
                "ACTIVE|0",
                conn.scalar("select status || '|' || version from gym where code = 'fitcentral'"),
            )
        }
    }

    @Test
    fun `gym code must match the code rule and not be reserved`() {
        database.system().use { conn ->
            listOf("fit_central", "ab", "FitCentral", "platform", "a".repeat(21)).forEach { bad ->
                assertFailsWith<SQLException>("code '$bad' should be rejected") { insertGym(conn, bad) }
            }
        }
    }

    @Test
    fun `gym code accepts the 3 and 20 character bounds`() {
        database.system().use { conn ->
            insertGym(conn, "abc")
            insertGym(conn, "a".repeat(20))
        }
    }

    @Test
    fun `gym code is unique`() {
        database.system().use { conn ->
            insertGym(conn, "dupegym")
            assertFailsWith<SQLException> { insertGym(conn, "dupegym") }
        }
    }

    @Test
    fun `gym has an index on status and valid_until`() {
        database.system().use { conn ->
            val definition = conn.scalar(
                "select indexdef from pg_indexes where tablename = 'gym' and indexdef like '%(status, valid_until)%'",
            )
            assertTrue(definition != null, "expected an index on (status, valid_until)")
            assertFalse(definition.contains("UNIQUE"))
        }
    }
}
