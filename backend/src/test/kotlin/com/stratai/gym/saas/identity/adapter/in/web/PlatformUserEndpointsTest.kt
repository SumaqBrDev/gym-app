package com.stratai.gym.saas.identity.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.CreateUserResult
import com.stratai.gym.saas.identity.application.FakeIdentityProvider
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.hamcrest.Matchers.hasLength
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * `POST /platform/gyms/{id}/admins` and `POST /platform/users/{id}/password-reset` through the real security chain
 * and database, with a scripted Clerk (account-provisioning: Who creates whom, Password regeneration).
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@AutoConfigureMockMvc
@RecordApplicationEvents
@SpringBootTest
class PlatformUserEndpointsTest @Autowired constructor(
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

    private class Gym(val id: UUID, val code: String)

    private fun seedGym(): Gym {
        val code = unique("g")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, valid_until) values (?, ?, 'en', 'UTC', current_date + 30) returning id",
                    UUID::class.java, code, "Gym $code",
                )
            },
        )
        return Gym(id, code)
    }

    private class Account(val id: UUID, val clerkId: String)

    private fun seedUser(gym: Gym?, role: String, status: String = "ACTIVE"): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, ?) returning id",
                    UUID::class.java, gym?.id, clerkId.takeIf { status != "PENDING" }, unique("u"), role, status,
                )
            },
        )
        return Account(id, clerkId)
    }

    private val superadmin by lazy { seedUser(null, "SUPERADMIN") }

    private fun bearer(account: Account) = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = account.clerkId)}"

    private fun createAdmin(caller: Account, gymId: Any, body: String, key: String? = UUID.randomUUID().toString()): ResultActions = mvc.perform(
        post("/platform/gyms/$gymId/admins").header(HttpHeaders.AUTHORIZATION, bearer(caller)).contentType(MediaType.APPLICATION_JSON).content(body)
            .apply { key?.let { header("Idempotency-Key", it) } },
    )

    private fun adminBody(username: String = unique("a")) = """{"username":"$username","displayName":"Gym Owner"}"""

    private fun reset(caller: Account, target: Any) =
        mvc.perform(post("/platform/users/$target/password-reset").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun userRow(username: String): Map<String, Any?> = checkNotNull(
        asSystem { jdbc.queryForMap("select id, gym_id, role, status, must_change_password from app_user where username = ?", username) },
    )

    private fun changesOf(id: UUID) = events.stream(UserChanged::class.java).filter { it.userId == UserId(id) }.count()

    // ---- POST /platform/gyms/{id}/admins

    @Test
    fun `a superadmin creates the admin of a gym, sees the password once and the response is not cacheable`() {
        val gym = seedGym()
        val username = unique("a")

        createAdmin(superadmin, gym.id, adminBody(username))
            .andExpect(status().isCreated)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.user.username").value(username))
            .andExpect(jsonPath("$.user.role").value("GYM_ADMIN"))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.user.mustChangePassword").value(true))
            .andExpect(jsonPath("$.initialPassword", hasLength(16)))

        val row = userRow(username)
        assertEquals(gym.id, row["gym_id"])
        assertEquals("GYM_ADMIN", row["role"])
        assertEquals("${gym.code}_$username", clerk.created.single().first)
        assertTrue(changesOf(row["id"] as UUID) >= 1)
    }

    @Test
    fun `a retry with the same key answers without the password and creates nothing twice`() {
        val gym = seedGym()
        val username = unique("a")
        val key = UUID.randomUUID().toString()
        createAdmin(superadmin, gym.id, adminBody(username), key).andExpect(status().isCreated)

        createAdmin(superadmin, gym.id, adminBody(username), key)
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.user.username").value(username))
            .andExpect(jsonPath("$.initialPassword").doesNotExist())

        assertEquals(1, clerk.created.size)
    }

    @Test
    fun `a gym admin cannot create admins, not even for their own gym, and nothing is looked up first`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")

        createAdmin(admin, gym.id, "not json").andExpect(status().isForbidden)
        createAdmin(admin, UUID.randomUUID(), adminBody()).andExpect(status().isForbidden)

        assertEquals(0, clerk.created.size)
    }

    @Test
    fun `an unknown gym is not found and a taken username or a bad request leaves nothing behind`() {
        val gym = seedGym()
        val username = unique("a")
        createAdmin(superadmin, gym.id, adminBody(username)).andExpect(status().isCreated)

        createAdmin(superadmin, UUID.randomUUID(), adminBody()).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        createAdmin(superadmin, gym.id, adminBody(username)).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("USERNAME_TAKEN"))
        createAdmin(superadmin, gym.id, adminBody("x")).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        createAdmin(superadmin, gym.id, adminBody(), key = "").andExpect(status().isBadRequest)

        assertEquals(1, clerk.created.size)
    }

    @Test
    fun `a username the identity provider refuses is a 422 with its own code`() {
        val gym = seedGym()
        val username = unique("a")
        val key = UUID.randomUUID().toString()
        clerk.script += { CreateUserResult.UsernameRejected }
        clerk.script += { CreateUserResult.UsernameRejected }

        createAdmin(superadmin, gym.id, adminBody(username), key)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("USERNAME_REJECTED"))

        assertEquals(0, asSystem { jdbc.queryForObject("select count(*) from app_user where username = ?", Int::class.java, username) })
        createAdmin(superadmin, gym.id, adminBody(username), key)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("USERNAME_REJECTED"))
        assertEquals(2, clerk.created.size)
    }

    @Test
    fun `the same username in two gyms does not collide`() {
        val username = unique("a")

        createAdmin(superadmin, seedGym().id, adminBody(username)).andExpect(status().isCreated)
        createAdmin(superadmin, seedGym().id, adminBody(username)).andExpect(status().isCreated)
    }

    @Test
    fun `an admin body naming anything but the username and display name is rejected and creates nothing`() {
        val gym = seedGym()
        val username = unique("a")

        listOf(
            """{"username":"$username","displayName":"Owner","role":"SUPERADMIN"}""",
            """{"username":"$username","displayName":"Owner","gymId":"${UUID.randomUUID()}"}""",
        ).forEach { body ->
            createAdmin(superadmin, gym.id, body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }

        assertEquals(0, clerk.created.size)
        assertEquals(0, asSystem { jdbc.queryForObject("select count(*) from app_user where username = ?", Int::class.java, username) })
    }

    @Test
    fun `an admin can be created in an INACTIVE gym so a gym is set up before it is activated`() {
        val gym = seedGym()
        asSystem { jdbc.update("update gym set status = 'INACTIVE' where id = ?", gym.id) }

        createAdmin(superadmin, gym.id, adminBody()).andExpect(status().isCreated)
    }

    @Test
    fun `a key of the superadmin never collides with the same key of the gym's own admin`() {
        val gym = seedGym()
        val gymAdmin = seedUser(gym, "GYM_ADMIN")
        val key = UUID.randomUUID().toString()
        createAdmin(superadmin, gym.id, adminBody(), key).andExpect(status().isCreated)

        mvc.perform(
            post("/users").header(HttpHeaders.AUTHORIZATION, bearer(gymAdmin)).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("""{"username":"${unique("t")}","displayName":"Coach","role":"TRAINER"}"""),
        ).andExpect(status().isCreated)

        val stored = checkNotNull(asSystem { jdbc.queryForList("select key from idempotency_key where gym_id = ?", String::class.java, gym.id) })
        assertEquals(setOf(key, "platform:$key"), stored.toSet())
    }

    @Test
    fun `a superadmin key is validated before it is namespaced so it may be 246 characters at most`() {
        val gym = seedGym()

        createAdmin(superadmin, gym.id, adminBody(), "x".repeat(247)).andExpect(status().isBadRequest)
        createAdmin(superadmin, gym.id, adminBody(), "has space").andExpect(status().isBadRequest)
        createAdmin(superadmin, gym.id, adminBody(), "x".repeat(246)).andExpect(status().isCreated)
    }

    // ---- GET /platform/gyms/{id}/admins

    private fun listAdmins(caller: Account, gymId: Any) =
        mvc.perform(get("/platform/gyms/$gymId/admins").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    @Test
    fun `a superadmin lists only the admins of the gym, by local username and without any secret`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val pending = seedUser(gym, "GYM_ADMIN", status = "PENDING")
        seedUser(gym, "TRAINER")
        seedUser(gym, "MEMBER")
        val other = seedUser(seedGym(), "GYM_ADMIN")

        listAdmins(superadmin, gym.id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[?(@.id == '${admin.id}')].status").value("ACTIVE"))
            .andExpect(jsonPath("$.items[?(@.id == '${pending.id}')].status").value("PENDING"))
            .andExpect(jsonPath("$.items[?(@.id == '${other.id}')]").isEmpty)
            .andExpect(jsonPath("$.items[0].username").isString)
            .andExpect(jsonPath("$.items[0].displayName").value("Ana"))
            .andExpect(jsonPath("$.items[0].mustChangePassword").value(false))
            .andExpect(jsonPath("$.items[0].role").doesNotExist())
            .andExpect(jsonPath("$.items[0].clerkUserId").doesNotExist())
    }

    @Test
    fun `an admin created through the platform shows up with its local username`() {
        val gym = seedGym()
        val username = unique("a")
        createAdmin(superadmin, gym.id, adminBody(username)).andExpect(status().isCreated)

        listAdmins(superadmin, gym.id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].username").value(username))
            .andExpect(jsonPath("$.items[0].mustChangePassword").value(true))
    }

    @Test
    fun `a gym without admins lists nothing and an unknown gym is not found`() {
        listAdmins(superadmin, seedGym().id).andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(0))
        listAdmins(superadmin, UUID.randomUUID()).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
    }

    @Test
    fun `a gym admin cannot list admins, not even of their own gym`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")

        listAdmins(admin, gym.id).andExpect(status().isForbidden)
        listAdmins(admin, UUID.randomUUID()).andExpect(status().isForbidden)
    }

    // ---- POST /platform/users/{id}/password-reset

    @Test
    fun `a superadmin regenerates the password of a gym admin, which is shown once and forces a change`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")

        reset(superadmin, admin.id)
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.userId").value(admin.id.toString()))
            .andExpect(jsonPath("$.newPassword", hasLength(16)))

        assertEquals(true, asSystem { jdbc.queryForObject("select must_change_password from app_user where id = ?", Boolean::class.java, admin.id) })
        assertEquals(admin.clerkId, clerk.updates.single().first)
        assertTrue(changesOf(admin.id) >= 1)
    }

    @Test
    fun `only gym admins can be reset from the platform and the others are refused`() {
        val gym = seedGym()
        val others = listOf(seedUser(gym, "TRAINER"), seedUser(gym, "MEMBER"), seedUser(null, "SUPERADMIN"))

        others.forEach { reset(superadmin, it.id).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN")) }
        reset(superadmin, UUID.randomUUID()).andExpect(status().isNotFound)

        assertEquals(0, clerk.updates.size)
    }

    @Test
    fun `a gym admin cannot use the platform reset, not even on a colleague`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val colleague = seedUser(gym, "GYM_ADMIN")

        reset(admin, colleague.id).andExpect(status().isForbidden)

        assertEquals(0, clerk.updates.size)
    }

    @Test
    fun `an account without a usable login cannot be reset and the identity provider outage is retryable`() {
        val pending = seedUser(seedGym(), "GYM_ADMIN", status = "PENDING")
        reset(superadmin, pending.id).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CONFLICT"))

        clerk.down = true
        reset(superadmin, seedUser(seedGym(), "GYM_ADMIN").id).andExpect(status().isServiceUnavailable).andExpect(header().exists(HttpHeaders.RETRY_AFTER))
        createAdmin(superadmin, seedGym().id, adminBody()).andExpect(status().isServiceUnavailable)
    }
}
