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

/** The gallery endpoints through the real security chain and database (exercise-image-gallery: write, validation, read model, authorization). */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class ExerciseGalleryEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    private val json = JsonMapper()

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private class Account(val clerkId: String, val gymId: UUID?)

    private fun seedGym(): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', current_date + 30) returning id",
                UUID::class.java, unique("g"),
            )
        },
    )

    private fun seedUser(gymId: UUID?, role: String): Account {
        val clerkId = unique("user_")
        asSystem {
            jdbc.update(
                "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, 'ACTIVE')",
                gymId, clerkId, unique("u"), role,
            )
        }
        return Account(clerkId, gymId)
    }

    private fun seedMedia(gym: UUID?, contentType: String = "image/png", purpose: String = "EXERCISE_MEDIA", status: String = "READY"): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status) values (?, ?, ?, ?, 1000, ?) returning id",
                UUID::class.java, gym, "gym/${UUID.randomUUID()}", purpose, contentType, status,
            )
        },
    )

    private fun seedGlobal(): UUID {
        val id = UUID.randomUUID()
        asSystem {
            jdbc.update("insert into exercise (id, muscle_group, equipment) values (?, 'calves', 'other')", id)
            listOf("es", "en", "pt-BR").forEach { jdbc.update("insert into exercise_translation (exercise_id, locale, name, description) values (?, ?, ?, 'd')", id, it, "Zg $id") }
        }
        return id
    }

    private fun call(caller: Account, method: HttpMethod, path: String, body: String? = null): ResultActions = mvc.perform(
        request(method, path).header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = caller.clerkId)}").apply {
            if (body != null) contentType(MediaType.APPLICATION_JSON).content(body)
        },
    )

    private fun createCustom(admin: Account, name: String): String = json.readTree(
        call(admin, HttpMethod.POST, "/exercises", """{"name":"$name","muscleGroup":"chest","equipment":"other"}""").andExpect(status().isCreated).andReturn().response.contentAsString,
    )["id"].asString()

    private fun ids(vararg media: UUID) = """{"mediaIds":[${media.joinToString(",") { "\"$it\"" }}]}"""

    private fun read(caller: Account, path: String) = json.readTree(call(caller, HttpMethod.GET, path).andExpect(status().isOk).andReturn().response.contentAsString)

    @Test
    fun `the superadmin replaces the gallery of a global exercise and the read models show it in order with signed URLs`() {
        val superadmin = seedUser(null, "SUPERADMIN")
        val exercise = seedGlobal()
        val (a, b, c) = List(3) { seedMedia(null, if (it == 1) "image/webp" else "image/png") }

        val put = json.readTree(call(superadmin, HttpMethod.PUT, "/platform/exercises/$exercise/images", ids(a, b, c)).andExpect(status().isOk).andReturn().response.contentAsString)
        assertEquals(listOf(1, 2, 3), put["images"].values().map { it["position"].asInt() })
        assertEquals(listOf(a, b, c).map { it.toString() }, put["images"].values().map { it["mediaId"].asString() })
        assertTrue(put["images"].all { it["url"].asString().startsWith("http") }, "signed GET URLs")

        val member = seedUser(seedGym(), "MEMBER")
        assertEquals(listOf(a, b, c).map { it.toString() }, read(member, "/exercises/$exercise")["images"].values().map { it["mediaId"].asString() })
        val listed = read(member, "/exercises?q=Zg&limit=100")["items"].single { it["id"].asString() == exercise.toString() }
        assertEquals(3, listed["images"].size(), "the list carries the gallery too")
        val platform = read(superadmin, "/platform/exercises?limit=100")["items"].single { it["id"].asString() == exercise.toString() }
        assertEquals(3, platform["images"].size())

        call(superadmin, HttpMethod.PUT, "/platform/exercises/$exercise/images", ids(c, a)).andExpect(status().isOk)
            .andExpect(jsonPath("$.images.length()").value(2)).andExpect(jsonPath("$.images[0].mediaId").value(c.toString())).andExpect(jsonPath("$.images[1].position").value(2))
        call(superadmin, HttpMethod.PUT, "/platform/exercises/$exercise/images", ids()).andExpect(status().isOk).andExpect(jsonPath("$.images.length()").value(0))
        assertEquals(0, read(member, "/exercises/$exercise")["images"].size(), "an exercise without gallery reads []")
    }

    @Test
    fun `a gallery with an unfit image is refused with 400 and the previous one stays`() {
        val superadmin = seedUser(null, "SUPERADMIN")
        val exercise = seedGlobal()
        val good = seedMedia(null)
        call(superadmin, HttpMethod.PUT, "/platform/exercises/$exercise/images", ids(good)).andExpect(status().isOk)
        val gymMedia = seedMedia(seedGym())
        val another = seedMedia(null)

        listOf(
            ids(seedMedia(null, "video/mp4")), ids(seedMedia(null, "image/gif")), ids(seedMedia(null, "image/svg+xml")), // not a gallery image type
            ids(gymMedia), // another scope
            ids(seedMedia(null, status = "PENDING")), ids(seedMedia(null, purpose = "GYM_LOGO")), ids(UUID.randomUUID()),
            ids(good, another, seedMedia(null), seedMedia(null)), // four
            ids(good, good), // duplicate
            """{"mediaIds":null}""", """{"mediaIds":[null]}""", """{}""", """{"mediaIds":[],"extra":1}""", """{"mediaIds":["nope"]}""", "not json",
        ).forEach { body -> call(superadmin, HttpMethod.PUT, "/platform/exercises/$exercise/images", body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED")) }

        assertEquals(listOf(good.toString()), read(superadmin, "/platform/exercises?limit=100")["items"].single { it["id"].asString() == exercise.toString() }["images"].values().map { it["mediaId"].asString() })
    }

    @Test
    fun `only the superadmin writes a global gallery, a retired or unknown exercise is 404`() {
        val gym = seedGym()
        val exercise = seedGlobal()
        val media = seedMedia(null)
        listOf(seedUser(gym, "GYM_ADMIN"), seedUser(gym, "TRAINER"), seedUser(gym, "MEMBER")).forEach {
            call(it, HttpMethod.PUT, "/platform/exercises/$exercise/images", ids(media)).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        }
        val superadmin = seedUser(null, "SUPERADMIN")
        val retired = seedGlobal()
        asSystem { jdbc.update("update exercise set archived_at = now() where id = ?", retired) }
        call(superadmin, HttpMethod.PUT, "/platform/exercises/$retired/images", ids(media)).andExpect(status().isNotFound)
        call(superadmin, HttpMethod.PUT, "/platform/exercises/${UUID.randomUUID()}/images", ids(media)).andExpect(status().isNotFound)
        mvc.perform(request(HttpMethod.PUT, "/platform/exercises/$exercise/images").contentType(MediaType.APPLICATION_JSON).content(ids(media))).andExpect(status().isUnauthorized)
        assertEquals(0, read(superadmin, "/platform/exercises?limit=100")["items"].single { it["id"].asString() == exercise.toString() }["images"].size())
    }

    @Test
    fun `a gym admin replaces the gallery of their own custom exercise and the gym reads it`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val id = createCustom(admin, "Zzz gallery")
        val (a, b) = List(2) { seedMedia(gym) }

        call(admin, HttpMethod.PUT, "/exercises/$id/images", ids(a, b)).andExpect(status().isOk)
            .andExpect(jsonPath("$.images.length()").value(2)).andExpect(jsonPath("$.images[1].mediaId").value(b.toString())).andExpect(jsonPath("$.images[0].url").exists())
        assertEquals(listOf(a, b).map { it.toString() }, read(seedUser(gym, "MEMBER"), "/exercises/$id")["images"].values().map { it["mediaId"].asString() })
        call(admin, HttpMethod.PATCH, "/exercises/$id", """{"name":"Zzz gallery 2"}""").andExpect(status().isOk).andExpect(jsonPath("$.images.length()").value(2))
        call(admin, HttpMethod.PUT, "/exercises/$id/images", ids()).andExpect(status().isOk).andExpect(jsonPath("$.images.length()").value(0))
    }

    @Test
    fun `a custom gallery refuses another scope, other types, a foreign gym's media and bad sizes`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val id = createCustom(admin, "Zzz strict")
        val own = seedMedia(gym)
        listOf(
            ids(seedMedia(null)), ids(seedMedia(seedGym())), ids(seedMedia(gym, "video/mp4")), ids(seedMedia(gym, "image/gif")),
            ids(seedMedia(gym, status = "PENDING")), ids(seedMedia(gym, purpose = "AVATAR")),
            ids(own, seedMedia(gym), seedMedia(gym), seedMedia(gym)), ids(own, own), """{"mediaIds":[null]}""", """{"mediaIds":[],"x":1}""",
        ).forEach { call(admin, HttpMethod.PUT, "/exercises/$id/images", it).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED")) }
        assertEquals(0, read(admin, "/exercises/$id")["images"].size())
    }

    @Test
    fun `a custom gallery is the gym admin's alone, a global one is 403 and another gym's is 404`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val own = createCustom(admin, "Zzz own")
        val global = seedGlobal()
        val foreign = createCustom(seedUser(seedGym(), "GYM_ADMIN"), "Zzz foreign")
        val media = seedMedia(gym)

        listOf(seedUser(gym, "TRAINER"), seedUser(gym, "MEMBER"), seedUser(null, "SUPERADMIN")).forEach {
            call(it, HttpMethod.PUT, "/exercises/$own/images", ids(media)).andExpect(status().isForbidden)
        }
        call(admin, HttpMethod.PUT, "/exercises/$global/images", ids(media)).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        call(admin, HttpMethod.PUT, "/exercises/$foreign/images", ids(media)).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        call(admin, HttpMethod.PUT, "/exercises/${UUID.randomUUID()}/images", ids(media)).andExpect(status().isNotFound)
        mvc.perform(request(HttpMethod.PUT, "/exercises/$own/images").contentType(MediaType.APPLICATION_JSON).content(ids(media))).andExpect(status().isUnauthorized)
        assertEquals(0, read(admin, "/exercises/$own")["images"].size())
    }

    @Test
    fun `a gym never reads the images or URLs of another gym's custom exercise`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val adminB = seedUser(gymB, "GYM_ADMIN")
        val foreign = createCustom(adminB, "Zzz secret")
        val secretMedia = seedMedia(gymB)
        call(adminB, HttpMethod.PUT, "/exercises/$foreign/images", ids(secretMedia)).andExpect(status().isOk)

        val adminA = seedUser(gymA, "GYM_ADMIN")
        val listing = call(adminA, HttpMethod.GET, "/exercises?q=Zzz&limit=100").andExpect(status().isOk).andReturn().response.contentAsString
        assertTrue("Zzz secret" !in listing && secretMedia.toString() !in listing, "the list leaks nothing of gym B")
        val direct = call(adminA, HttpMethod.GET, "/exercises/$foreign").andExpect(status().isNotFound).andReturn().response.contentAsString
        assertTrue(secretMedia.toString() !in direct && "images" !in direct && "http" !in direct, "the 404 carries no gallery")
        call(seedUser(gymA, "MEMBER"), HttpMethod.GET, "/exercises/$foreign").andExpect(status().isNotFound)
        assertEquals(1, read(adminB, "/exercises/$foreign")["images"].size(), "the owner still reads it")
    }
}
