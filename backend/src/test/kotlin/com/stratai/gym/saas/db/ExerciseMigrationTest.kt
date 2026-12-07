package com.stratai.gym.saas.db

import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * `exercise` and `exercise_translation`: row level security (a gym reads the global catalog and its own exercises and
 * writes only its own; only a privileged role writes global ones; translations follow their exercise), closed sets of
 * muscle groups and equipment, and the seeded global catalog (exercise-catalog: Global catalog).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ExerciseMigrationTest {

    private val database = MigratedDatabase()
    private lateinit var gymA: String
    private lateinit var gymB: String
    private lateinit var exerciseA: String
    private lateinit var exerciseB: String

    @BeforeAll
    fun seed() {
        database.system().use { conn ->
            gymA = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('gyma', 'A', 'es', 'UTC', date '2027-01-31') returning id")
            gymB = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('gymb', 'B', 'es', 'UTC', date '2027-01-31') returning id")
            exerciseA = insertExercise(conn, gymA, "Sled push A")
            exerciseB = insertExercise(conn, gymB, "Sled push B")
        }
    }

    @AfterAll
    fun stop() = database.close()

    private fun scalar(conn: Connection, sql: String): String =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next().let { rs.getString(1) } } }

    private fun insertExercise(conn: Connection, gym: String?, name: String, muscle: String = "chest", equipment: String = "other"): String {
        val id = UUID.randomUUID().toString()
        conn.prepareStatement("insert into exercise (id, gym_id, muscle_group, equipment) values (?::uuid, ?::uuid, ?, ?)").use {
            it.setString(1, id)
            it.setString(2, gym)
            it.setString(3, muscle)
            it.setString(4, equipment)
            it.executeUpdate()
        }
        conn.prepareStatement("insert into exercise_translation (exercise_id, locale, name) values (?::uuid, 'es', ?)").use {
            it.setString(1, id)
            it.setString(2, name)
            it.executeUpdate()
        }
        return id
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

    private fun Connection.names(sql: String): Set<String> = createStatement().use { st ->
        st.executeQuery(sql).use { rs -> generateSequence { if (rs.next()) rs.getString(1) else null }.toSet() }
    }

    private val customNames = "select t.name from exercise e join exercise_translation t on t.exercise_id = e.id where t.name like 'Sled push %'"

    @Test
    fun `both tables enable and force row level security`() {
        database.owner().use { conn ->
            assertEquals("true,true", scalar(conn, "select relrowsecurity || ',' || relforcerowsecurity from pg_class where relname = 'exercise'"))
            assertEquals("true,true", scalar(conn, "select relrowsecurity || ',' || relforcerowsecurity from pg_class where relname = 'exercise_translation'"))
        }
    }

    @Test
    fun `a gym sees its own exercises and translations, never another gym's`() {
        assertEquals(setOf("Sled push A"), asApp(gymA, "GYM_ADMIN") { it.names(customNames) })
        assertEquals(setOf("Sled push B"), asApp(gymB, "MEMBER") { it.names(customNames) })
        assertEquals(setOf("Sled push A", "Sled push B"), asApp(null, "SUPERADMIN") { it.names(customNames) })
    }

    @Test
    fun `the seeded global catalog has es, en and pt-BR text, a muscle group and no media, and every gym reads it`() {
        asApp(gymA, "MEMBER") { conn ->
            assertTrue(scalar(conn, "select count(*) from exercise where gym_id is null").toInt() >= 20)
            assertEquals("0", scalar(conn, "select count(*) from exercise where gym_id is null and (media_id is not null or archived_at is not null)"))
            assertEquals("0", scalar(conn, "select count(*) from exercise e where gym_id is null and (select count(distinct locale) from exercise_translation t where t.exercise_id = e.id and t.name <> '' and t.description <> '') <> 3"))
            assertEquals(setOf("chest"), conn.names("select distinct muscle_group from exercise where gym_id is null and muscle_group = 'chest'"))
        }
    }

    @Test
    fun `a gym writes its own exercises and their translations but neither another gym's nor a global one`() {
        asApp(gymA, "GYM_ADMIN") { insertExercise(it, gymA, "Own") }
        assertFailsWith<SQLException> { asApp(gymA, "GYM_ADMIN") { insertExercise(it, gymB, "Foreign") } }
        assertFailsWith<SQLException> { asApp(gymA, "GYM_ADMIN") { insertExercise(it, null, "Global") } }
        assertFailsWith<SQLException> {
            asApp(gymA, "GYM_ADMIN") { conn ->
                conn.createStatement().use { it.executeUpdate("insert into exercise_translation (exercise_id, locale, name) values ('$exerciseB', 'en', 'Injected')") }
            }
        }
    }

    @Test
    fun `a privileged role writes global exercises and a gym cannot update or delete them`() {
        asApp(null, "SUPERADMIN") { insertExercise(it, null, "Global new") }
        asApp(gymA, "GYM_ADMIN") { conn ->
            val globalId = scalar(conn, "select id from exercise where gym_id is null limit 1")
            assertEquals(0, conn.createStatement().use { it.executeUpdate("update exercise set muscle_group = 'back' where id = '$globalId' or id = '$exerciseB'") })
            assertEquals(0, conn.createStatement().use { it.executeUpdate("delete from exercise where id = '$globalId' or id = '$exerciseB'") })
        }
    }

    @Test
    fun `muscle group, equipment and locale are closed sets and media id and type go together`() {
        listOf("update exercise set muscle_group = 'wings' where id = '$exerciseA'", "update exercise set equipment = 'jetpack' where id = '$exerciseA'", "update exercise set media_type = 'VIDEO' where id = '$exerciseA'")
            .forEach { sql -> assertEquals("23514", assertFailsWith<SQLException> { asApp(gymA, "GYM_ADMIN") { c -> c.createStatement().use { it.executeUpdate(sql) } } }.sqlState, sql) }
        val locale = assertFailsWith<SQLException> {
            asApp(gymA, "GYM_ADMIN") { c -> c.createStatement().use { it.executeUpdate("insert into exercise_translation (exercise_id, locale, name) values ('$exerciseA', 'fr', 'x')") } }
        }
        assertEquals("23514", locale.sqlState)
    }
}
