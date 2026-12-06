package com.stratai.gym.saas.identity.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.FakeIdentityProvider
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasSize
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * `/users` administration of a gym's trainers and members through the real security chain and database
 * (account-provisioning: Deactivate and delete users; identity-access: Roles, Tenant isolation).
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@AutoConfigureMockMvc
@RecordApplicationEvents
@SpringBootTest
class UserAdminEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val clerk: FakeIdentityProvider,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @Autowired
    private lateinit var events: ApplicationEvents

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    @AfterTest
    fun reset() = clerk.reset()

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private class Gym(val id: UUID)

    private fun seedGym(): Gym = Gym(
        checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, valid_until) values (?, 'Gym', 'en', 'UTC', current_date + 30) returning id",
                    UUID::class.java, unique("g"),
                )
            },
        ),
    )

    private class Account(val id: UUID, val clerkId: String)

    private fun seedUser(
        gym: Gym,
        role: String,
        username: String = unique("u"),
        displayName: String = "Ana",
        status: String = "ACTIVE",
        trainer: Account? = null,
        validUntil: LocalDate = LocalDate.now().plusDays(30),
    ): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, ?, ?, ?) returning id",
                    UUID::class.java, gym.id, clerkId, username, displayName, role, status,
                ).also { userId ->
                    if (role == "MEMBER") {
                        jdbc.update(
                            "insert into member_profile (user_id, gym_id, trainer_id, membership_valid_until) values (?, ?, ?, ?)",
                            userId, gym.id, trainer?.id, validUntil,
                        )
                    }
                }
            },
        )
        return Account(id, clerkId)
    }

    private fun bearer(account: Account) = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = account.clerkId)}"

    private fun list(caller: Account, query: String = ""): ResultActions =
        mvc.perform(get("/users$query").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun getUser(caller: Account, id: String): ResultActions =
        mvc.perform(get("/users/$id").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun update(caller: Account, id: String, body: String): ResultActions = mvc.perform(
        patch("/users/$id").header(HttpHeaders.AUTHORIZATION, bearer(caller)).contentType(MediaType.APPLICATION_JSON).content(body),
    )

    private fun changesOf(id: UUID) = events.stream(UserChanged::class.java).filter { it.userId == UserId(id) }.count()

    // ---- GET /users

    @Test
    fun `an admin lists only the trainers and members of their own gym, with their assignment and validity`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val trainer = seedUser(gym, "TRAINER", username = "bob.trainer")
        val validUntil = LocalDate.now().plusDays(10)
        seedUser(gym, "MEMBER", username = "carl.member", trainer = trainer, validUntil = validUntil)
        seedUser(seedGym(), "MEMBER", username = "other.member")

        list(admin)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.total").value(2))
            .andExpect(jsonPath("$.items[*].username", contains("bob.trainer", "carl.member")))
            .andExpect(jsonPath("$.items[0].role").value("TRAINER"))
            .andExpect(jsonPath("$.items[0].membershipValidUntil").doesNotExist())
            .andExpect(jsonPath("$.items[1].trainerId").value(trainer.id.toString()))
            .andExpect(jsonPath("$.items[1].membershipValidUntil").value(validUntil.toString()))
    }

    @Test
    fun `the list filters by role and status and searches the username and the display name`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        seedUser(gym, "TRAINER", username = "bob.trainer", displayName = "Roberto Gomez")
        seedUser(gym, "MEMBER", username = "ana.silva", displayName = "Ana Silva")
        seedUser(gym, "MEMBER", username = "zed.off", displayName = "100% Zed", status = "DISABLED")

        list(admin, "?role=MEMBER").andExpect(jsonPath("$.items[*].username", contains("ana.silva", "zed.off")))
        list(admin, "?status=DISABLED").andExpect(jsonPath("$.items[*].username", contains("zed.off")))
        list(admin, "?q=ROBERTO").andExpect(jsonPath("$.items[*].username", contains("bob.trainer")))
        list(admin, "?q=silva").andExpect(jsonPath("$.items[*].username", contains("ana.silva")))
        list(admin, "?q=zed.of").andExpect(jsonPath("$.items[*].username", contains("zed.off")))
        // A percent sign is text, not a wildcard: "%" alone matches only the display name that contains it.
        list(admin, "?q=%").andExpect(jsonPath("$.items[*].username", contains("zed.off")))
        list(admin, "?role=TRAINER&status=DISABLED").andExpect(jsonPath("$.items", hasSize<Any>(0))).andExpect(jsonPath("$.total").value(0))
    }

    @Test
    fun `the list is paginated and reports the total`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        listOf("aaa", "bbb", "ccc").forEach { seedUser(gym, "MEMBER", username = it) }

        list(admin, "?limit=2")
            .andExpect(jsonPath("$.items[*].username", contains("aaa", "bbb")))
            .andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.limit").value(2)).andExpect(jsonPath("$.offset").value(0))
        list(admin, "?limit=2&offset=2")
            .andExpect(jsonPath("$.items[*].username", contains("ccc")))
            .andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.offset").value(2))
        list(admin).andExpect(jsonPath("$.limit").value(50))
    }

    @Test
    fun `a malformed list query is a 400 and non admins are refused`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")

        listOf("?limit=0", "?limit=101", "?offset=-1", "?role=GYM_ADMIN", "?role=SUPERADMIN", "?role=nobody", "?status=nope", "?limit=abc")
            .forEach { list(admin, it).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED")) }
        list(seedUser(gym, "TRAINER")).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        list(seedUser(gym, "MEMBER")).andExpect(status().isForbidden)
    }

    // ---- GET /users/{id}

    @Test
    fun `an admin reads a user of their gym while other gyms, admins and unknown ids are refused`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER", username = "ana.silva")

        getUser(admin, member.id.toString())
            .andExpect(status().isOk).andExpect(jsonPath("$.username").value("ana.silva")).andExpect(jsonPath("$.role").value("MEMBER"))
        getUser(admin, seedUser(seedGym(), "MEMBER").id.toString()).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        getUser(admin, UUID.randomUUID().toString()).andExpect(status().isNotFound)
        getUser(admin, seedUser(gym, "GYM_ADMIN").id.toString()).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        getUser(admin, "not-a-uuid").andExpect(status().isBadRequest)
        getUser(seedUser(gym, "TRAINER"), member.id.toString()).andExpect(status().isForbidden)
    }

    // ---- PATCH /users/{id}

    @Test
    fun `an admin renames a user, which announces the change and trims the name`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val trainer = seedUser(gym, "TRAINER", displayName = "Old Name")
        val member = seedUser(gym, "MEMBER", displayName = "Old Member")

        update(admin, trainer.id.toString(), """{"displayName":"  New Name  "}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.displayName").value("New Name")).andExpect(jsonPath("$.role").value("TRAINER"))
        update(admin, member.id.toString(), """{"displayName":"New Member"}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.displayName").value("New Member"))

        assertEquals(1, changesOf(trainer.id))
        assertEquals(1, changesOf(member.id))
        assertEquals("New Name", asSystem { jdbc.queryForObject("select display_name from app_user where id = ?", String::class.java, trainer.id) })
    }

    @Test
    fun `renaming refuses anything but a display name, other gyms and admins and changes nothing`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER", username = "ana.silva", displayName = "Ana")
        val foreign = seedUser(seedGym(), "MEMBER", displayName = "Foreign")
        val coAdmin = seedUser(gym, "GYM_ADMIN", displayName = "Co Admin")

        listOf("""{}""", """{"displayName":"  "}""", """{"displayName":null}""", """{"displayName":"x","role":"GYM_ADMIN"}""", """{"displayName":"x","username":"zzz"}""", """not json""")
            .forEach { update(admin, member.id.toString(), it).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED")) }
        update(admin, member.id.toString(), """{"displayName":"${"x".repeat(101)}"}""").andExpect(status().isBadRequest)
        update(admin, foreign.id.toString(), """{"displayName":"Hacked"}""").andExpect(status().isNotFound)
        update(admin, coAdmin.id.toString(), """{"displayName":"Hacked"}""").andExpect(status().isForbidden)
        update(seedUser(gym, "TRAINER"), member.id.toString(), """{"displayName":"Hacked"}""").andExpect(status().isForbidden)

        assertEquals("Ana", asSystem { jdbc.queryForObject("select display_name from app_user where id = ?", String::class.java, member.id) })
        assertEquals("Foreign", asSystem { jdbc.queryForObject("select display_name from app_user where id = ?", String::class.java, foreign.id) })
        assertEquals("Co Admin", asSystem { jdbc.queryForObject("select display_name from app_user where id = ?", String::class.java, coAdmin.id) })
        assertEquals(0, changesOf(member.id))
    }
}
