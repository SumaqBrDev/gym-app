package com.stratai.gym.saas.catalog.adapter.`in`.web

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
import kotlin.test.assertNotNull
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
import tools.jackson.databind.json.JsonMapper

/**
 * The exercise endpoints through the real security chain and database (exercise-catalog: Global catalog, Custom
 * exercises per gym, Search and filter; localization: Translated server content).
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class ExerciseEndpointsTest @Autowired constructor(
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

    private fun seedGym(language: String = "pt-BR"): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', ?, 'UTC', current_date + 30) returning id",
                UUID::class.java, unique("g"), language,
            )
        },
    )

    private fun seedUser(gymId: UUID?, role: String): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, 'ACTIVE') returning id",
                    UUID::class.java, gymId, clerkId, unique("u"), role,
                )
            },
        )
        return Account(id, clerkId, gymId)
    }

    private fun call(caller: Account, method: HttpMethod, path: String, body: String? = null): ResultActions = mvc.perform(
        request(method, path).header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = caller.clerkId)}").apply {
            if (body != null) contentType(MediaType.APPLICATION_JSON).content(body)
        },
    )

    private fun list(caller: Account, query: String = "") = json.readTree(call(caller, HttpMethod.GET, "/exercises$query").andExpect(status().isOk).andReturn().response.contentAsString)

    private fun names(caller: Account, query: String = ""): List<String> = list(caller, query)["items"].values().map { it["name"].asString() }

    private fun customBody(name: String, muscle: String = "chest", extra: String = "") =
        """{"name":"$name","description":"Push it","muscleGroup":"$muscle","equipment":"other"$extra}"""

    private fun createCustom(admin: Account, name: String, muscle: String = "chest"): String =
        json.readTree(call(admin, HttpMethod.POST, "/exercises", customBody(name, muscle)).andExpect(status().isCreated).andReturn().response.contentAsString)["id"].asString()

    private fun seedGlobal(vararg texts: Pair<String, String>, muscle: String = "calves"): UUID {
        val id = UUID.randomUUID()
        asSystem {
            jdbc.update("insert into exercise (id, muscle_group, equipment) values (?, ?, 'other')", id, muscle)
            texts.forEach { (locale, name) -> jdbc.update("insert into exercise_translation (exercise_id, locale, name, description) values (?, ?, ?, 'd')", id, locale, name) }
        }
        return id
    }

    private fun seedMedia(gym: UUID?, purpose: String = "EXERCISE_MEDIA", status: String = "READY"): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status) values (?, ?, ?, 'video/mp4', 1000, ?) returning id",
                UUID::class.java, gym, "gym/${UUID.randomUUID()}", purpose, status,
            )
        },
    )

    private fun globalBody(suffix: String, muscle: String = "back") =
        """{"muscleGroup":"$muscle","equipment":"cable","translations":{"es":{"name":"Es $suffix","description":"d"},"en":{"name":"En $suffix","description":"d"},"pt-BR":{"name":"Pt $suffix","description":"d"}}}"""

    @Test
    fun `members read global exercises in the gym language and their own gym's custom ones unchanged`() {
        val pt = seedGym("pt-BR")
        val en = seedGym("en")
        val admin = seedUser(pt, "GYM_ADMIN")
        createCustom(admin, "Sled push")

        val ptNames = names(seedUser(pt, "MEMBER"), "?limit=100")
        val enNames = names(seedUser(en, "TRAINER"), "?limit=100")

        assertTrue("Supino reto" in ptNames && "Bench press" !in ptNames, "pt-BR text for a pt-BR gym")
        assertTrue("Bench press" in enNames && "Supino reto" !in enNames, "en text for an en gym")
        assertTrue("Sled push" in ptNames && "Sled push" !in enNames, "the custom exercise is only its gym's")
    }

    @Test
    fun `a missing translation falls back to en, then to any language, and a custom exercise keeps its own language`() {
        val gym = seedGym("pt-BR")
        val member = seedUser(gym, "MEMBER")
        seedGlobal("es" to "Solo es", "en" to "Only en fallback", muscle = "forearms")
        seedGlobal("es" to "Solo espanol", muscle = "forearms")
        createCustom(seedUser(gym, "GYM_ADMIN"), "Custom in whatever", "forearms")

        assertEquals(listOf("Custom in whatever", "Only en fallback", "Solo espanol"), names(member, "?muscleGroup=forearms&limit=100"))
    }

    @Test
    fun `it filters by muscle group, equipment and text in the user's language, with pagination`() {
        val gym = seedGym("pt-BR")
        val member = seedUser(gym, "MEMBER")

        val chest = list(member, "?muscleGroup=chest&limit=100")
        assertTrue(chest["items"].all { it["muscleGroup"].asString() == "chest" } && chest["items"].size() >= 3)
        assertEquals(chest["items"].size().toLong(), chest["total"].asLong())
        assertEquals(listOf("Supino reto"), names(member, "?q=SUPINO"))
        assertEquals(emptyList(), names(member, "?q=bench"), "the english name does not match in a pt-BR gym")
        assertEquals(emptyList(), names(member, "?q=zzzzzz"))
        assertTrue(names(member, "?equipment=kettlebell").single() == "Swing com kettlebell")

        val page = list(member, "?limit=2&offset=1")
        assertEquals(2, page["items"].size())
        assertEquals(2, page["limit"].asInt())
        assertEquals(1, page["offset"].asInt())
        assertTrue(page["total"].asLong() >= 20)
        assertEquals(names(member, "?limit=100").subList(1, 3), page["items"].values().map { it["name"].asString() })
        listOf("?muscleGroup=wings", "?equipment=jetpack", "?limit=0", "?limit=101", "?offset=-1").forEach {
            call(member, HttpMethod.GET, "/exercises$it").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
    }

    @Test
    fun `another gym's custom exercises and retired ones are neither listed nor fetched`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val adminA = seedUser(gymA, "GYM_ADMIN")
        val memberB = seedUser(gymB, "MEMBER")
        val own = createCustom(adminA, "Zzz own")
        val retired = createCustom(adminA, "Zzz retired")
        asSystem { jdbc.update("update exercise set archived_at = now() where id = ?::uuid", retired) }

        assertEquals(listOf("Zzz own"), names(adminA, "?q=zzz"))
        assertEquals(emptyList(), names(memberB, "?q=zzz"))
        call(seedUser(gymA, "MEMBER"), HttpMethod.GET, "/exercises/$own").andExpect(status().isOk).andExpect(jsonPath("$.name").value("Zzz own")).andExpect(jsonPath("$.scope").value("GYM"))
        call(memberB, HttpMethod.GET, "/exercises/$own").andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        call(adminA, HttpMethod.GET, "/exercises/$retired").andExpect(status().isNotFound)
        call(adminA, HttpMethod.GET, "/exercises/${UUID.randomUUID()}").andExpect(status().isNotFound)
        call(adminA, HttpMethod.GET, "/exercises/not-a-uuid").andExpect(status().isBadRequest)
    }

    @Test
    fun `an exercise with media carries its type and a signed URL, one without carries neither`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val withVideo = json.readTree(call(admin, HttpMethod.POST, "/exercises", customBody("Zzz video", extra = ""","mediaId":"${seedMedia(gym)}"""")).andExpect(status().isCreated).andReturn().response.contentAsString)
        createCustom(admin, "Zzz plain")

        assertEquals("VIDEO", withVideo["mediaType"].asString())
        assertTrue(withVideo["mediaUrl"].asString().startsWith("http"), "signed GET URL")
        val items = list(admin, "?q=zzz")["items"].associateBy { it["name"].asString() }
        assertNotNull(items["Zzz video"]!!["mediaUrl"].asString())
        assertNull(items["Zzz plain"]!!["mediaUrl"].takeUnless { it.isNull })
    }

    @Test
    fun `clearMedia removes the media of a custom exercise, while an absent or null mediaId keeps it`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val media = seedMedia(gym)
        val id = json.readTree(call(admin, HttpMethod.POST, "/exercises", customBody("Zzz clear", extra = ""","mediaId":"$media"""")).andExpect(status().isCreated).andReturn().response.contentAsString)["id"].asString()

        call(admin, HttpMethod.PATCH, "/exercises/$id", """{"name":"Zzz clear 2","mediaId":null}""").andExpect(status().isOk).andExpect(jsonPath("$.mediaType").value("VIDEO"))
        call(admin, HttpMethod.PATCH, "/exercises/$id", """{"clearMedia":false}""").andExpect(status().isOk).andExpect(jsonPath("$.mediaType").value("VIDEO"))
        call(admin, HttpMethod.PATCH, "/exercises/$id", """{"clearMedia":true,"mediaId":"$media"}""").andExpect(status().isBadRequest)
        call(admin, HttpMethod.PATCH, "/exercises/$id", """{"clearMedia":true}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.mediaType").doesNotExist()).andExpect(jsonPath("$.mediaUrl").doesNotExist())
        assertNull(asSystem { jdbc.queryForObject("select media_id from exercise where id = ?::uuid", UUID::class.java, id) })
        call(admin, HttpMethod.PATCH, "/exercises/$id", """{"clearMedia":true}""").andExpect(status().isOk)
        call(admin, HttpMethod.POST, "/exercises", customBody("Zzz create", extra = ""","clearMedia":true""")).andExpect(status().isBadRequest)
    }

    @Test
    fun `a gym admin creates, edits and deletes custom exercises of their own gym`() {
        val gym = seedGym("es")
        val admin = seedUser(gym, "GYM_ADMIN")
        val id = createCustom(admin, "Zzz sled")

        call(admin, HttpMethod.PATCH, "/exercises/$id", """{"name":"Zzz sled push","muscleGroup":"quadriceps"}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.name").value("Zzz sled push")).andExpect(jsonPath("$.muscleGroup").value("quadriceps")).andExpect(jsonPath("$.description").value("Push it"))
        assertEquals(listOf("Zzz sled push"), names(seedUser(gym, "MEMBER"), "?q=zzz&muscleGroup=quadriceps"))
        assertEquals("es", asSystem { jdbc.queryForObject("select locale from exercise_translation where exercise_id = ?::uuid", String::class.java, id) }, "one row, in the gym language")
        assertEquals(1L, asSystem { jdbc.queryForObject("select version from exercise where id = ?::uuid", Long::class.java, id) })

        call(admin, HttpMethod.DELETE, "/exercises/$id").andExpect(status().isNoContent)
        assertEquals(emptyList(), names(admin, "?q=zzz"))
        call(admin, HttpMethod.DELETE, "/exercises/$id").andExpect(status().isNotFound)
    }

    @Test
    fun `only a gym admin writes custom exercises, never a global one or another gym's`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val own = createCustom(admin, "Zzz mine")
        val global = seedGlobal("es" to "g", "en" to "g", "pt-BR" to "g").toString()
        val foreign = createCustom(seedUser(seedGym(), "GYM_ADMIN"), "Zzz foreign")

        listOf(seedUser(gym, "TRAINER"), seedUser(gym, "MEMBER"), seedUser(null, "SUPERADMIN")).forEach { caller ->
            call(caller, HttpMethod.POST, "/exercises", customBody("Zzz denied")).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
            call(caller, HttpMethod.PATCH, "/exercises/$own", """{"name":"Hacked"}""").andExpect(status().isForbidden)
            call(caller, HttpMethod.DELETE, "/exercises/$own").andExpect(status().isForbidden)
        }
        call(admin, HttpMethod.PATCH, "/exercises/$global", """{"name":"Hacked"}""").andExpect(status().isForbidden)
        call(admin, HttpMethod.DELETE, "/exercises/$global").andExpect(status().isForbidden)
        call(admin, HttpMethod.PATCH, "/exercises/$foreign", """{"name":"Hacked"}""").andExpect(status().isNotFound)
        call(admin, HttpMethod.DELETE, "/exercises/$foreign").andExpect(status().isNotFound)
        assertEquals(listOf("Zzz mine"), names(admin, "?q=zzz"))
    }

    @Test
    fun `invalid custom exercise bodies are refused with 400 and nothing is stored`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val own = createCustom(admin, "Zzz valid")
        listOf(
            customBody(""), customBody("   "), customBody("x".repeat(101)), customBody("Zzz bad", "wings"),
            """{"name":"Zzz bad","muscleGroup":"chest"}""", """{"name":"Zzz bad","muscleGroup":"chest","equipment":"other","gymId":"${UUID.randomUUID()}"}""", "not json",
            customBody("Zzz bad", extra = ""","description":"${"d".repeat(1001)}""""),
            customBody("Zzz bad", extra = ""","mediaId":"${seedMedia(null)}""""), // global media
            customBody("Zzz bad", extra = ""","mediaId":"${seedMedia(seedGym())}""""), // another gym's media
            customBody("Zzz bad", extra = ""","mediaId":"${seedMedia(gym, status = "PENDING")}""""),
            customBody("Zzz bad", extra = ""","mediaId":"${seedMedia(gym, purpose = "GYM_LOGO")}""""),
            customBody("Zzz bad", extra = ""","mediaId":"${UUID.randomUUID()}""""),
        ).forEach { body ->
            call(admin, HttpMethod.POST, "/exercises", body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
        call(admin, HttpMethod.PATCH, "/exercises/$own", """{"name":""}""").andExpect(status().isBadRequest)
        call(admin, HttpMethod.PATCH, "/exercises/$own", """{"name":"ok","other":1}""").andExpect(status().isBadRequest)
        assertEquals(listOf("Zzz valid"), names(admin, "?q=zzz"))
    }

    @Test
    fun `the superadmin creates, edits and retires global exercises with all three languages`() {
        val superadmin = seedUser(null, "SUPERADMIN")
        val suffix = unique("zq")
        val created = json.readTree(call(superadmin, HttpMethod.POST, "/platform/exercises", globalBody(suffix)).andExpect(status().isCreated).andReturn().response.contentAsString)
        val id = created["id"].asString()
        assertEquals("Pt $suffix", created["translations"]["pt-BR"]["name"].asString())

        assertEquals(listOf("Pt $suffix"), names(seedUser(seedGym("pt-BR"), "MEMBER"), "?q=$suffix"))
        assertEquals(listOf("En $suffix"), names(seedUser(seedGym("en"), "MEMBER"), "?q=$suffix"))
        call(superadmin, HttpMethod.PATCH, "/platform/exercises/$id", """{"muscleGroup":"chest","translations":{"es":{"name":"Es b $suffix","description":"d"},"en":{"name":"En b $suffix","description":"d"},"pt-BR":{"name":"Pt b $suffix","description":"d"}}}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.muscleGroup").value("chest")).andExpect(jsonPath("$.translations.en.name").value("En b $suffix"))
        assertEquals(1, json.readTree(call(superadmin, HttpMethod.GET, "/platform/exercises?limit=100").andReturn().response.contentAsString)["items"].count { it["id"].asString() == id })

        call(superadmin, HttpMethod.DELETE, "/platform/exercises/$id").andExpect(status().isNoContent)
        assertEquals(emptyList(), names(seedUser(seedGym("en"), "MEMBER"), "?q=$suffix"), "retired exercises leave the picker")
        val retired = json.readTree(call(superadmin, HttpMethod.GET, "/platform/exercises?limit=100").andReturn().response.contentAsString)["items"].single { it["id"].asString() == id }
        assertTrue(retired["archived"].asBoolean())
    }

    @Test
    fun `a global exercise needs es, en and pt-BR with a description, valid enums and global media only`() {
        val superadmin = seedUser(null, "SUPERADMIN")
        val gym = seedGym()
        val full = globalBody("x")
        listOf(
            full.replace(""","pt-BR":{"name":"Pt x","description":"d"}""", ""), // missing language
            full.replace(""""es":{"name":"Es x","description":"d"}""", """"es":{"name":"Es x"}"""), // missing description
            full.replace(""""es":{"name":"Es x"""", """"fr":{"name":"Es x""""), // unsupported language
            full.replace("\"description\":\"d\"},\"en\"", "\"description\":\"d\",\"extra\":1},\"en\""), // unknown property in a translation
            full.replace("\"back\"", "\"wings\""), full.dropLast(1) + ""","mediaId":"${seedMedia(gym)}"}""", full.dropLast(1) + ""","unknown":true}""",
        ).forEach { call(superadmin, HttpMethod.POST, "/platform/exercises", it).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED")) }
        call(superadmin, HttpMethod.POST, "/platform/exercises", full.dropLast(1) + ""","mediaId":"${seedMedia(null)}"}""").andExpect(status().isCreated).andExpect(jsonPath("$.mediaType").value("VIDEO"))
        call(superadmin, HttpMethod.PATCH, "/platform/exercises/${UUID.randomUUID()}", """{"muscleGroup":"chest"}""").andExpect(status().isNotFound)
        call(superadmin, HttpMethod.DELETE, "/platform/exercises/${UUID.randomUUID()}").andExpect(status().isNotFound)
    }

    @Test
    fun `gym users cannot use the platform endpoints and requests without a token are refused`() {
        val gym = seedGym()
        val global = seedGlobal("es" to "g", "en" to "g", "pt-BR" to "g").toString()
        listOf(seedUser(gym, "GYM_ADMIN"), seedUser(gym, "TRAINER"), seedUser(gym, "MEMBER")).forEach { caller ->
            call(caller, HttpMethod.GET, "/platform/exercises").andExpect(status().isForbidden)
            call(caller, HttpMethod.POST, "/platform/exercises", globalBody("y")).andExpect(status().isForbidden)
            call(caller, HttpMethod.PATCH, "/platform/exercises/$global", """{"muscleGroup":"chest"}""").andExpect(status().isForbidden)
            call(caller, HttpMethod.DELETE, "/platform/exercises/$global").andExpect(status().isForbidden)
        }
        mvc.perform(request(HttpMethod.GET, "/exercises")).andExpect(status().isUnauthorized)
        mvc.perform(request(HttpMethod.POST, "/exercises").contentType(MediaType.APPLICATION_JSON).content(customBody("x"))).andExpect(status().isUnauthorized)
    }
}
