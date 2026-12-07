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
 * `workout_session` and `exercise_log`: row level security per gym, the member and the program inside the same gym, one
 * session per member, program day and scheduled date, one log per session and program exercise, a performed date that is
 * the scheduled date or the day after, and the cascades that let a member go with their history (workout-tracking: Log
 * completed exercise, Log date rules).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TrainingMigrationTest {

    private val database = MigratedDatabase()
    private lateinit var gymA: String
    private lateinit var gymB: String
    private lateinit var memberA: String
    private lateinit var memberB: String
    private lateinit var exercise: String

    @BeforeAll
    fun seed() {
        database.system().use { conn ->
            gymA = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('trga', 'A', 'es', 'UTC', date '2100-01-31') returning id")
            gymB = scalar(conn, "insert into gym (code, name, language, timezone, valid_until) values ('trgb', 'B', 'es', 'UTC', date '2100-01-31') returning id")
            memberA = insertMember(conn, gymA, "trmembera")
            memberB = insertMember(conn, gymB, "trmemberb")
            exercise = scalar(conn, "select e.id from exercise e join exercise_translation t on t.exercise_id = e.id and t.locale = 'en' where e.gym_id is null and t.name = 'Bench press'")
        }
    }

    @AfterAll
    fun stop() = database.close()

    private fun scalar(conn: Connection, sql: String): String =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next().let { rs.getString(1) } } }

    private fun run(conn: Connection, sql: String) = conn.createStatement().use { it.executeUpdate(sql) }

    private fun insertMember(conn: Connection, gym: String, username: String): String {
        val id = scalar(conn, "insert into app_user (gym_id, username, display_name, role, status) values ('$gym', '$username', 'M', 'MEMBER', 'ACTIVE') returning id")
        run(conn, "insert into member_profile (user_id, gym_id, membership_valid_until) values ('$id', '$gym', date '2100-01-31')")
        return id
    }

    private class Plan(val program: String, val day: String, val programExercise: String)

    private fun plan(conn: Connection, gym: String, member: String, weekday: Int = 1): Plan {
        val program = scalar(conn, "insert into program (gym_id, member_id, source, name, days_per_week) values ('$gym', '$member', 'TRAINER', 'P', 1) returning id")
        val day = scalar(conn, "insert into program_day (gym_id, program_id, position, weekday, label) values ('$gym', '$program', 1, $weekday, 'D') returning id")
        val programExercise = scalar(conn, "insert into program_exercise (gym_id, program_day_id, exercise_id, sets, reps, position) values ('$gym', '$day', '$exercise', 3, 10, 1) returning id")
        return Plan(program, day, programExercise)
    }

    private fun insertSession(conn: Connection, gym: String, member: String, plan: Plan, scheduled: String = "2027-03-01", performed: String = scheduled): String = scalar(
        conn,
        "insert into workout_session (gym_id, member_id, program_id, program_day_id, scheduled_date, performed_on) " +
            "values ('$gym', '$member', '${plan.program}', '${plan.day}', date '$scheduled', date '$performed') returning id",
    )

    private fun insertLog(conn: Connection, gym: String, session: String, plan: Plan) =
        run(conn, "insert into exercise_log (gym_id, session_id, program_exercise_id) values ('$gym', '$session', '${plan.programExercise}')")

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
    fun `both tables enable and force row level security`() {
        database.owner().use { conn ->
            listOf("workout_session", "exercise_log").forEach {
                assertEquals("true,true", scalar(conn, "select relrowsecurity || ',' || relforcerowsecurity from pg_class where relname = '$it'"), it)
            }
        }
    }

    @Test
    fun `a gym sees and writes its own history only`() {
        database.system().use { conn ->
            val plan = plan(conn, gymA, memberA, weekday = 2)
            insertLog(conn, gymA, insertSession(conn, gymA, memberA, plan), plan)
        }
        listOf("workout_session", "exercise_log").forEach { table ->
            assertEquals(true, asApp(gymA, "MEMBER") { scalar(it, "select count(*) from $table").toInt() } >= 1, "$table is visible to its gym")
            assertEquals("0", asApp(gymB, "MEMBER") { scalar(it, "select count(*) from $table") }, "$table is invisible to gym B")
        }
        val other = database.system().use { plan(it, gymA, memberA, weekday = 3) }
        assertFailsWith<SQLException> { asApp(gymB, "MEMBER") { insertSession(it, gymA, memberA, other) } }
    }

    @Test
    fun `a session belongs to a member and a program of its own gym`() {
        database.system().use { conn ->
            val planA = plan(conn, gymA, memberA, weekday = 4)
            assertEquals("23503", sqlState { insertSession(database.system(), gymA, memberB, planA) })
            assertEquals("23503", sqlState { insertSession(database.system(), gymB, memberB, planA) })
        }
    }

    @Test
    fun `a member has one session per program day and scheduled date`() {
        database.system().use { conn ->
            val plan = plan(conn, gymA, memberA, weekday = 5)
            insertSession(conn, gymA, memberA, plan, "2027-03-02")
            assertEquals("23505", sqlState { insertSession(database.system(), gymA, memberA, plan, "2027-03-02") })
            insertSession(conn, gymA, memberA, plan, "2027-03-03", "2027-03-04")
        }
    }

    @Test
    fun `the performed date is the scheduled date or the day after`() {
        database.system().use { conn ->
            val plan = plan(conn, gymA, memberA, weekday = 6)
            assertEquals("23514", sqlState { insertSession(database.system(), gymA, memberA, plan, "2027-03-05", "2027-03-07") })
            assertEquals("23514", sqlState { insertSession(database.system(), gymA, memberA, plan, "2027-03-05", "2027-03-04") })
            insertSession(conn, gymA, memberA, plan, "2027-03-05", "2027-03-06")
        }
    }

    @Test
    fun `a log is unique per session and program exercise and belongs to a program exercise of its gym`() {
        database.system().use { conn ->
            val plan = plan(conn, gymA, memberA, weekday = 7)
            val session = insertSession(conn, gymA, memberA, plan, "2027-03-07")
            insertLog(conn, gymA, session, plan)
            assertEquals("23505", sqlState { insertLog(database.system(), gymA, session, plan) })
            val second = scalar(conn, "insert into program_exercise (gym_id, program_day_id, exercise_id, sets, reps, position) values ('$gymA', '${plan.day}', '$exercise', 3, 10, 2) returning id")
            assertEquals("23503", sqlState { insertLog(database.system(), gymB, session, Plan(plan.program, plan.day, second)) })
        }
    }

    @Test
    fun `a retired program exercise keeps its logs`() {
        database.system().use { conn ->
            val plan = plan(conn, gymA, memberA, weekday = 1)
            insertLog(conn, gymA, insertSession(conn, gymA, memberA, plan, "2027-04-05"), plan)
            run(conn, "update program_exercise set removed_at = now() where id = '${plan.programExercise}'")
            assertEquals("1", scalar(conn, "select count(*) from exercise_log where program_exercise_id = '${plan.programExercise}'"))
        }
    }

    @Test
    fun `deleting a member deletes their sessions and logs`() {
        database.system().use { conn ->
            val member = insertMember(conn, gymA, "doomed${UUID.randomUUID().toString().take(6)}")
            val plan = plan(conn, gymA, member, weekday = 2)
            insertLog(conn, gymA, insertSession(conn, gymA, member, plan, "2027-05-04"), plan)
            run(conn, "delete from member_profile where user_id = '$member'")
            run(conn, "delete from app_user where id = '$member'")
            assertEquals("0,0", scalar(conn, "select (select count(*) from workout_session where member_id = '$member') || ',' || (select count(*) from exercise_log where program_exercise_id = '${plan.programExercise}')"))
        }
    }
}
