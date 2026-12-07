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
 * `program`, `program_day` and `program_exercise`: row level security per gym, the member and the creator inside the same
 * gym, distinct weekdays 1..7 per program, positive sets and reps, exercises that stay referenced, and the cascade that lets
 * a member be deleted with their programs (training-programs: Program structure, Weekly schedule mapping).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProgramMigrationTest {

    private val database = MigratedDatabase()
    private lateinit var gymA: String
    private lateinit var gymB: String
    private lateinit var memberA: String
    private lateinit var memberB: String
    private lateinit var exercise: String

    @BeforeAll
    fun seed() {
        database.system().use { conn ->
            gymA = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('gyma', 'A', 'es', 'UTC', date '2027-01-31') returning id")
            gymB = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('gymb', 'B', 'es', 'UTC', date '2027-01-31') returning id")
            memberA = insertMember(conn, gymA, "membera")
            memberB = insertMember(conn, gymB, "memberb")
            exercise = scalar(conn, "select id from exercise where gym_id is null limit 1")
        }
    }

    @AfterAll
    fun stop() = database.close()

    private fun scalar(conn: Connection, sql: String): String =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next().let { rs.getString(1) } } }

    private fun run(conn: Connection, sql: String) = conn.createStatement().use { it.executeUpdate(sql) }

    private fun insertMember(conn: Connection, gym: String, username: String): String {
        val id = scalar(conn, "insert into app_user (gym_id, username, display_name, role, status) values ('$gym', '$username', 'M', 'MEMBER', 'ACTIVE') returning id")
        run(conn, "insert into member_profile (user_id, gym_id, membership_valid_until) values ('$id', '$gym', date '2027-01-31')")
        return id
    }

    private fun insertProgram(conn: Connection, gym: String, member: String, name: String = "Hypertrophy"): String =
        scalar(conn, "insert into program (gym_id, member_id, source, name, days_per_week) values ('$gym', '$member', 'TRAINER', '$name', 3) returning id")

    private fun insertDay(conn: Connection, gym: String, program: String, weekday: Int, position: Int = weekday): String =
        scalar(conn, "insert into program_day (gym_id, program_id, position, weekday, label) values ('$gym', '$program', $position, $weekday, 'Day') returning id")

    private fun insertExercise(conn: Connection, gym: String, day: String, sets: Int = 3, reps: Int = 10): String =
        scalar(conn, "insert into program_exercise (gym_id, program_day_id, exercise_id, sets, reps, position) values ('$gym', '$day', '$exercise', $sets, $reps, 1) returning id")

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

    private fun sqlState(block: () -> Unit) = assertFailsWith<SQLException> { block() }.sqlState

    @Test
    fun `all three tables enable and force row level security`() {
        database.owner().use { conn ->
            listOf("program", "program_day", "program_exercise").forEach {
                assertEquals("true,true", scalar(conn, "select relrowsecurity || ',' || relforcerowsecurity from pg_class where relname = '$it'"), it)
            }
        }
    }

    @Test
    fun `a gym sees and writes its own programs only`() {
        database.system().use { conn ->
            val program = insertProgram(conn, gymA, memberA, "Seen by A")
            insertExercise(conn, gymA, insertDay(conn, gymA, program, 1))
        }
        listOf("program", "program_day", "program_exercise").forEach { table ->
            assertEquals(true, asApp(gymA, "GYM_ADMIN") { scalar(it, "select count(*) from $table").toInt() } >= 1, "$table is visible to its gym")
            assertEquals("0", asApp(gymB, "GYM_ADMIN") { scalar(it, "select count(*) from $table") }, "$table is invisible to gym B")
        }
        assertFailsWith<SQLException> { asApp(gymB, "GYM_ADMIN") { insertProgram(it, gymA, memberA) } }
    }

    @Test
    fun `a program belongs to a member of its own gym and its creator too`() {
        assertEquals("23503", sqlState { database.system().use { insertProgram(it, gymA, memberB) } })
        assertEquals("23503", sqlState { database.system().use { run(it, "insert into program (gym_id, member_id, created_by, source, name, days_per_week) values ('$gymA', '$memberA', '$memberB', 'TRAINER', 'x', 1)") } })
    }

    @Test
    fun `weekdays are 1 to 7 and distinct among the days of a program, a removed day frees its weekday`() {
        database.system().use { conn ->
            val program = insertProgram(conn, gymA, memberA)
            listOf(0, 8).forEach { weekday -> assertEquals("23514", sqlState { insertDay(database.system(), gymA, program, weekday, 1) }, "weekday $weekday") }
            val monday = insertDay(conn, gymA, program, 1)
            assertEquals("23505", sqlState { insertDay(database.system(), gymA, program, 1, 2) })
            run(conn, "update program_day set removed_at = now() where id = '$monday'")
            insertDay(conn, gymA, program, 1, 2)
        }
    }

    @Test
    fun `sets and reps are at least 1 and the source is trainer or self`() {
        database.system().use { conn ->
            val day = insertDay(conn, gymA, insertProgram(conn, gymA, memberA), 2)
            assertEquals("23514", sqlState { insertExercise(database.system(), gymA, day, sets = 0) })
            assertEquals("23514", sqlState { insertExercise(database.system(), gymA, day, reps = 0) })
            assertEquals("23514", sqlState { run(database.system(), "update program set source = 'AI' where id = '${scalar(conn, "select program_id from program_day where id = '$day'")}'") })
        }
    }

    @Test
    fun `an exercise that a program references cannot be deleted`() {
        val custom = database.system().use { conn ->
            val id = scalar(conn, "insert into exercise (gym_id, muscle_group, equipment) values ('$gymA', 'chest', 'other') returning id")
            val day = insertDay(conn, gymA, insertProgram(conn, gymA, memberA), 3)
            run(conn, "insert into program_exercise (gym_id, program_day_id, exercise_id, sets, reps, position) values ('$gymA', '$day', '$id', 3, 10, 1)")
            id
        }
        assertEquals("23503", sqlState { database.system().use { run(it, "delete from exercise where id = '$custom'") } })
    }

    @Test
    fun `deleting a member deletes their programs, and deleting a program only unsets the active program`() {
        database.system().use { conn ->
            val member = insertMember(conn, gymA, "doomed${UUID.randomUUID().toString().take(6)}")
            val program = insertProgram(conn, gymA, member)
            insertExercise(conn, gymA, insertDay(conn, gymA, program, 4))
            run(conn, "update member_profile set active_program_id = '$program', active_program_since = current_date where user_id = '$member'")
            run(conn, "delete from program where id = '$program'")
            assertEquals("null,$gymA", scalar(conn, "select coalesce(active_program_id::text, 'null') || ',' || gym_id from member_profile where user_id = '$member'"))

            val second = insertProgram(conn, gymA, member, "Second")
            insertExercise(conn, gymA, insertDay(conn, gymA, second, 5))
            run(conn, "delete from member_profile where user_id = '$member'")
            run(conn, "delete from app_user where id = '$member'")
            assertEquals("0,0,0", scalar(conn, "select (select count(*) from program where member_id = '$member') || ',' || (select count(*) from program_day where program_id = '$second') || ',' || (select count(*) from program_exercise where program_day_id in (select id from program_day where program_id = '$second'))"))
        }
    }
}
