package com.stratai.gym.saas.programs.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.LocalDate
import java.time.ZoneId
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

    private fun seedGym(language: String = "en", timezone: String = "UTC"): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject("insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', ?, ?, current_date + 30) returning id", UUID::class.java, unique("g"), language, timezone)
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

    /**
     * Four exercises of the seeded global catalog, picked by their English name. Global exercises are random UUIDs, and the
     * catalog tests share this database and add (and retire) their own globals, so "the first four by id" would sometimes
     * hand a retired exercise to a program, which the API rightly refuses.
     */
    private val globals: List<UUID> by lazy {
        listOf("Bench press", "Push-up", "Dumbbell fly", "Pull-up").map { name ->
            checkNotNull(
                asSystem {
                    jdbc.queryForObject(
                        "select e.id from exercise e join exercise_translation t on t.exercise_id = e.id and t.locale = 'en' where e.gym_id is null and e.archived_at is null and t.name = ?",
                        UUID::class.java, name,
                    )
                },
            )
        }
    }

    private fun exercise(exerciseId: UUID, sets: Int = 3, reps: Int = 10, id: UUID? = null) =
        """{${id?.let { """"id":"$it",""" }.orEmpty()}"exerciseId":"$exerciseId","sets":$sets,"reps":$reps}"""

    private fun day(weekday: Int, vararg exercises: String, label: String = "Day $weekday") = """{"weekday":$weekday,"label":"$label","exercises":[${exercises.joinToString(",")}]}"""

    private fun program(vararg days: String, name: String = "Hypertrophy", daysPerWeek: Int = days.size) = """{"name":"$name","daysPerWeek":$daysPerWeek,"days":[${days.joinToString(",")}]}"""

    private fun createProgram(caller: Account, member: Account, content: String = program(day(1, exercise(globals[0])), day(3, exercise(globals[1])))): JsonNode =
        body(call(caller, HttpMethod.POST, "/members/${member.id}/programs", content).andExpect(status().isCreated))

    private fun count(sql: String, vararg args: Any): Long = checkNotNull(asSystem { jdbc.queryForObject(sql, Long::class.java, *args) })

    private class Gym(val id: UUID, val admin: Account, val trainer: Account, val member: Account)

    private fun gym(language: String = "en", timezone: String = "UTC"): Gym {
        val id = seedGym(language, timezone)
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
        // A member writes only their own programs: another member's path does not exist for them.
        call(otherMember, HttpMethod.POST, path, program(day(1, exercise(globals[0])))).andExpect(status().isNotFound)
        call(otherMember, HttpMethod.PUT, "$path/$program", program(day(1, exercise(globals[0])))).andExpect(status().isNotFound)
        call(otherMember, HttpMethod.DELETE, "$path/$program").andExpect(status().isNotFound)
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

    @Test
    fun `a member builds, edits and deletes their own programs, which the trainer and the admin read but do not edit`() {
        val gym = gym()
        val path = "/members/${gym.member.id}/programs"
        val own = body(call(gym.member, HttpMethod.POST, path, program(day(2, exercise(globals[0])), day(4, exercise(globals[1])))).andExpect(status().isCreated))

        assertEquals("SELF", own["source"].asString())
        assertEquals(gym.member.id.toString(), own["createdBy"].asString())
        assertEquals(false, own["active"].asBoolean(), "building a program does not make it the active one")
        assertEquals(listOf(2, 4), own["days"].values().map { it["weekday"].asInt() })
        listOf(gym.trainer, gym.admin).forEach { call(it, HttpMethod.GET, "$path/${own["id"].asString()}").andExpect(status().isOk).andExpect(jsonPath("$.source").value("SELF")) }

        val edited = body(call(gym.member, HttpMethod.PUT, "$path/${own["id"].asString()}", program(day(2, exercise(globals[2])), name = "Mine v2")).andExpect(status().isOk))
        assertEquals("Mine v2", edited["name"].asString())
        assertEquals(own["days"][0]["id"].asString(), edited["days"][0]["id"].asString(), "same weekday, same day")
        call(gym.admin, HttpMethod.PUT, "$path/${own["id"].asString()}", program(day(1, exercise(globals[0])))).andExpect(status().isForbidden)
        call(gym.trainer, HttpMethod.DELETE, "$path/${own["id"].asString()}").andExpect(status().isForbidden)

        call(gym.member, HttpMethod.DELETE, "$path/${own["id"].asString()}").andExpect(status().isNoContent)
        call(gym.member, HttpMethod.GET, "$path/${own["id"].asString()}").andExpect(status().isNotFound)
        assertEquals(1, count("select count(*) from program where id = ?::uuid and archived_at is not null", own["id"].asString()))
    }

    @Test
    fun `a member does not edit or delete the programs assigned to them, and assigning one leaves the active program alone`() {
        val gym = gym()
        val path = "/members/${gym.member.id}/programs"
        val own = body(call(gym.member, HttpMethod.POST, path, program(day(1, exercise(globals[0])), name = "Mine")).andExpect(status().isCreated))["id"].asString()
        asSystem { jdbc.update("update member_profile set active_program_id = ?::uuid, active_program_since = current_date where user_id = ?", own, gym.member.id) }

        val assigned = createProgram(gym.trainer, gym.member)["id"].asString()

        assertEquals(false, body(call(gym.member, HttpMethod.GET, "$path/$assigned"))["active"].asBoolean())
        assertEquals(own, asSystem { jdbc.queryForObject("select active_program_id from member_profile where user_id = ?", UUID::class.java, gym.member.id) }.toString())
        call(gym.member, HttpMethod.PUT, "$path/$assigned", program(day(1, exercise(globals[0])))).andExpect(status().isForbidden)
        call(gym.member, HttpMethod.DELETE, "$path/$assigned").andExpect(status().isForbidden)
        assertEquals(0, count("select count(*) from program where id = ?::uuid and (archived_at is not null or name <> 'Hypertrophy')", assigned))
    }

    @Test
    fun `an expired member reads their programs but cannot create, edit or delete them`() {
        val gym = gym()
        val path = "/members/${gym.member.id}/programs"
        // Seeded and expired before the member's first call, so no cached principal still believes the membership is valid.
        val own = UUID.randomUUID().toString()
        asSystem {
            jdbc.update("insert into program (id, gym_id, member_id, source, name, days_per_week) values (?::uuid, ?, ?, 'SELF', 'Hypertrophy', 1)", own, gym.id, gym.member.id)
            jdbc.update("update member_profile set membership_valid_until = current_date - 1 where user_id = ?", gym.member.id)
        }

        call(gym.member, HttpMethod.GET, path).andExpect(status().isOk)
        call(gym.member, HttpMethod.GET, "$path/$own").andExpect(status().isOk)
        call(gym.member, HttpMethod.POST, path, program(day(1, exercise(globals[0])))).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXPIRED"))
        call(gym.member, HttpMethod.PUT, "$path/$own", program(day(1, exercise(globals[0])), name = "Late")).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXPIRED"))
        call(gym.member, HttpMethod.DELETE, "$path/$own").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXPIRED"))
        assertEquals(1, count("select count(*) from program where member_id = ? and name = 'Hypertrophy' and archived_at is null", gym.member.id))
        // The staff is not bound by the membership of the member.
        createProgram(gym.trainer, gym.member)
    }

    @Test
    fun `a member has at most 20 programs of their own and the staff can still assign programs`() {
        val gym = gym()
        val path = "/members/${gym.member.id}/programs"
        asSystem {
            repeat(19) { jdbc.update("insert into program (gym_id, member_id, source, name, days_per_week) values (?, ?, 'SELF', 'Filler', 1)", gym.id, gym.member.id) }
        }
        val last = body(call(gym.member, HttpMethod.POST, path, program(day(1, exercise(globals[0])))).andExpect(status().isCreated))["id"].asString()

        call(gym.member, HttpMethod.POST, path, program(day(1, exercise(globals[0]))))
            .andExpect(status().isConflict).andExpect(jsonPath("$.code").value("TOO_MANY_PROGRAMS"))
        assertEquals(20, count("select count(*) from program where member_id = ? and source = 'SELF'", gym.member.id))
        createProgram(gym.trainer, gym.member)

        call(gym.member, HttpMethod.DELETE, "$path/$last").andExpect(status().isNoContent)
        call(gym.member, HttpMethod.POST, path, program(day(1, exercise(globals[0])))).andExpect(status().isCreated)
    }

    @Test
    fun `a program body over 64 KB is refused as malformed without being read`() {
        val gym = gym()
        val huge = program(day(1, exercise(globals[0])), name = "x".repeat(70 * 1024))

        call(gym.admin, HttpMethod.POST, "/members/${gym.member.id}/programs", huge).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        assertEquals(0, count("select count(*) from program where member_id = ?", gym.member.id))
    }
    private fun choose(caller: Account, member: Account, programId: String?, extra: String = ""): ResultActions =
        call(caller, HttpMethod.PUT, "/members/${member.id}/active-program", """{"programId":${programId?.let { "\"$it\"" } ?: "null"}$extra}""")

    private fun activeOf(member: Account): Pair<String?, LocalDate?> = checkNotNull(
        asSystem {
            jdbc.queryForObject("select active_program_id, active_program_since from member_profile where user_id = ?", { rs, _ -> rs.getString(1) to rs.getObject(2, LocalDate::class.java) }, member.id)
        },
    )

    @Test
    fun `a member chooses the program they follow, from today on the calendar of their gym`() {
        val zone = "Pacific/Kiritimati"
        val gym = gym(timezone = zone)
        val own = body(call(gym.member, HttpMethod.POST, "/members/${gym.member.id}/programs", program(day(1, exercise(globals[0])))).andExpect(status().isCreated))["id"].asString()
        val before = LocalDate.now(ZoneId.of(zone))

        val chosen = body(choose(gym.member, gym.member, own).andExpect(status().isOk))

        assertEquals(own, chosen["programId"].asString())
        assertTrue(chosen["since"].asString() in setOf(before.toString(), LocalDate.now(ZoneId.of(zone)).toString()), "the date is the gym's today, not the server's")
        assertEquals(own to LocalDate.parse(chosen["since"].asString()), activeOf(gym.member))
        assertEquals(true, body(call(gym.trainer, HttpMethod.GET, "/members/${gym.member.id}/programs/$own"))["active"].asBoolean())
    }

    @Test
    fun `choosing another program replaces the active one, choosing the same one keeps its date and null clears it`() {
        val gym = gym()
        val assigned = createProgram(gym.trainer, gym.member)["id"].asString()
        val own = body(call(gym.member, HttpMethod.POST, "/members/${gym.member.id}/programs", program(day(2, exercise(globals[0])), name = "Mine")).andExpect(status().isCreated))["id"].asString()
        choose(gym.member, gym.member, own).andExpect(status().isOk)
        val past = LocalDate.now().minusDays(9)
        asSystem { jdbc.update("update member_profile set active_program_since = ? where user_id = ?", past, gym.member.id) }

        choose(gym.member, gym.member, own).andExpect(status().isOk).andExpect(jsonPath("$.since").value(past.toString()))
        assertEquals(own to past, activeOf(gym.member), "the same program again changes nothing")

        choose(gym.member, gym.member, assigned).andExpect(status().isOk).andExpect(jsonPath("$.programId").value(assigned))
        val (id, since) = activeOf(gym.member)
        assertEquals(assigned, id)
        assertTrue(since != past, "a new program starts counting from its own date")
        val flags = body(call(gym.member, HttpMethod.GET, "/members/${gym.member.id}/programs"))["items"].values().associate { it["id"].asString() to it["active"].asBoolean() }
        assertEquals(mapOf(assigned to true, own to false), flags, "exactly one program is active")

        choose(gym.member, gym.member, null).andExpect(status().isOk).andExpect(jsonPath("$.programId").value(null as String?)).andExpect(jsonPath("$.since").value(null as String?))
        assertEquals(null to null, activeOf(gym.member))
        choose(gym.member, gym.member, null).andExpect(status().isOk)
    }

    @Test
    fun `a program that is not the member's, was deleted or does not exist cannot be chosen and the active one stays`() {
        val gym = gym()
        val mine = createProgram(gym.admin, gym.member)["id"].asString()
        choose(gym.member, gym.member, mine).andExpect(status().isOk)
        val other = seedUser(gym.id, "MEMBER", gym.trainer)
        val ofOther = createProgram(gym.admin, other)["id"].asString()
        val deleted = createProgram(gym.admin, gym.member, program(day(2, exercise(globals[0])), name = "Gone"))["id"].asString()
        call(gym.admin, HttpMethod.DELETE, "/members/${gym.member.id}/programs/$deleted").andExpect(status().isNoContent)
        val foreign = gym()
        val ofForeign = createProgram(foreign.admin, foreign.member)["id"].asString()

        listOf(ofOther, ofForeign, deleted, UUID.randomUUID().toString()).forEach { choose(gym.member, gym.member, it).andExpect(status().isNotFound) }
        assertEquals(mine, activeOf(gym.member).first)
        assertEquals(null, activeOf(other).first)
    }

    @Test
    fun `only the member chooses, for themselves, while the membership is valid`() {
        val gym = gym()
        val program = createProgram(gym.admin, gym.member)["id"].asString()
        val otherMember = seedUser(gym.id, "MEMBER", gym.trainer)
        val foreign = gym()

        listOf(gym.trainer, gym.admin).forEach { choose(it, gym.member, program).andExpect(status().isForbidden) }
        choose(seedUser(null, "SUPERADMIN"), gym.member, program).andExpect(status().isForbidden)
        listOf(otherMember, foreign.member, foreign.admin).forEach { stranger ->
            val expected = if (stranger.id == foreign.admin.id) status().isForbidden else status().isNotFound
            choose(stranger, gym.member, program).andExpect(expected)
        }
        choose(gym.member, gym.trainer, program).andExpect(status().isNotFound)
        assertEquals(null to null, activeOf(gym.member))

        // A member that never called yet, so no cached principal still believes the membership is valid.
        val expired = seedUser(gym.id, "MEMBER", gym.trainer)
        val own = UUID.randomUUID().toString()
        asSystem {
            jdbc.update("insert into program (id, gym_id, member_id, source, name, days_per_week) values (?::uuid, ?, ?, 'SELF', 'Late', 1)", own, gym.id, expired.id)
            jdbc.update("update member_profile set membership_valid_until = current_date - 1 where user_id = ?", expired.id)
        }
        choose(expired, expired, own).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXPIRED"))
        assertEquals(null to null, activeOf(expired))
    }

    @Test
    fun `a malformed choice is a validation problem and changes nothing`() {
        val gym = gym()
        val program = createProgram(gym.admin, gym.member)["id"].asString()
        val path = "/members/${gym.member.id}/active-program"

        listOf("""{"programId":"not-a-uuid"}""", """{"programId":"$program","extra":true}""", "not json").forEach { content ->
            call(gym.member, HttpMethod.PUT, path, content).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
        assertEquals(null to null, activeOf(gym.member))
    }
}
