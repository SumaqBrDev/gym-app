package com.stratai.gym.saas.training.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** A clock the tests move by hand, so "today" never depends on when the suite runs. */
class MutableClock(@Volatile private var now: Instant) : Clock() {
    fun set(instant: String) {
        now = Instant.parse(instant)
    }

    override fun instant(): Instant = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
}

@TestConfiguration(proxyBeanMethods = false)
class MutableClockConfiguration {
    @Bean
    @Primary
    fun mutableClock(): MutableClock = MutableClock(Instant.parse("2027-03-01T10:00:00Z"))
}

/**
 * `/members/{id}/workouts/...` and `/members/{id}/today` through the real security chain and database (workout-tracking:
 * Log completed exercise, Log date rules, Attendance, Read-only and tenancy, Today's workout view). 2027-03-01 is a Monday.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class, MutableClockConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class WorkoutEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val clock: MutableClock,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    private val json = JsonMapper()

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private class Account(val id: UUID, val clerkId: String, val gymId: UUID)

    private fun seedGym(timezone: String = "UTC"): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject("insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', ?, date '2100-01-01') returning id", UUID::class.java, unique("g"), timezone)
        },
    )

    private fun seedUser(gymId: UUID, role: String, trainer: Account? = null, membershipUntil: String = "2100-01-01"): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, 'ACTIVE') returning id",
                    UUID::class.java, gymId, clerkId, unique("u"), role,
                )
            },
        )
        if (role == "MEMBER") {
            asSystem { jdbc.update("insert into member_profile (user_id, gym_id, trainer_id, membership_valid_until) values (?, ?, ?, date '$membershipUntil')", id, gymId, trainer?.id) }
        }
        return Account(id, clerkId, gymId)
    }

    private class Gym(val id: UUID, val admin: Account, val trainer: Account, val member: Account)

    private fun gym(timezone: String = "UTC", membershipUntil: String = "2100-01-01"): Gym {
        val id = seedGym(timezone)
        val trainer = seedUser(id, "TRAINER")
        return Gym(id, seedUser(id, "GYM_ADMIN"), trainer, seedUser(id, "MEMBER", trainer, membershipUntil))
    }

    /** The program a member follows: for each ISO weekday, the ids of its program exercises in order. */
    private class Plan(val programId: UUID, val exercises: Map<Int, List<UUID>>)

    /** Seeds an active program with [weekdays] (weekday to number of exercises), followed since [since]. */
    private fun follow(member: Account, weekdays: Map<Int, Int>, since: String = "2027-01-01"): Plan {
        val bench = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "select e.id from exercise e join exercise_translation t on t.exercise_id = e.id and t.locale = 'en' where e.gym_id is null and e.archived_at is null and t.name = 'Bench press'",
                    UUID::class.java,
                )
            },
        )
        val programId = UUID.randomUUID()
        val exercises = weekdays.mapValues { (_, count) -> List(count) { UUID.randomUUID() } }
        asSystem {
            jdbc.update("insert into program (id, gym_id, member_id, source, name, days_per_week) values (?, ?, ?, 'TRAINER', 'Plan', ?)", programId, member.gymId, member.id, weekdays.size)
            weekdays.keys.forEachIndexed { index, weekday ->
                val dayId = UUID.randomUUID()
                jdbc.update("insert into program_day (id, gym_id, program_id, position, weekday, label) values (?, ?, ?, ?, ?, ?)", dayId, member.gymId, programId, index + 1, weekday, "Day $weekday")
                exercises.getValue(weekday).forEachIndexed { position, id ->
                    jdbc.update("insert into program_exercise (id, gym_id, program_day_id, exercise_id, sets, reps, position) values (?, ?, ?, ?, 3, 10, ?)", id, member.gymId, dayId, bench, position + 1)
                }
            }
            jdbc.update("update member_profile set active_program_id = ?, active_program_since = date '$since' where user_id = ?", programId, member.id)
        }
        return Plan(programId, exercises)
    }

    private fun call(caller: Account, method: HttpMethod, path: String, body: String? = null): ResultActions = mvc.perform(
        request(method, path).header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = caller.clerkId)}").apply {
            if (body != null) contentType(MediaType.APPLICATION_JSON).content(body)
        },
    )

    private fun body(call: ResultActions): JsonNode = json.readTree(call.andReturn().response.contentAsString)

    private fun log(caller: Account, member: Account, date: String, exercise: UUID, body: String? = null) =
        call(caller, HttpMethod.PUT, "/members/${member.id}/workouts/$date/exercises/$exercise", body)

    private fun unlog(caller: Account, member: Account, date: String, exercise: UUID) =
        call(caller, HttpMethod.DELETE, "/members/${member.id}/workouts/$date/exercises/$exercise")

    private fun today(caller: Account, member: Account) = call(caller, HttpMethod.GET, "/members/${member.id}/today")

    private fun logs(member: Account): Long = checkNotNull(asSystem { jdbc.queryForObject("select count(*) from exercise_log l join workout_session s on s.id = l.session_id where s.member_id = ?", Long::class.java, member.id) })

    private fun sessions(member: Account): List<String> = asSystem {
        jdbc.queryForList("select scheduled_date || '/' || performed_on from workout_session where member_id = ? order by scheduled_date", String::class.java, member.id).filterNotNull()
    }.orEmpty()

    private fun at(instant: String) = clock.set(instant)

    @Test
    fun `a member checks off today's exercise and repeating it creates no duplicate`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 2, 2 to 1))
        at("2027-03-01T10:00:00Z")

        val first = body(log(gym.member, gym.member, "2027-03-01", plan.exercises.getValue(1)[0]).andExpect(status().isOk))
        assertEquals(listOf("2027-03-01", "2027-03-01", plan.exercises.getValue(1)[0].toString(), true), listOf(first["scheduledDate"].asString(), first["performedOn"].asString(), first["programExerciseId"].asString(), first["completed"].asBoolean()))
        log(gym.member, gym.member, "2027-03-01", plan.exercises.getValue(1)[0]).andExpect(status().isOk)

        assertEquals(1, logs(gym.member))
        assertEquals(listOf("2027-03-01/2027-03-01"), sessions(gym.member))
    }

    @Test
    fun `unchecking removes the log and is repeatable`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 2))
        at("2027-03-01T10:00:00Z")
        val exercise = plan.exercises.getValue(1)[0]
        log(gym.member, gym.member, "2027-03-01", exercise).andExpect(status().isOk)

        unlog(gym.member, gym.member, "2027-03-01", exercise).andExpect(status().isNoContent)
        unlog(gym.member, gym.member, "2027-03-01", exercise).andExpect(status().isNoContent)

        assertEquals(0, logs(gym.member))
        assertEquals(emptyList(), sessions(gym.member), "a session with nothing left in it is gone")
        unlog(gym.member, gym.member, "2027-02-27", exercise).andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("LOG_DATE_NOT_ALLOWED"))
    }

    @Test
    fun `an exercise that is not in the active program is not found`() {
        val gym = gym()
        follow(gym.member, mapOf(1 to 1))
        val outsider = gym()
        val other = follow(outsider.member, mapOf(1 to 1))
        at("2027-03-01T10:00:00Z")

        log(gym.member, gym.member, "2027-03-01", UUID.randomUUID()).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        log(gym.member, gym.member, "2027-03-01", other.exercises.getValue(1)[0]).andExpect(status().isNotFound)
        assertEquals(0, logs(gym.member) + logs(outsider.member))
    }

    @Test
    fun `dates outside today and yesterday, or not scheduled for the exercise, are refused with LOG_DATE_NOT_ALLOWED`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 1, 2 to 1))
        at("2027-03-01T10:00:00Z")

        listOf("2027-03-02" to "tomorrow", "2027-02-27" to "two days ago", "2027-02-22" to "a week ago").forEach { (date, why) ->
            log(gym.member, gym.member, date, plan.exercises.getValue(1)[0]).andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("LOG_DATE_NOT_ALLOWED"))
            assertEquals(0, logs(gym.member), why)
        }
        // Today is Monday: Tuesday's exercise belongs to another weekday, so no date makes it loggable now.
        log(gym.member, gym.member, "2027-03-01", plan.exercises.getValue(2)[0]).andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("LOG_DATE_NOT_ALLOWED"))
        log(gym.member, gym.member, "not-a-date", plan.exercises.getValue(1)[0]).andExpect(status().isBadRequest)
    }

    @Test
    fun `an off-schedule day without a missed yesterday allows no logging`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 1))
        at("2027-03-03T10:00:00Z")

        listOf("2027-03-03", "2027-03-02").forEach { date ->
            log(gym.member, gym.member, date, plan.exercises.getValue(1)[0]).andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("LOG_DATE_NOT_ALLOWED"))
        }
    }

    @Test
    fun `yesterday's missed day is made up today, and the log keeps its scheduled date`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 1, 2 to 1))
        at("2027-03-02T10:00:00Z")

        val makeUp = body(log(gym.member, gym.member, "2027-03-01", plan.exercises.getValue(1)[0]).andExpect(status().isOk))
        assertEquals(listOf("2027-03-01", "2027-03-02"), listOf(makeUp["scheduledDate"].asString(), makeUp["performedOn"].asString()))
        log(gym.member, gym.member, "2027-03-02", plan.exercises.getValue(2)[0]).andExpect(status().isOk)

        assertEquals(listOf("2027-03-01/2027-03-02", "2027-03-02/2027-03-02"), sessions(gym.member))
        assertEquals(2, logs(gym.member))
    }

    @Test
    fun `a day before the program was chosen is not a missed day`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 1, 2 to 1), since = "2027-03-02")
        at("2027-03-02T10:00:00Z")

        log(gym.member, gym.member, "2027-03-01", plan.exercises.getValue(1)[0]).andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("LOG_DATE_NOT_ALLOWED"))
        log(gym.member, gym.member, "2027-03-02", plan.exercises.getValue(2)[0]).andExpect(status().isOk)
        assertEquals(1, logs(gym.member))
    }

    @Test
    fun `a partly done day offers only what remains as a make-up, and logging a done exercise again changes nothing`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 3, 3 to 1))
        val monday = plan.exercises.getValue(1)
        at("2027-03-01T18:00:00Z")
        log(gym.member, gym.member, "2027-03-01", monday[0]).andExpect(status().isOk)
        at("2027-03-02T09:00:00Z")

        val view = body(today(gym.member, gym.member).andExpect(status().isOk))
        assertEquals("REST_DAY", view["state"].asString())
        assertNull(view["today"].takeUnless { it.isNull })
        assertEquals("2027-03-01", view["makeUp"]["scheduledDate"].asString())
        assertEquals(listOf(monday[1].toString(), monday[2].toString()), view["makeUp"]["exercises"].values().map { it["programExerciseId"].asString() })

        log(gym.member, gym.member, "2027-03-01", monday[0]).andExpect(status().isOk)
        log(gym.member, gym.member, "2027-03-01", monday[1]).andExpect(status().isOk)
        assertEquals(2, logs(gym.member))
        assertEquals(listOf("2027-03-01/2027-03-01"), sessions(gym.member), "the session keeps the date of the first log")
        val remaining = body(today(gym.member, gym.member))["makeUp"]["exercises"].values().map { it["programExerciseId"].asString() }
        assertEquals(listOf(monday[2].toString()), remaining)
        log(gym.member, gym.member, "2027-03-01", monday[2]).andExpect(status().isOk)
        assertNull(body(today(gym.member, gym.member))["makeUp"].takeUnless { it.isNull }, "nothing is left to make up")
    }

    @Test
    fun `a member can do the make-up and the day itself when the make-up day is also scheduled`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 1, 2 to 2))
        at("2027-03-02T10:00:00Z")

        val view = body(today(gym.member, gym.member).andExpect(status().isOk))
        assertEquals("SCHEDULED", view["state"].asString())
        assertEquals("2027-03-02", view["today"]["scheduledDate"].asString())
        assertEquals(2, view["today"]["exercises"].size())
        assertEquals("2027-03-01", view["makeUp"]["scheduledDate"].asString())
        assertEquals(1, view["makeUp"]["exercises"].size())
        assertEquals(listOf(false, false), view["today"]["exercises"].values().map { it["completed"].asBoolean() })

        log(gym.member, gym.member, "2027-03-02", plan.exercises.getValue(2)[1]).andExpect(status().isOk)
        val after = body(today(gym.member, gym.member))
        assertEquals(listOf(false, true), after["today"]["exercises"].values().map { it["completed"].asBoolean() })
        assertEquals(true, after["today"]["attended"].asBoolean(), "a logged exercise implies attendance")
        assertEquals(false, after["makeUp"]["attended"].asBoolean())
    }

    @Test
    fun `the today view shows the rest day and the no-program state`() {
        val gym = gym()
        at("2027-03-04T10:00:00Z")
        val noProgram = body(today(gym.member, gym.member).andExpect(status().isOk))
        assertEquals(listOf("NO_PROGRAM", true, true), listOf(noProgram["state"].asString(), noProgram["today"].isNull, noProgram["makeUp"].isNull))

        follow(gym.member, mapOf(1 to 1, 2 to 1))
        val rest = body(today(gym.member, gym.member).andExpect(status().isOk))
        assertEquals(listOf("REST_DAY", "2027-03-04", true, true), listOf(rest["state"].asString(), rest["date"].asString(), rest["today"].isNull, rest["makeUp"].isNull))
    }

    @Test
    fun `a client supplied performed date is ignored`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 1))
        at("2027-03-01T10:00:00Z")

        val logged = body(log(gym.member, gym.member, "2027-03-01", plan.exercises.getValue(1)[0], """{"performedOn":"2020-01-01","scheduledDate":"2020-01-01"}""").andExpect(status().isOk))
        assertEquals("2027-03-01", logged["performedOn"].asString())
        assertEquals(listOf("2027-03-01/2027-03-01"), sessions(gym.member))
    }

    @Test
    fun `today follows the gym timezone, not the server's`() {
        val lima = gym("America/Lima")
        val limaPlan = follow(lima.member, mapOf(7 to 1))
        // 03:00 UTC on 03-01 is still Sunday 22:00 in Lima.
        at("2027-03-01T03:00:00Z")
        val logged = body(log(lima.member, lima.member, "2027-02-28", limaPlan.exercises.getValue(7)[0]).andExpect(status().isOk))
        assertEquals("2027-02-28", logged["performedOn"].asString())
        assertEquals("2027-02-28", body(today(lima.member, lima.member))["date"].asString())

        val kiritimati = gym("Pacific/Kiritimati")
        val kiritimatiPlan = follow(kiritimati.member, mapOf(1 to 1, 2 to 1))
        // 09:59:59 UTC is Monday 23:59:59 at UTC+14 and one second later is already Tuesday.
        at("2027-03-01T09:59:59Z")
        assertEquals("2027-03-01", body(today(kiritimati.member, kiritimati.member))["date"].asString())
        log(kiritimati.member, kiritimati.member, "2027-03-02", kiritimatiPlan.exercises.getValue(2)[0]).andExpect(status().isUnprocessableContent)
        at("2027-03-01T10:00:00Z")
        assertEquals("2027-03-02", body(today(kiritimati.member, kiritimati.member))["date"].asString())
        val makeUp = body(log(kiritimati.member, kiritimati.member, "2027-03-01", kiritimatiPlan.exercises.getValue(1)[0]).andExpect(status().isOk))
        assertEquals("2027-03-02", makeUp["performedOn"].asString())
        log(kiritimati.member, kiritimati.member, "2027-03-02", kiritimatiPlan.exercises.getValue(2)[0]).andExpect(status().isOk)
    }

    @Test
    fun `an expired member reads but cannot write, and trainers and admins never write logs`() {
        val gym = gym(membershipUntil = "2027-02-15")
        val plan = follow(gym.member, mapOf(1 to 1))
        at("2027-03-01T10:00:00Z")

        today(gym.member, gym.member).andExpect(status().isOk)
        log(gym.member, gym.member, "2027-03-01", plan.exercises.getValue(1)[0]).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXPIRED"))
        unlog(gym.member, gym.member, "2027-03-01", plan.exercises.getValue(1)[0]).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXPIRED"))

        val active = gym()
        val activePlan = follow(active.member, mapOf(1 to 1))
        listOf(active.trainer, active.admin).forEach { staff ->
            log(staff, active.member, "2027-03-01", activePlan.exercises.getValue(1)[0]).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
            unlog(staff, active.member, "2027-03-01", activePlan.exercises.getValue(1)[0]).andExpect(status().isForbidden)
        }
        assertEquals(0, logs(active.member) + logs(gym.member))
    }

    @Test
    fun `the member, the assigned trainer and the admin read the day, anyone else gets 404`() {
        val gym = gym()
        follow(gym.member, mapOf(1 to 1))
        at("2027-03-01T10:00:00Z")
        listOf(gym.member, gym.trainer, gym.admin).forEach { reader ->
            assertEquals("SCHEDULED", body(today(reader, gym.member).andExpect(status().isOk))["state"].asString())
        }
        val otherTrainer = seedUser(gym.id, "TRAINER")
        val otherMember = seedUser(gym.id, "MEMBER", gym.trainer)
        val foreign = gym()
        listOf(otherTrainer, otherMember, foreign.admin, foreign.member).forEach { stranger ->
            today(stranger, gym.member).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        }
    }

    @Test
    fun `a member cannot log for another member, nor in another gym`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 1))
        val neighbour = seedUser(gym.id, "MEMBER", gym.trainer)
        val foreign = gym()
        at("2027-03-01T10:00:00Z")

        listOf(neighbour, foreign.member).forEach { intruder ->
            log(intruder, gym.member, "2027-03-01", plan.exercises.getValue(1)[0]).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
            unlog(intruder, gym.member, "2027-03-01", plan.exercises.getValue(1)[0]).andExpect(status().isNotFound)
        }
        assertEquals(0, logs(gym.member))
    }

    @Test
    fun `attendance is toggled for a loggable day without exercises, and an exercise implies it`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 1, 2 to 1))
        at("2027-03-01T10:00:00Z")

        val on = body(call(gym.member, HttpMethod.PUT, "/members/${gym.member.id}/workouts/2027-03-01/attendance", """{"attended":true}""").andExpect(status().isOk))
        assertEquals(listOf("2027-03-01", true), listOf(on["scheduledDate"].asString(), on["attended"].asBoolean()))
        assertEquals(true, body(today(gym.member, gym.member))["today"]["attended"].asBoolean())
        assertEquals(0, logs(gym.member))

        val off = body(call(gym.member, HttpMethod.PUT, "/members/${gym.member.id}/workouts/2027-03-01/attendance", """{"attended":false}""").andExpect(status().isOk))
        assertEquals(false, off["attended"].asBoolean())
        assertEquals(emptyList(), sessions(gym.member))

        log(gym.member, gym.member, "2027-03-01", plan.exercises.getValue(1)[0]).andExpect(status().isOk)
        val implied = body(call(gym.member, HttpMethod.PUT, "/members/${gym.member.id}/workouts/2027-03-01/attendance", """{"attended":false}""").andExpect(status().isOk))
        assertEquals(true, implied["attended"].asBoolean(), "a logged exercise counts as attended whatever the toggle says")
    }

    @Test
    fun `attendance obeys the same date, role and body rules`() {
        val gym = gym()
        follow(gym.member, mapOf(1 to 1))
        val path = "/members/${gym.member.id}/workouts/%s/attendance"
        at("2027-03-02T10:00:00Z")

        call(gym.member, HttpMethod.PUT, path.format("2027-03-01"), """{"attended":true}""").andExpect(status().isOk)
        call(gym.member, HttpMethod.PUT, path.format("2027-03-02"), """{"attended":true}""").andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("LOG_DATE_NOT_ALLOWED"))
        call(gym.member, HttpMethod.PUT, path.format("2027-02-28"), """{"attended":true}""").andExpect(status().isUnprocessableContent)
        call(gym.member, HttpMethod.PUT, path.format("2027-03-01"), """{"attended":true,"performedOn":"2027-03-02"}""").andExpect(status().isBadRequest)
        call(gym.member, HttpMethod.PUT, path.format("2027-03-01"), """{}""").andExpect(status().isBadRequest)
        call(gym.trainer, HttpMethod.PUT, path.format("2027-03-01"), """{"attended":true}""").andExpect(status().isForbidden)
        call(gym().member, HttpMethod.PUT, path.format("2027-03-01"), """{"attended":true}""").andExpect(status().isNotFound)
    }
}
