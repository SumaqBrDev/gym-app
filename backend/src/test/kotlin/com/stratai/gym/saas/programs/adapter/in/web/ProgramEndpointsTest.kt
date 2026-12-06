package com.stratai.gym.saas.programs.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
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

/**
 * `/members/{id}/programs` through the real security chain and database (training-programs: Program structure, Weekly
 * schedule mapping, Assigning programs, Editing and deleting programs, Visibility; exercise-catalog: Deletion and usage).
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class ProgramEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    private val json = JsonMapper()

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private class Account(val id: UUID, val clerkId: String, val gymId: UUID?)

    private fun seedGym(language: String = "en"): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject("insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', ?, 'UTC', current_date + 30) returning id", UUID::class.java, unique("g"), language)
        },
    )

    private fun seedUser(gymId: UUID?, role: String, trainer: Account? = null): Account {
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
            asSystem { jdbc.update("insert into member_profile (user_id, gym_id, trainer_id, membership_valid_until) values (?, ?, ?, current_date + 30)", id, gymId, trainer?.id) }
        }
        return Account(id, clerkId, gymId)
    }

    private fun call(caller: Account, method: HttpMethod, path: String, body: String? = null): ResultActions = mvc.perform(
        request(method, path).header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = caller.clerkId)}").apply {
            if (body != null) contentType(MediaType.APPLICATION_JSON).content(body)
        },
    )

    private fun body(call: ResultActions): JsonNode = json.readTree(call.andReturn().response.contentAsString)

    private val globals: List<UUID> by lazy {
        checkNotNull(asSystem { jdbc.queryForList("select id from exercise where gym_id is null order by id limit 4", UUID::class.java) }).filterNotNull()
    }

    private fun exercise(exerciseId: UUID, sets: Int = 3, reps: Int = 10, id: UUID? = null) =
        """{${id?.let { """"id":"$it",""" }.orEmpty()}"exerciseId":"$exerciseId","sets":$sets,"reps":$reps}"""

    private fun day(weekday: Int, vararg exercises: String, label: String = "Day $weekday") = """{"weekday":$weekday,"label":"$label","exercises":[${exercises.joinToString(",")}]}"""

    private fun program(vararg days: String, name: String = "Hypertrophy", daysPerWeek: Int = days.size) = """{"name":"$name","daysPerWeek":$daysPerWeek,"days":[${days.joinToString(",")}]}"""

    private fun createProgram(caller: Account, member: Account, content: String = program(day(1, exercise(globals[0])), day(3, exercise(globals[1])))): JsonNode =
        body(call(caller, HttpMethod.POST, "/members/${member.id}/programs", content).andExpect(status().isCreated))

    private fun count(sql: String, vararg args: Any): Long = checkNotNull(asSystem { jdbc.queryForObject(sql, Long::class.java, *args) })

    private class Gym(val id: UUID, val admin: Account, val trainer: Account, val member: Account)

    private fun gym(language: String = "en"): Gym {
        val id = seedGym(language)
        val trainer = seedUser(id, "TRAINER")
        return Gym(id, seedUser(id, "GYM_ADMIN"), trainer, seedUser(id, "MEMBER", trainer))
    }

    @Test
    fun `the admin and the assigned trainer create a program that the member, the trainer and the admin read`() {
        val gym = gym()
        val created = createProgram(gym.admin, gym.member)

        assertEquals("TRAINER", created["source"].asString())
        assertEquals(gym.member.id.toString(), created["memberId"].asString())
        assertEquals(false, created["active"].asBoolean())
        assertEquals(listOf(1, 3), created["days"].values().map { it["weekday"].asInt() })
        assertEquals("Day 1", created["days"][0]["label"].asString())
        val first = created["days"][0]["exercises"][0]
        assertEquals(listOf(3, 10, false), listOf(first["sets"].asInt(), first["reps"].asInt(), first["removed"].asBoolean()))
        assertTrue(first["name"].asString().isNotBlank(), "the exercise comes with its name")
        val byTrainer = createProgram(gym.trainer, gym.member, program(day(2, exercise(globals[0])), name = "From trainer"))
        assertEquals(gym.trainer.id.toString(), byTrainer["createdBy"].asString())

        listOf(gym.member, gym.trainer, gym.admin).forEach { reader ->
            val listed = body(call(reader, HttpMethod.GET, "/members/${gym.member.id}/programs").andExpect(status().isOk))["items"]
            assertEquals(setOf("Hypertrophy", "From trainer"), listed.values().map { it["name"].asString() }.toSet())
            call(reader, HttpMethod.GET, "/members/${gym.member.id}/programs/${created["id"].asString()}").andExpect(status().isOk).andExpect(jsonPath("$.name").value("Hypertrophy"))
        }
    }

    @Test
    fun `a program that breaks a rule is refused with a validation problem`() {
        val gym = gym()
        val ex = exercise(globals[0])
        listOf(
            program(day(1, exercise(globals[0], sets = 0))),
            program(day(1, exercise(globals[0], reps = 0))),
            program(day(1, ex), daysPerWeek = 8),
            program(day(1, ex), day(1, ex)),
            program(day(1, ex), day(2, ex), daysPerWeek = 3),
            program(day(1, ex), day(2, ex), day(3, ex), daysPerWeek = 2),
            program(day(1)),
            program(day(9, ex)),
            """{"name":"x","daysPerWeek":1,"days":[{"label":"No weekday","exercises":[$ex]}]}""",
            """{"name":"x","daysPerWeek":1,"extra":true,"days":[{"weekday":1,"label":"d","exercises":[$ex]}]}""",
            program(day(1, """{"exerciseId":null,"sets":3,"reps":10}""")),
            program(day(1, ex), name = " "),
            "not json",
        ).forEach { content -> call(gym.admin, HttpMethod.POST, "/members/${gym.member.id}/programs", content).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED")) }
        assertEquals(0, count("select count(*) from program where member_id = ?", gym.member.id))
    }

    @Test
    fun `a program may only use the global exercises and the exercises of its own gym that are not retired`() {
        val gym = gym()
        val other = gym()
        val foreign = UUID.randomUUID().also { id ->
            asSystem {
                jdbc.update("insert into exercise (id, gym_id, muscle_group, equipment) values (?, ?, 'chest', 'other')", id, other.id)
                jdbc.update("insert into exercise_translation (exercise_id, locale, name) values (?, 'en', 'Foreign')", id)
            }
        }
        val retired = UUID.randomUUID().also { id ->
            asSystem {
                jdbc.update("insert into exercise (id, gym_id, muscle_group, equipment, archived_at) values (?, ?, 'chest', 'other', now())", id, gym.id)
                jdbc.update("insert into exercise_translation (exercise_id, locale, name) values (?, 'en', 'Retired')", id)
            }
        }
        listOf(foreign, retired, UUID.randomUUID()).forEach {
            call(gym.admin, HttpMethod.POST, "/members/${gym.member.id}/programs", program(day(1, exercise(it)))).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
    }

    @Test
    fun `nobody else reads or writes a member's programs`() {
        val gym = gym()
        val program = createProgram(gym.admin, gym.member)["id"].asString()
        val otherMember = seedUser(gym.id, "MEMBER", gym.trainer)
        val otherTrainer = seedUser(gym.id, "TRAINER")
        val foreignAdmin = gym().admin
        val path = "/members/${gym.member.id}/programs"

        listOf(otherMember, otherTrainer, foreignAdmin).forEach { stranger ->
            call(stranger, HttpMethod.GET, path).andExpect(status().isNotFound)
            call(stranger, HttpMethod.GET, "$path/$program").andExpect(status().isNotFound)
        }
        listOf(otherTrainer, foreignAdmin).forEach { stranger ->
            call(stranger, HttpMethod.POST, path, program(day(1, exercise(globals[0])))).andExpect(status().isNotFound)
            call(stranger, HttpMethod.PUT, "$path/$program", program(day(1, exercise(globals[0])))).andExpect(status().isNotFound)
            call(stranger, HttpMethod.DELETE, "$path/$program").andExpect(status().isNotFound)
        }
        // Members read programs, and until members build their own the staff alone writes them.
        call(otherMember, HttpMethod.POST, path, program(day(1, exercise(globals[0])))).andExpect(status().isForbidden)
        call(gym.member, HttpMethod.POST, path, program(day(1, exercise(globals[0])))).andExpect(status().isForbidden)
        call(gym.member, HttpMethod.PUT, "$path/$program", program(day(1, exercise(globals[0])))).andExpect(status().isForbidden)
        call(gym.member, HttpMethod.DELETE, "$path/$program").andExpect(status().isForbidden)
        val superadmin = seedUser(null, "SUPERADMIN")
        call(superadmin, HttpMethod.GET, path).andExpect(status().isForbidden)
        call(superadmin, HttpMethod.POST, path, program(day(1, exercise(globals[0])))).andExpect(status().isForbidden)
        assertEquals(1, count("select count(*) from program where member_id = ?", gym.member.id))
    }

    @Test
    fun `a program is found only under the member that owns it`() {
        val gym = gym()
        val other = seedUser(gym.id, "MEMBER", gym.trainer)
        val program = createProgram(gym.admin, other)["id"].asString()

        call(gym.admin, HttpMethod.GET, "/members/${gym.member.id}/programs/$program").andExpect(status().isNotFound)
        call(gym.admin, HttpMethod.PUT, "/members/${gym.member.id}/programs/$program", program(day(1, exercise(globals[0])))).andExpect(status().isNotFound)
        call(gym.admin, HttpMethod.DELETE, "/members/${gym.member.id}/programs/$program").andExpect(status().isNotFound)
        call(gym.admin, HttpMethod.GET, "/members/${UUID.randomUUID()}/programs").andExpect(status().isNotFound)
        call(gym.admin, HttpMethod.GET, "/members/${gym.trainer.id}/programs").andExpect(status().isNotFound)
    }

    @Test
    fun `editing keeps the ids of what stays and retires what is left out, so history stays valid`() {
        val gym = gym()
        val created = createProgram(gym.admin, gym.member, program(day(1, exercise(globals[0]), exercise(globals[1])), day(3, exercise(globals[2]))))
        val monday = created["days"][0]
        val kept = monday["exercises"][0]["id"].asString()
        val dropped = monday["exercises"][1]["id"].asString()
        val wednesday = created["days"][1]["id"].asString()

        val edited = body(
            call(
                gym.trainer, HttpMethod.PUT, "/members/${gym.member.id}/programs/${created["id"].asString()}",
                program(day(1, exercise(globals[3]), exercise(globals[0], sets = 5, reps = 5, id = UUID.fromString(kept)), label = "Push"), day(5, exercise(globals[2])), name = "Renamed"),
            ).andExpect(status().isOk),
        )

        assertEquals("Renamed", edited["name"].asString())
        assertEquals(monday["id"].asString(), edited["days"][0]["id"].asString(), "same weekday, same day")
        val mondayExercises = edited["days"][0]["exercises"]
        assertEquals("Push", edited["days"][0]["label"].asString())
        assertEquals(listOf(globals[3].toString(), globals[0].toString()), mondayExercises.values().map { it["exerciseId"].asString() }, "the order of the request")
        assertEquals(kept, mondayExercises[1]["id"].asString(), "an exercise the request names keeps its id")
        assertEquals(listOf(5, 5), listOf(mondayExercises[1]["sets"].asInt(), mondayExercises[1]["reps"].asInt()))
        assertTrue(mondayExercises[0]["id"].asString() != kept && mondayExercises[0]["id"].asString() != dropped, "a new exercise gets a new id")
        assertEquals(listOf(1, 5), edited["days"].values().map { it["weekday"].asInt() })
        // Nothing a log could point at is gone: the left-out exercise and the left-out day are retired.
        assertEquals(1, count("select count(*) from program_exercise where id = ?::uuid and removed_at is not null", dropped))
        assertEquals(1, count("select count(*) from program_day where id = ?::uuid and removed_at is not null", wednesday))
        assertEquals(1, count("select count(*) from program_exercise where program_day_id = ?::uuid and removed_at is not null", wednesday))
        assertEquals(1L, count("select version from program where id = ?::uuid", created["id"].asString()))
    }

    @Test
    fun `an edit that claims an exercise of another day or of another program is refused and changes nothing`() {
        val gym = gym()
        val created = createProgram(gym.admin, gym.member, program(day(1, exercise(globals[0])), day(3, exercise(globals[1]))))
        val wednesdayExercise = UUID.fromString(created["days"][1]["exercises"][0]["id"].asString())
        val foreignExercise = UUID.fromString(createProgram(gym.admin, seedUser(gym.id, "MEMBER", gym.trainer))["days"][0]["exercises"][0]["id"].asString())

        listOf(wednesdayExercise, foreignExercise, UUID.randomUUID()).forEach {
            call(gym.admin, HttpMethod.PUT, "/members/${gym.member.id}/programs/${created["id"].asString()}", program(day(1, exercise(globals[0], id = it)), day(3, exercise(globals[1]))))
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
        assertEquals(0, count("select count(*) from program_exercise where removed_at is not null and program_day_id in (select id from program_day where program_id = ?::uuid)", created["id"].asString()))
    }

    @Test
    fun `deleting a program archives it, leaves the member without an active program and keeps what logs refer to`() {
        val gym = gym()
        val created = createProgram(gym.admin, gym.member)
        val id = created["id"].asString()
        val spare = createProgram(gym.admin, gym.member, program(day(2, exercise(globals[0])), name = "Spare"))["id"].asString()
        asSystem { jdbc.update("update member_profile set active_program_id = ?::uuid, active_program_since = current_date where user_id = ?", id, gym.member.id) }
        assertEquals(true, body(call(gym.member, HttpMethod.GET, "/members/${gym.member.id}/programs/$id"))["active"].asBoolean())

        call(gym.admin, HttpMethod.DELETE, "/members/${gym.member.id}/programs/$id").andExpect(status().isNoContent)

        call(gym.member, HttpMethod.GET, "/members/${gym.member.id}/programs/$id").andExpect(status().isNotFound)
        call(gym.admin, HttpMethod.PUT, "/members/${gym.member.id}/programs/$id", program(day(1, exercise(globals[0])))).andExpect(status().isNotFound)
        call(gym.admin, HttpMethod.DELETE, "/members/${gym.member.id}/programs/$id").andExpect(status().isNotFound)
        assertEquals(listOf(spare), body(call(gym.member, HttpMethod.GET, "/members/${gym.member.id}/programs"))["items"].values().map { it["id"].asString() })
        assertNull(asSystem { jdbc.queryForObject("select active_program_id from member_profile where user_id = ?", UUID::class.java, gym.member.id) })
        assertNull(asSystem { jdbc.queryForObject("select active_program_since from member_profile where user_id = ?", java.sql.Date::class.java, gym.member.id) })
        assertEquals(1, count("select count(*) from program where id = ?::uuid and archived_at is not null", id))
        assertEquals(2, count("select count(*) from program_exercise where program_day_id in (select id from program_day where program_id = ?::uuid) and removed_at is null", id))
    }

    @Test
    fun `deleting a program that is not the active one leaves the active program alone`() {
        val gym = gym()
        val active = createProgram(gym.admin, gym.member)["id"].asString()
        val other = createProgram(gym.admin, gym.member, program(day(2, exercise(globals[0])), name = "Other"))["id"].asString()
        asSystem { jdbc.update("update member_profile set active_program_id = ?::uuid, active_program_since = current_date where user_id = ?", active, gym.member.id) }

        call(gym.admin, HttpMethod.DELETE, "/members/${gym.member.id}/programs/$other").andExpect(status().isNoContent)

        assertEquals(active, asSystem { jdbc.queryForObject("select active_program_id from member_profile where user_id = ?", UUID::class.java, gym.member.id) }.toString())
    }

    @Test
    fun `a program of the member's own making cannot be edited or deleted by the staff`() {
        val gym = gym()
        val own = UUID.randomUUID()
        asSystem { jdbc.update("insert into program (id, gym_id, member_id, source, name, days_per_week) values (?, ?, ?, 'SELF', 'Mine', 1)", own, gym.id, gym.member.id) }

        call(gym.admin, HttpMethod.PUT, "/members/${gym.member.id}/programs/$own", program(day(1, exercise(globals[0])))).andExpect(status().isForbidden)
        call(gym.trainer, HttpMethod.DELETE, "/members/${gym.member.id}/programs/$own").andExpect(status().isForbidden)
    }

    @Test
    fun `a retired exercise stays in the programs that have it, shown as removed, and cannot be added again`() {
        val gym = gym()
        val custom = UUID.randomUUID()
        asSystem {
            jdbc.update("insert into exercise (id, gym_id, muscle_group, equipment) values (?, ?, 'chest', 'other')", custom, gym.id)
            jdbc.update("insert into exercise_translation (exercise_id, locale, name) values (?, 'en', 'Sled push')", custom)
        }
        val created = createProgram(gym.admin, gym.member, program(day(1, exercise(custom), exercise(globals[0]))))
        val id = created["id"].asString()
        asSystem { jdbc.update("update exercise set archived_at = now() where id = ?", custom) }
        val shown = body(call(gym.member, HttpMethod.GET, "/members/${gym.member.id}/programs/$id").andExpect(status().isOk))["days"][0]["exercises"]
        assertEquals(listOf(true, false), shown.values().map { it["removed"].asBoolean() })
        assertEquals("Sled push", shown[0]["name"].asString())

        val kept = UUID.fromString(shown[0]["id"].asString())
        call(gym.admin, HttpMethod.PUT, "/members/${gym.member.id}/programs/$id", program(day(1, exercise(custom, sets = 4, id = kept), exercise(globals[0])))).andExpect(status().isOk)
        call(gym.admin, HttpMethod.PUT, "/members/${gym.member.id}/programs/$id", program(day(1, exercise(custom, id = kept), exercise(custom), exercise(globals[0])))).andExpect(status().isBadRequest)
    }

    @Test
    fun `deleting a custom exercise that a program uses retires it, and one that nobody uses is deleted`() {
        val gym = gym()
        fun custom(name: String) = UUID.fromString(
            body(call(gym.admin, HttpMethod.POST, "/exercises", """{"name":"$name","description":"d","muscleGroup":"chest","equipment":"band"}""").andExpect(status().isCreated))["id"].asString(),
        )
        val used = custom(unique("Used"))
        val unused = custom(unique("Unused"))
        val created = createProgram(gym.admin, gym.member, program(day(1, exercise(used), exercise(globals[0]))))

        call(gym.admin, HttpMethod.DELETE, "/exercises/$used").andExpect(status().isNoContent)
        call(gym.admin, HttpMethod.DELETE, "/exercises/$unused").andExpect(status().isNoContent)

        assertEquals(1, count("select count(*) from exercise where id = ? and archived_at is not null", used))
        assertEquals(0, count("select count(*) from exercise where id = ?", unused))
        call(gym.admin, HttpMethod.GET, "/exercises/$used").andExpect(status().isNotFound)
        val shown = body(call(gym.member, HttpMethod.GET, "/members/${gym.member.id}/programs/${created["id"].asString()}"))["days"][0]["exercises"]
        assertEquals(listOf(true, false), shown.values().map { it["removed"].asBoolean() })
        call(gym.admin, HttpMethod.DELETE, "/exercises/$used").andExpect(status().isNotFound)
    }
}
