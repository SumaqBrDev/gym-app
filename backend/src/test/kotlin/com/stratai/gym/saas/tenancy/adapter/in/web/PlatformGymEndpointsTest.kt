package com.stratai.gym.saas.tenancy.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.FakeIdentityProvider
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.GymStatusChanged
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import org.hamcrest.Matchers.hasItem
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * `/platform/gyms` through the real security chain and database (tenant-management: Gym creation, Gym update,
 * activation and validity). Only the SUPERADMIN may call it.
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@AutoConfigureMockMvc
@RecordApplicationEvents
@SpringBootTest
class PlatformGymEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    @Suppress("unused") private val clerk: FakeIdentityProvider,
) {
    @Autowired
    private lateinit var events: ApplicationEvents

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private class Account(val id: UUID, val clerkId: String)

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
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) " +
                        "values (?, ?, ?, 'Ana', ?, 'ACTIVE') returning id",
                    UUID::class.java, gymId, clerkId, unique("u"), role,
                )
            },
        )
        return Account(id, clerkId)
    }

    private val superadmin by lazy { seedUser(null, "SUPERADMIN") }

    private fun bearer(account: Account) = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = account.clerkId)}"

    private fun call(caller: Account, builder: org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder, body: String? = null): ResultActions =
        mvc.perform(builder.header(HttpHeaders.AUTHORIZATION, bearer(caller)).apply { body?.let { contentType(MediaType.APPLICATION_JSON).content(it) } })

    private fun createBody(
        code: String = unique("c"),
        name: String = "Fit Central",
        language: String = "pt-BR",
        timezone: String = "America/Sao_Paulo",
        validUntil: String = LocalDate.now().plusDays(60).toString(),
    ) = """{"code":"$code","name":"$name","language":"$language","timezone":"$timezone","validUntil":"$validUntil"}"""

    private fun createGym(body: String = createBody()): UUID {
        val response = call(superadmin, post("/platform/gyms"), body).andExpect(status().isCreated).andReturn().response.contentAsString
        return UUID.fromString(Regex("\"id\":\"([^\"]+)\"").find(response)!!.groupValues[1])
    }

    private fun statusChanges(gymId: UUID) = events.stream(GymStatusChanged::class.java).filter { it.gymId == GymId(gymId) }.count()

    private fun row(gymId: UUID): Map<String, Any?> =
        checkNotNull(asSystem { jdbc.queryForMap("select code, name, language, timezone, status, valid_until from gym where id = ?", gymId) })

    // ---- authorization

    @Test
    fun `every platform gym operation is forbidden to a gym admin before the body or the id is looked at`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val unknown = UUID.randomUUID()

        call(admin, post("/platform/gyms"), "not json").andExpect(status().isForbidden)
        call(admin, get("/platform/gyms")).andExpect(status().isForbidden)
        call(admin, get("/platform/gyms/$unknown")).andExpect(status().isForbidden)
        call(admin, patch("/platform/gyms/$unknown"), "not json").andExpect(status().isForbidden)
        call(admin, post("/platform/gyms/$unknown:activate")).andExpect(status().isForbidden)
        call(admin, post("/platform/gyms/$unknown:deactivate")).andExpect(status().isForbidden)
    }

    @Test
    fun `a gym admin cannot create a gym`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val code = unique("c")

        call(admin, post("/platform/gyms"), createBody(code)).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))

        assertEquals(0, asSystem { jdbc.queryForObject("select count(*) from gym where code = ?", Int::class.java, code) })
    }

    @Test
    fun `a request without a token is unauthenticated`() {
        mvc.perform(get("/platform/gyms")).andExpect(status().isUnauthorized)
    }

    // ---- creation

    @Test
    fun `a superadmin creates an ACTIVE gym with a normalized code`() {
        val code = unique("c")
        val mixedCase = code.uppercase()

        call(superadmin, post("/platform/gyms"), createBody(code = " $mixedCase "))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.code").value(code))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.language").value("pt-BR"))
            .andExpect(jsonPath("$.timezone").value("America/Sao_Paulo"))
            .andExpect(jsonPath("$.logoMediaId").doesNotExist())

        assertEquals("ACTIVE", row(idOf(code))["status"])
    }

    private fun idOf(code: String): UUID = checkNotNull(asSystem { jdbc.queryForObject("select id from gym where code = ?", UUID::class.java, code) })

    @Test
    fun `a duplicate code in any casing is a conflict and creates nothing`() {
        val code = unique("c")
        createGym(createBody(code))

        call(superadmin, post("/platform/gyms"), createBody(code.uppercase()))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("GYM_CODE_TAKEN"))

        assertEquals(1, asSystem { jdbc.queryForObject("select count(*) from gym where code = ?", Int::class.java, code) })
    }

    @Test
    fun `invalid input is rejected with a validation error`() {
        listOf(
            createBody(code = "fit_central"),
            createBody(code = "ab"),
            createBody(code = "platform"),
            createBody(name = " "),
            createBody(language = "fr"),
            createBody(timezone = "Mars/Olympus"),
            createBody(validUntil = LocalDate.now().minusDays(2).toString()),
            """{"code":"abcd"}""",
            "not json",
        ).forEach { body ->
            call(superadmin, post("/platform/gyms"), body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
    }

    // ---- reading

    @Test
    fun `a gym can be read and listed`() {
        val id = createGym()

        call(superadmin, get("/platform/gyms/$id")).andExpect(status().isOk).andExpect(jsonPath("$.id").value(id.toString()))
        call(superadmin, get("/platform/gyms")).andExpect(status().isOk).andExpect(jsonPath("$.items[*].id", hasItem(id.toString())))
    }

    @Test
    fun `an unknown gym is not found`() {
        call(superadmin, get("/platform/gyms/${UUID.randomUUID()}")).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        call(superadmin, patch("/platform/gyms/${UUID.randomUUID()}"), """{"name":"x"}""").andExpect(status().isNotFound)
        call(superadmin, post("/platform/gyms/${UUID.randomUUID()}:activate")).andExpect(status().isNotFound)
        call(superadmin, post("/platform/gyms/${UUID.randomUUID()}:deactivate")).andExpect(status().isNotFound)
    }

    // ---- update

    @Test
    fun `name, language, timezone and validity are editable and the code is not`() {
        val code = unique("c")
        val id = createGym(createBody(code))
        val until = LocalDate.now().plusDays(400)

        call(superadmin, patch("/platform/gyms/$id"), """{"name":"Renamed","language":"es","timezone":"America/Lima","validUntil":"$until"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.code").value(code))
            .andExpect(jsonPath("$.name").value("Renamed"))

        val stored = row(id)
        assertEquals(code, stored["code"])
        assertEquals("Renamed", stored["name"])
        assertEquals("es", stored["language"])
        assertEquals("America/Lima", stored["timezone"])
        assertEquals(until.toString(), stored["valid_until"].toString())
    }

    @Test
    fun `an update naming the code, the status or any unknown property is rejected and changes nothing`() {
        val id = createGym()

        listOf("""{"code":"hijacked","name":"Renamed"}""", """{"status":"INACTIVE"}""", """{"name":"Renamed","color":"red"}""").forEach { body ->
            call(superadmin, patch("/platform/gyms/$id"), body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }

        assertEquals("Fit Central", row(id)["name"])
        assertEquals("ACTIVE", row(id)["status"])
    }

    private fun seedMedia(gym: UUID?, purpose: String = "GYM_LOGO", status: String = "READY"): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status) values (?, ?, ?, 'image/png', 1000, ?) returning id",
                UUID::class.java, gym, "seed/${UUID.randomUUID()}", purpose, status,
            )
        },
    )

    @Test
    fun `the superadmin links a completed logo that belongs to that gym`() {
        val gym = createGym()
        val logo = seedMedia(gym)

        call(superadmin, patch("/platform/gyms/$gym"), """{"logoMediaId":"$logo"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.logoMediaId").value(logo.toString()))

        assertEquals(logo, checkNotNull(asSystem { jdbc.queryForObject("select logo_media_id from gym where id = ?", UUID::class.java, gym) }))
    }

    @Test
    fun `a logo of another gym, a pending one, one of another purpose or an unknown one is refused with 400`() {
        val gym = createGym()
        val other = createGym()

        listOf(seedMedia(other), seedMedia(gym, status = "PENDING"), seedMedia(gym, purpose = "AVATAR"), seedMedia(null, purpose = "EXERCISE_MEDIA"), UUID.randomUUID())
            .forEach { media ->
                call(superadmin, patch("/platform/gyms/$gym"), """{"logoMediaId":"$media"}""")
                    .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            }

        assertEquals(null, asSystem { jdbc.queryForObject("select logo_media_id from gym where id = ?", UUID::class.java, gym) })
    }

    @Test
    fun `a null property is treated as absent`() {
        val id = createGym()

        call(superadmin, patch("/platform/gyms/$id"), """{"name":null,"language":"es"}""").andExpect(status().isOk)

        assertEquals("Fit Central", row(id)["name"])
        assertEquals("es", row(id)["language"])
    }

    @Test
    fun `a superadmin who must still change the password is refused on the platform paths`() {
        val pending = seedUser(null, "SUPERADMIN")
        asSystem { jdbc.update("update app_user set must_change_password = true where id = ?", pending.id) }

        call(pending, get("/platform/gyms")).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"))
        call(pending, post("/platform/gyms"), createBody()).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"))
    }

    @Test
    fun `a partial update leaves the other fields alone`() {
        val id = createGym()

        call(superadmin, patch("/platform/gyms/$id"), """{"name":"Only the name"}""").andExpect(status().isOk)

        assertEquals("pt-BR", row(id)["language"])
        assertEquals("America/Sao_Paulo", row(id)["timezone"])
    }

    @Test
    fun `an invalid update is rejected and changes nothing`() {
        val id = createGym()

        listOf("""{"name":"fine","language":"fr"}""", """{"timezone":"+02:00"}""", """{"name":""}""", "not json").forEach { body ->
            call(superadmin, patch("/platform/gyms/$id"), body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }

        assertEquals("Fit Central", row(id)["name"])
    }

    @Test
    fun `validity can move into the past to expire a gym on purpose`() {
        val id = createGym()

        call(superadmin, patch("/platform/gyms/$id"), """{"validUntil":"${LocalDate.now().minusDays(1)}"}""").andExpect(status().isOk)
    }

    // ---- activation and the cache

    @Test
    fun `deactivation and reactivation flip the status, keep the data and are announced`() {
        val gymId = seedGym()
        val member = seedUser(gymId, "GYM_ADMIN")
        val before = statusChanges(gymId)

        call(superadmin, post("/platform/gyms/$gymId:deactivate")).andExpect(status().isOk).andExpect(jsonPath("$.status").value("INACTIVE"))
        assertEquals("INACTIVE", row(gymId)["status"])
        assertEquals(1, asSystem { jdbc.queryForObject("select count(*) from app_user where id = ?", Int::class.java, member.id) })

        call(superadmin, post("/platform/gyms/$gymId:activate")).andExpect(status().isOk).andExpect(jsonPath("$.status").value("ACTIVE"))
        assertEquals("ACTIVE", row(gymId)["status"])
        assertEquals(before + 2, statusChanges(gymId))
    }

    @Test
    fun `a deactivated gym blocks its users at once and reactivation restores them`() {
        val gymId = seedGym()
        val admin = seedUser(gymId, "GYM_ADMIN")
        call(admin, get("/me")).andExpect(status().isOk)

        call(superadmin, post("/platform/gyms/$gymId:deactivate")).andExpect(status().isOk)
        call(admin, get("/me")).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("GYM_INACTIVE"))

        call(superadmin, post("/platform/gyms/$gymId:activate")).andExpect(status().isOk)
        call(admin, get("/me")).andExpect(status().isOk)
    }

    @Test
    fun `an expired gym is unblocked at once when the validity is extended`() {
        val gymId = seedGym()
        val admin = seedUser(gymId, "GYM_ADMIN")
        call(superadmin, patch("/platform/gyms/$gymId"), """{"validUntil":"${LocalDate.now().minusDays(3)}"}""").andExpect(status().isOk)
        call(admin, get("/me")).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("GYM_EXPIRED"))

        call(superadmin, patch("/platform/gyms/$gymId"), """{"validUntil":"${LocalDate.now().plusDays(30)}"}""").andExpect(status().isOk)

        call(admin, get("/me")).andExpect(status().isOk)
    }

    @Test
    fun `validity and timezone changes are announced but a rename is not`() {
        val id = createGym()
        val before = statusChanges(id)

        call(superadmin, patch("/platform/gyms/$id"), """{"name":"Renamed"}""").andExpect(status().isOk)
        assertEquals(before, statusChanges(id))

        call(superadmin, patch("/platform/gyms/$id"), """{"validUntil":"${LocalDate.now().plusDays(90)}"}""").andExpect(status().isOk)
        call(superadmin, patch("/platform/gyms/$id"), """{"timezone":"America/Lima"}""").andExpect(status().isOk)
        assertEquals(before + 2, statusChanges(id))
    }

    @Test
    fun `a failed update announces nothing`() {
        val id = createGym()
        val before = statusChanges(id)

        call(superadmin, patch("/platform/gyms/$id"), """{"validUntil":"${LocalDate.now().plusDays(90)}","language":"fr"}""").andExpect(status().isBadRequest)

        assertEquals(before, statusChanges(id))
    }
}
