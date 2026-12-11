package com.stratai.gym.saas.training.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.StatementCounter
import com.stratai.gym.saas.StatementCountingConfiguration
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * `GET /members/{id}/progress` through the real security chain and database (progress-metrics). Sessions are written
 * straight to the tables, so the dates of the tests are not bound to the log window of the logging endpoints.
 * 2027-03-01 is a Monday and the test clock stands on Wednesday 2027-03-10 unless a test moves it.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class, MutableClockConfiguration::class, StatementCountingConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class ProgressEndpointsTest @Autowired constructor(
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

    private fun seedUser(gymId: UUID, role: String, trainer: Account? = null, membershipUntil: String = "2100-01-01", displayName: String = "Ana", status: String = "ACTIVE"): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, ?, ?, ?) returning id",
                    UUID::class.java, gymId, clerkId, unique("u"), displayName, role, status,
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

    /** A program of [member]: for each ISO weekday, the ids of the program day and of its exercises. */
    private class Plan(val programId: UUID, val days: Map<Int, UUID>, val exercises: Map<Int, List<UUID>>)

    /** Seeds a program with [weekdays] (weekday to number of exercises) and makes it the one the member follows. */
    private fun follow(member: Account, weekdays: Map<Int, Int>): Plan {
        val exercise = checkNotNull(asSystem { jdbc.queryForObject("select id from exercise where gym_id is null and archived_at is null limit 1", UUID::class.java) })
        val programId = UUID.randomUUID()
        val days = weekdays.mapValues { UUID.randomUUID() }
        val exercises = weekdays.mapValues { (_, count) -> List(count) { UUID.randomUUID() } }
        asSystem {
            jdbc.update("insert into program (id, gym_id, member_id, source, name, days_per_week) values (?, ?, ?, 'TRAINER', 'Plan', ?)", programId, member.gymId, member.id, weekdays.size)
            weekdays.keys.forEachIndexed { index, weekday ->
                jdbc.update("insert into program_day (id, gym_id, program_id, position, weekday, label) values (?, ?, ?, ?, ?, ?)", days.getValue(weekday), member.gymId, programId, index + 1, weekday, "Day $weekday")
                exercises.getValue(weekday).forEachIndexed { position, id ->
                    jdbc.update("insert into program_exercise (id, gym_id, program_day_id, exercise_id, sets, reps, position) values (?, ?, ?, ?, 3, 10, ?)", id, member.gymId, days.getValue(weekday), exercise, position + 1)
                }
            }
            jdbc.update("update member_profile set active_program_id = ?, active_program_since = date '2027-01-01' where user_id = ?", programId, member.id)
        }
        return Plan(programId, days, exercises)
    }

    private fun activate(member: Account, plan: Plan) {
        asSystem { jdbc.update("update member_profile set active_program_id = ? where user_id = ?", plan.programId, member.id) }
    }

    /** The member did [count] exercises of the plan's [weekday] for [scheduledDate], on [performedOn] (the same day unless it was a make-up). */
    private fun did(member: Account, plan: Plan, weekday: Int, scheduledDate: String, count: Int, performedOn: String = scheduledDate, attended: Boolean = false) {
        asSystem {
            val session = checkNotNull(
                jdbc.queryForObject(
                    "insert into workout_session (gym_id, member_id, program_id, program_day_id, scheduled_date, performed_on, attended) values (?, ?, ?, ?, date '$scheduledDate', date '$performedOn', ?) returning id",
                    UUID::class.java, member.gymId, member.id, plan.programId, plan.days.getValue(weekday), attended,
                ),
            )
            plan.exercises.getValue(weekday).take(count).forEach {
                jdbc.update("insert into exercise_log (gym_id, session_id, program_exercise_id) values (?, ?, ?)", member.gymId, session, it)
            }
        }
    }

    private fun progress(caller: Account, member: Account, query: String = ""): ResultActions =
        mvc.perform(get("/members/${member.id}/progress$query").header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = caller.clerkId)}"))

    private fun body(call: ResultActions): JsonNode = json.readTree(call.andExpect(status().isOk).andReturn().response.contentAsString)

    private fun JsonNode.numbers() = listOf("planned", "executed", "percent", "plannedDays", "attendedDays").map { this[it].asInt() }

    private fun at(instant: String) = clock.set(instant)

    @Test
    fun `the week of today is executed against everything the active program schedules in it`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 4, 3 to 5, 5 to 4))
        at("2027-03-10T10:00:00Z")
        did(gym.member, plan, 1, "2027-03-08", 4)
        did(gym.member, plan, 3, "2027-03-10", 5)

        val result = body(progress(gym.member, gym.member, "?period=WEEK"))

        assertEquals(listOf(13, 9, 69, 3, 2), result.numbers())
        assertEquals("OK", result["state"].asString())
        assertEquals(plan.programId.toString(), result["programId"].asString())
        assertEquals(listOf("WEEK", "2027-03-08", "2027-03-14"), listOf("kind", "from", "to").map { result["period"][it].asString() })
    }

    @Test
    fun `the month counts its five Mondays and defaults the date to today`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 4))
        at("2027-03-10T10:00:00Z")
        did(gym.member, plan, 1, "2027-03-01", 4)
        did(gym.member, plan, 1, "2027-03-08", 2)

        val result = body(progress(gym.member, gym.member, "?period=MONTH"))

        assertEquals(listOf(20, 6, 30, 5, 2), result.numbers())
        assertEquals(listOf("2027-03-01", "2027-03-31"), listOf("from", "to").map { result["period"][it].asString() })
    }

    @Test
    fun `a date picks another period and the logs of other periods stay out`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 2))
        at("2027-03-10T10:00:00Z")
        did(gym.member, plan, 1, "2027-03-01", 2)
        did(gym.member, plan, 1, "2027-03-08", 1)

        assertEquals(listOf(2, 2, 100, 1, 1), body(progress(gym.member, gym.member, "?period=WEEK&date=2027-03-03")).numbers())
        assertEquals(listOf(2, 1, 50, 1, 1), body(progress(gym.member, gym.member, "?period=WEEK&date=2027-03-14")).numbers())
    }

    @Test
    fun `only the active program counts and switching back counts the earlier logs again`() {
        val gym = gym()
        val first = follow(gym.member, mapOf(1 to 3, 2 to 3))
        at("2027-03-10T10:00:00Z")
        did(gym.member, first, 1, "2027-03-08", 3)
        did(gym.member, first, 2, "2027-03-09", 3)
        val second = follow(gym.member, mapOf(3 to 4))
        did(gym.member, second, 3, "2027-03-10", 3)

        assertEquals(listOf(4, 3, 75, 1, 1), body(progress(gym.member, gym.member, "?period=WEEK")).numbers())

        activate(gym.member, first)
        assertEquals(listOf(6, 6, 100, 2, 2), body(progress(gym.member, gym.member, "?period=WEEK")).numbers())
    }

    @Test
    fun `a day retired from the program leaves both the plan and the count`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 4, 2 to 4))
        at("2027-03-10T10:00:00Z")
        did(gym.member, plan, 1, "2027-03-08", 4)
        did(gym.member, plan, 2, "2027-03-09", 4)
        asSystem { jdbc.update("update program_day set removed_at = now() where id = ?", plan.days.getValue(2)) }

        val result = body(progress(gym.member, gym.member, "?period=WEEK"))

        assertEquals(listOf(4, 4, 100, 1, 1), result.numbers())
    }

    @Test
    fun `a make-up counts toward the week and the attendance of the day it fulfills`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(7 to 4, 1 to 2))
        at("2027-03-10T10:00:00Z")
        did(gym.member, plan, 7, "2027-03-07", 4, performedOn = "2027-03-08")

        val before = body(progress(gym.member, gym.member, "?period=WEEK&date=2027-03-04"))
        val after = body(progress(gym.member, gym.member, "?period=WEEK&date=2027-03-10"))

        assertEquals(listOf(6, 4, 67, 2, 1), before.numbers())
        assertEquals(listOf(6, 0, 0, 2, 0), after.numbers())
    }

    @Test
    fun `a make-up across a month boundary counts toward the earlier month`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(7 to 4))
        at("2027-02-01T10:00:00Z")
        did(gym.member, plan, 7, "2027-01-31", 4, performedOn = "2027-02-01")

        assertEquals(listOf(20, 4, 20, 5, 1), body(progress(gym.member, gym.member, "?period=MONTH&date=2027-01-15")).numbers())
        assertEquals(listOf(16, 0, 0, 4, 0), body(progress(gym.member, gym.member, "?period=MONTH&date=2027-02-15")).numbers())
    }

    @Test
    fun `an exercise retired from the program leaves both the plan and the count`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 3))
        at("2027-03-10T10:00:00Z")
        did(gym.member, plan, 1, "2027-03-08", 3)
        asSystem { jdbc.update("update program_exercise set removed_at = now() where id = ?", plan.exercises.getValue(1)[2]) }

        assertEquals(listOf(2, 2, 100, 1, 1), body(progress(gym.member, gym.member, "?period=WEEK")).numbers())
    }

    @Test
    fun `a day is attended by the toggle alone and a date is counted once`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 2, 3 to 2))
        at("2027-03-10T10:00:00Z")
        did(gym.member, plan, 1, "2027-03-08", 0, attended = true)
        did(gym.member, plan, 3, "2027-03-10", 2, attended = true)

        assertEquals(listOf(4, 2, 50, 2, 2), body(progress(gym.member, gym.member, "?period=WEEK")).numbers())
    }

    @Test
    fun `a member without a program and a program without exercises are states, not percentages`() {
        val none = gym()
        val empty = gym()
        follow(empty.member, mapOf(2 to 0))
        at("2027-03-10T10:00:00Z")

        val noProgram = body(progress(none.member, none.member))
        val noPlan = body(progress(empty.member, empty.member))

        assertEquals("NO_PROGRAM", noProgram["state"].asString())
        assertTrue(noProgram["percent"].isNull && noProgram["programId"].isNull)
        assertEquals("NO_PLAN", noPlan["state"].asString())
        assertTrue(noPlan["percent"].isNull)
        assertEquals(listOf(0, 1), listOf(noPlan["planned"].asInt(), noPlan["plannedDays"].asInt()))
    }

    @Test
    fun `the week follows the gym timezone, not the server's`() {
        val gym = gym("America/Sao_Paulo")
        follow(gym.member, mapOf(1 to 1))
        at("2027-03-08T02:00:00Z") // Monday in UTC, still Sunday 23:00 in Sao Paulo

        val result = body(progress(gym.member, gym.member))

        assertEquals(listOf("2027-03-01", "2027-03-07"), listOf("from", "to").map { result["period"][it].asString() })
    }

    @Test
    fun `the member, the assigned trainer and the admin read it, an expired member too`() {
        val gym = gym(membershipUntil = "2020-01-01")
        follow(gym.member, mapOf(1 to 1))
        at("2027-03-10T10:00:00Z")

        listOf(gym.member, gym.trainer, gym.admin).forEach { progress(it, gym.member).andExpect(status().isOk) }
    }

    @Test
    fun `anyone else gets not found`() {
        val gym = gym()
        val otherTrainer = seedUser(gym.id, "TRAINER")
        val otherMember = seedUser(gym.id, "MEMBER")
        val outsider = gym()
        at("2027-03-10T10:00:00Z")

        listOf(otherTrainer, otherMember, outsider.admin, outsider.member).forEach {
            progress(it, gym.member).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        }
        progress(gym.member, UUID.randomUUID().let { Account(it, "", gym.id) }).andExpect(status().isNotFound)
    }

    @Test
    fun `a period or a date that is not one is a validation failure`() {
        val gym = gym()

        progress(gym.member, gym.member, "?period=YEAR").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        progress(gym.member, gym.member, "?date=tomorrow").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
    }

    @Test
    fun `a date outside 2000 to 2100 is a validation failure, never a server error`() {
        val gym = gym()
        follow(gym.member, mapOf(1 to 1))
        at("2027-03-10T10:00:00Z")

        listOf("1999-12-31", "2101-01-01", "9999-12-31", "+999999999-12-31", "-999999999-01-01").forEach {
            progress(gym.member, gym.member, "?period=MONTH&date=$it").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
        listOf("2000-01-01", "2100-12-31").forEach { progress(gym.member, gym.member, "?period=WEEK&date=$it").andExpect(status().isOk) }
    }

    private fun overview(caller: Account, query: String = ""): ResultActions =
        mvc.perform(get("/trainer/members$query").header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = caller.clerkId)}"))

    private fun JsonNode.items(): Map<String, JsonNode> = this["items"].associateBy { it["memberId"].asString() }

    @Test
    fun `a trainer lists their active members and nobody else's, in name order`() {
        val gym = gym()
        val ada = seedUser(gym.id, "MEMBER", gym.trainer, displayName = "Ada")
        val bea = seedUser(gym.id, "MEMBER", gym.trainer, displayName = "Bea")
        seedUser(gym.id, "MEMBER", gym.trainer, displayName = "Dan", status = "DISABLED")
        // Self-registered members who are not approved yet (or were declined) never reach a trainer, and so never reach an old Android build.
        seedUser(gym.id, "MEMBER", gym.trainer, displayName = "Eve", status = "AWAITING_APPROVAL")
        seedUser(gym.id, "MEMBER", gym.trainer, displayName = "Fay", status = "REJECTED")
        val other = seedUser(gym.id, "TRAINER")
        seedUser(gym.id, "MEMBER", other, displayName = "Zoe")
        seedUser(gym.id, "MEMBER", displayName = "Una")
        gym().let { seedUser(it.id, "MEMBER", it.trainer, displayName = "Ava") }

        val result = body(overview(gym.trainer))

        val items: List<JsonNode> = result["items"].toList()
        assertEquals(listOf(ada.id, gym.member.id, bea.id).map { it.toString() }, items.map { it["memberId"].asString() })
        assertEquals(listOf("Ada", "Ana", "Bea"), items.map { it["displayName"].asString() })
        assertTrue(items.none { it.has("status") })
        assertTrue(items.all { it["username"].asString().isNotBlank() && (it["monthlyProgress"] == null || it["monthlyProgress"].isNull) })
        assertEquals(0, body(overview(seedUser(gym.id, "TRAINER")))["items"].size())
    }

    @Test
    fun `the monthly progress is of the current month on the calendar of the gym`() {
        val gym = gym("America/Sao_Paulo")
        val plan = follow(gym.member, mapOf(1 to 4))
        val bea = seedUser(gym.id, "MEMBER", gym.trainer, displayName = "Bea")
        val cat = seedUser(gym.id, "MEMBER", gym.trainer, displayName = "Cat")
        val catPlan = follow(cat, mapOf(3 to 1))
        at("2027-04-01T02:00:00Z") // April in UTC, still 2027-03-31 23:00 in Sao Paulo
        did(gym.member, plan, 1, "2027-03-01", 4)
        did(gym.member, plan, 1, "2027-03-29", 4)
        did(cat, catPlan, 3, "2027-03-03", 1)
        did(cat, catPlan, 3, "2027-04-07", 1)

        val items = body(overview(gym.trainer, "?include=monthlyProgress")).items()

        val ana = items.getValue(gym.member.id.toString())["monthlyProgress"]
        assertEquals(listOf(20, 8, 40, 5, 2), ana.numbers())
        assertEquals(listOf("MONTH", "2027-03-01", "2027-03-31"), listOf("kind", "from", "to").map { ana["period"][it].asString() })
        assertEquals(plan.programId.toString(), ana["programId"].asString())
        assertEquals(listOf(5, 1, 20, 5, 1), items.getValue(cat.id.toString())["monthlyProgress"].numbers())
        val none = items.getValue(bea.id.toString())["monthlyProgress"]
        assertEquals("NO_PROGRAM", none["state"].asString())
        assertTrue(none["programId"].isNull && none["percent"].isNull)
    }

    @Test
    fun `only the trainer lists their members, and only monthlyProgress can be included`() {
        val gym = gym()
        at("2027-03-10T10:00:00Z")

        listOf(gym.admin, gym.member).forEach {
            overview(it).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        }
        listOf("?include=weeklyProgress", "?include=", "?include=monthlyProgress,x", "?include=monthlyProgress&include=x", "?include=MONTHLYPROGRESS").forEach {
            overview(gym.trainer, it).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
    }

    @Test
    fun `the statements of the overview do not grow with the number of members`() {
        val gym = gym()
        follow(gym.member, mapOf(1 to 2, 3 to 2))
        at("2027-03-10T10:00:00Z")
        fun statements() = (1..3).minOf { StatementCounter.during { body(overview(gym.trainer, "?include=monthlyProgress")) } }

        val withOne = statements()
        repeat(11) {
            val member = seedUser(gym.id, "MEMBER", gym.trainer, displayName = "M$it")
            did(member, follow(member, mapOf(2 to 3)), 2, "2027-03-09", 2)
        }
        val withTwelve = statements()

        assertEquals(12, body(overview(gym.trainer, "?include=monthlyProgress"))["items"].size())
        assertTrue(withOne > 0, "the counter saw no statement")
        assertEquals(withOne, withTwelve)
    }

    @Test
    fun `a program that cannot be resolved any more is no program and has no id`() {
        val gym = gym()
        val plan = follow(gym.member, mapOf(1 to 2))
        at("2027-03-10T10:00:00Z")
        asSystem { jdbc.update("update program set archived_at = now() where id = ?", plan.programId) }

        val result = body(progress(gym.member, gym.member))

        assertEquals("NO_PROGRAM", result["state"].asString())
        assertTrue(result["programId"].isNull && result["percent"].isNull)
    }
}
