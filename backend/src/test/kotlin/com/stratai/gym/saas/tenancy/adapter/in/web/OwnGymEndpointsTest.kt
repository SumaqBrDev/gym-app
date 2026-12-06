package com.stratai.gym.saas.tenancy.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.GymStatusChanged
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * `PATCH /gym` through the real security chain and database (tenant-management: Branding and language). A gym's
 * own admin edits the name and language of the gym of their tenant context, and nothing else: the timezone, the
 * validity, the status and the code belong to the platform.
 */
@Import(TestcontainersConfiguration::class)
@AutoConfigureMockMvc
@RecordApplicationEvents
@SpringBootTest
class OwnGymEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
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

    private fun updateGym(caller: Account, body: String): ResultActions = mvc.perform(
        patch("/gym").header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = caller.clerkId)}")
            .contentType(MediaType.APPLICATION_JSON).content(body),
    )

    private fun row(gymId: UUID): Map<String, Any?> = checkNotNull(
        asSystem { jdbc.queryForMap("select code, name, language, timezone, status, valid_until, logo_media_id, version from gym where id = ?", gymId) },
    )

    private fun statusChanges(gymId: UUID) = events.stream(GymStatusChanged::class.java).filter { it.gymId == GymId(gymId) }.count()

    @Test
    fun `a gym admin edits the name and language of their own gym`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")

        updateGym(admin, """{"name":"  Fit Central  ","language":"pt-BR"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(gym.toString()))
            .andExpect(jsonPath("$.name").value("Fit Central"))
            .andExpect(jsonPath("$.language").value("pt-BR"))
            .andExpect(jsonPath("$.timezone").value("UTC"))
            .andExpect(jsonPath("$.status").value("ACTIVE"))

        val stored = row(gym)
        assertEquals("Fit Central", stored["name"])
        assertEquals("pt-BR", stored["language"])
        assertEquals("UTC", stored["timezone"])
        assertEquals(1L, (stored["version"] as Number).toLong())
        assertEquals(0, statusChanges(gym), "no protected field can change here, so nothing is announced")
    }

    @Test
    fun `absent and null fields stay as they are`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")

        updateGym(admin, """{"name":"Renamed","language":null,"timezone":null}""").andExpect(status().isOk)

        val stored = row(gym)
        assertEquals("Renamed", stored["name"])
        assertEquals("en", stored["language"])
        assertEquals("UTC", stored["timezone"])
    }

    @Test
    fun `a gym admin that tries to change the timezone, validity, status or code is refused with 403 and changes nothing`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val before = row(gym)

        listOf(
            """{"name":"Leak","timezone":"America/Lima"}""",
            """{"name":"Leak","validUntil":"2099-01-01"}""",
            """{"name":"Leak","status":"INACTIVE"}""",
            """{"name":"Leak","code":"hacked"}""",
            """{"timezone":"UTC"}""",
        ).forEach { body ->
            updateGym(admin, body).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        }

        assertEquals(before, row(gym))
        assertEquals(0, statusChanges(gym))
    }

    @Test
    fun `any other unknown property is refused with 400 and changes nothing`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val before = row(gym)

        listOf(
            """{"name":"Leak","logoMediaId":"${UUID.randomUUID()}"}""",
            """{"name":"Leak","id":"${UUID.randomUUID()}"}""",
            """{"name":"Leak","gymId":"${UUID.randomUUID()}"}""",
        ).forEach { body ->
            updateGym(admin, body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }

        assertEquals(before, row(gym))
    }

    @Test
    fun `invalid values are refused with 400 and change nothing`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val before = row(gym)

        listOf(
            """{"language":"fr"}""",
            """{"name":"   "}""",
            """{"name":"${"x".repeat(101)}"}""",
        ).forEach { body ->
            updateGym(admin, body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }

        assertEquals(before, row(gym))
    }

    @Test
    fun `a malformed body is refused with a problem+json 400`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val before = row(gym)

        listOf("not json", """{"name":""", "[1]", """{"name":{"a":1}}""", "").forEach { body ->
            updateGym(admin, body)
                .andExpect(status().isBadRequest)
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }

        assertEquals(before, row(gym))
    }

    @Test
    fun `only a gym admin edits the gym, so trainers, members and the superadmin are refused`() {
        val gym = seedGym()
        val before = row(gym)

        listOf(seedUser(gym, "TRAINER"), seedUser(gym, "MEMBER"), seedUser(null, "SUPERADMIN")).forEach { caller ->
            updateGym(caller, """{"name":"Leak"}""").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        }

        assertEquals(before, row(gym))
    }

    @Test
    fun `an admin edits only their own gym whatever the request names`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val admin = seedUser(gymA, "GYM_ADMIN")
        val beforeB = row(gymB)

        mvc.perform(
            patch("/gym").header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = admin.clerkId)}")
                .header("X-Gym-Id", gymB.toString()).contentType(MediaType.APPLICATION_JSON).content("""{"name":"Mine"}"""),
        ).andExpect(status().isOk).andExpect(jsonPath("$.id").value(gymA.toString()))

        assertEquals("Mine", row(gymA)["name"])
        assertEquals(beforeB, row(gymB))
    }

    @Test
    fun `a request without a token is refused`() {
        mvc.perform(patch("/gym").contentType(MediaType.APPLICATION_JSON).content("""{"name":"Leak"}""")).andExpect(status().isUnauthorized)
    }
}
