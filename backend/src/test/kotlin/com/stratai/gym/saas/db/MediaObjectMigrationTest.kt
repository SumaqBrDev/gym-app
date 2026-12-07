package com.stratai.gym.saas.db

import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * `media_object`: row level security (a gym sees its own objects and the global ones, writes only its own, and only a
 * privileged role writes global ones), a unique storage key, and a closed set of statuses.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MediaObjectMigrationTest {

    private val database = MigratedDatabase()
    private lateinit var gymA: String
    private lateinit var gymB: String
    private val globalKey = "global/exercise_media/${UUID.randomUUID()}"
    private val keyA = "gym/A/gym_logo/${UUID.randomUUID()}"
    private val keyB = "gym/B/gym_logo/${UUID.randomUUID()}"

    @BeforeAll
    fun seed() {
        database.system().use { conn ->
            gymA = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('gyma', 'A', 'es', 'UTC', date '2027-01-31') returning id")
            gymB = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('gymb', 'B', 'es', 'UTC', date '2027-01-31') returning id")
            insert(conn, null, globalKey, "EXERCISE_MEDIA")
            insert(conn, gymA, keyA, "GYM_LOGO")
            insert(conn, gymB, keyB, "GYM_LOGO")
        }
    }

    @AfterAll
    fun stop() = database.close()

    private fun scalar(conn: Connection, sql: String): String =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next().let { rs.getString(1) } } }

    private fun insert(conn: Connection, gym: String?, key: String, purpose: String, status: String = "PENDING") {
        conn.prepareStatement(
            "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status) " +
                "values (?::uuid, ?, ?, 'image/png', 1000, ?)",
        ).use {
            it.setString(1, gym)
            it.setString(2, key)
            it.setString(3, purpose)
            it.setString(4, status)
            it.executeUpdate()
        }
    }

    private fun <T> asApp(gymId: String?, role: String, block: (Connection) -> T): T = database.app().use { conn ->
        conn.autoCommit = false
        try {
            conn.prepareStatement("select set_config('app.gym_id', ?, true), set_config('app.role', ?, true)").use {
                it.setString(1, gymId.orEmpty())
                it.setString(2, role)
                it.execute()
            }
            block(conn)
        } finally {
            conn.rollback()
        }
    }

    private fun Connection.keys(): Set<String> = createStatement().use { st ->
        st.executeQuery("select storage_key from media_object").use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toSet() }
    }

    @Test
    fun `the table enables and forces row level security`() {
        database.owner().use { conn ->
            assertEquals("true,true", scalar(conn, "select relrowsecurity || ',' || relforcerowsecurity from pg_class where relname = 'media_object'"))
        }
    }

    @Test
    fun `a gym sees its own objects and the global ones, never another gym's`() {
        assertEquals(setOf(keyA, globalKey), asApp(gymA, "GYM_ADMIN") { it.keys() })
        assertEquals(setOf(keyB, globalKey), asApp(gymB, "MEMBER") { it.keys() })
    }

    @Test
    fun `without a tenant only the global objects are visible`() {
        assertEquals(setOf(globalKey), asApp(null, "MEMBER") { it.keys() })
    }

    @Test
    fun `a privileged role sees every object`() {
        assertEquals(setOf(globalKey, keyA, keyB), asApp(null, "SUPERADMIN") { it.keys() })
    }

    @Test
    fun `a gym writes its own objects but neither another gym's nor a global one`() {
        asApp(gymA, "GYM_ADMIN") { insert(it, gymA, "gym/A/gym_logo/${UUID.randomUUID()}", "GYM_LOGO") }
        assertFailsWith<SQLException> { asApp(gymA, "GYM_ADMIN") { insert(it, gymB, "gym/B/gym_logo/${UUID.randomUUID()}", "GYM_LOGO") } }
        assertFailsWith<SQLException> { asApp(gymA, "GYM_ADMIN") { insert(it, null, "global/exercise_media/${UUID.randomUUID()}", "EXERCISE_MEDIA") } }
    }

    @Test
    fun `a privileged role writes global objects`() {
        asApp(null, "SUPERADMIN") { insert(it, null, "global/exercise_media/${UUID.randomUUID()}", "EXERCISE_MEDIA") }
    }

    @Test
    fun `a gym cannot update or delete a global object or another gym's`() {
        asApp(gymA, "GYM_ADMIN") { conn ->
            val updated = conn.createStatement().use { it.executeUpdate("update media_object set status = 'READY' where storage_key in ('$globalKey', '$keyB')") }
            val deleted = conn.createStatement().use { it.executeUpdate("delete from media_object where storage_key in ('$globalKey', '$keyB')") }
            assertEquals(0, updated)
            assertEquals(0, deleted)
        }
    }

    @Test
    fun `a storage key is unique and a status is one of the two known`() {
        val failure = assertFailsWith<SQLException> { asApp(gymA, "GYM_ADMIN") { insert(it, gymA, keyA, "GYM_LOGO") } }
        assertEquals("23505", failure.sqlState)
        val invalid = assertFailsWith<SQLException> { asApp(gymA, "GYM_ADMIN") { insert(it, gymA, "gym/A/gym_logo/x", "GYM_LOGO", status = "DONE") } }
        assertEquals("23514", invalid.sqlState)
    }
}
