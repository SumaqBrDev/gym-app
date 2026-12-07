package com.stratai.gym.saas.identity.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.CreateUserResult
import com.stratai.gym.saas.identity.application.FakeIdentityProvider
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.identity.application.UpdatePasswordResult
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.LocalDate
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.hamcrest.Matchers.hasLength
import org.hamcrest.Matchers.startsWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * `POST /users`, `POST /users/{id}/password-reset` and `POST /me/password` through the real security chain and
 * database, with a scripted Clerk (account-provisioning: Who creates whom, Generated password, Password
 * regeneration, Forced password change).
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@AutoConfigureMockMvc
@SpringBootTest
class AccountEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val clerk: FakeIdentityProvider,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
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

    /** A user and the Clerk subject its tokens carry. */
    private class Account(val id: UUID, val clerkId: String)

    private fun seedUser(gym: Gym, role: String, status: String = "ACTIVE", mustChange: Boolean = false): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status, must_change_password) " +
                        "values (?, ?, ?, 'Ana', ?, ?, ?) returning id",
                    UUID::class.java, gym.id, clerkId.takeIf { status != "PENDING" }, unique("u"), role, status, mustChange,
                )
            },
        )
        return Account(id, clerkId)
    }

    private fun bearer(account: Account) = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = account.clerkId)}"

    private fun createUser(
        caller: Account,
        body: String,
        key: String? = UUID.randomUUID().toString(),
    ): ResultActions = mvc.perform(
        post("/users").header(HttpHeaders.AUTHORIZATION, bearer(caller)).contentType(MediaType.APPLICATION_JSON).content(body)
            .apply { key?.let { header("Idempotency-Key", it) } },
    )

    private fun memberBody(username: String = unique("m"), until: String? = LocalDate.now().plusDays(30).toString()) =
        """{"username":"$username","displayName":"Ana Silva","role":"MEMBER"${until?.let { ""","membershipValidUntil":"$it"""" }.orEmpty()}}"""

    private fun reset(caller: Account, target: String) =
        mvc.perform(post("/users/$target/password-reset").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun changePassword(caller: Account, body: String) = mvc.perform(
        post("/me/password").header(HttpHeaders.AUTHORIZATION, bearer(caller)).contentType(MediaType.APPLICATION_JSON).content(body),
    )

    private fun me(caller: Account) = mvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun mustChange(id: UUID): Boolean = checkNotNull(
        asSystem { jdbc.queryForObject("select must_change_password from app_user where id = ?", Boolean::class.java, id) },
    )

    // ---- POST /users

    @Test
    fun `an admin creates a member, receives the password once and the response is not cacheable`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val username = unique("m")

        createUser(admin, memberBody(username))
            .andExpect(status().isCreated)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.user.username").value(username))
            .andExpect(jsonPath("$.user.role").value("MEMBER"))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andExpect(jsonPath("$.user.mustChangePassword").value(true))
            .andExpect(jsonPath("$.initialPassword", hasLength(16)))

        assertEquals("${gym.code}_$username", clerk.created.single().first)
    }

    @Test
    fun `a new account must change its password before anything else and then resumes normal access`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val body = """{"username":"${unique("t")}","displayName":"Tom","role":"TRAINER"}"""
        createUser(admin, body).andExpect(status().isCreated)
        val (_, password, externalId) = clerk.created.single()
        val trainer = Account(externalId.value, clerk.existing.getValue(externalId))

        me(trainer).andExpect(status().isOk).andExpect(jsonPath("$.flags.mustChangePassword").value(true))
        createUser(trainer, body).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"))

        changePassword(trainer, """{"currentPassword":"$password","newPassword":"${password}-changed"}""").andExpect(status().isNoContent)

        me(trainer).andExpect(jsonPath("$.flags.mustChangePassword").value(false))
        createUser(trainer, body).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
    }

    @Test
    fun `repeating a request with the same key replays the user without a second password`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val key = UUID.randomUUID().toString()
        val body = memberBody()
        createUser(admin, body, key).andExpect(status().isCreated)

        createUser(admin, body, key)
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.user.id").isString)
            .andExpect(jsonPath("$.initialPassword").doesNotExist())

        assertEquals(1, clerk.created.size)
    }

    @Test
    fun `the Idempotency-Key header is required`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")

        createUser(admin, memberBody(), key = null)
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        createUser(admin, memberBody(), key = "").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `a gym admin key in the platform namespace is a 400 and creates nothing`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")

        createUser(admin, memberBody(), key = "platform:abc").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        createUser(admin, memberBody(), key = "platform:").andExpect(status().isBadRequest)
        createUser(admin, memberBody(), key = "Platform:abc").andExpect(status().isCreated)
        assertEquals(1, clerk.created.size)
    }

    @Test
    fun `an Idempotency-Key with whitespace or non printable characters is a 400`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")

        listOf("has space", "clé", "x".repeat(256)).forEach { key ->
            createUser(admin, memberBody(), key = key).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `account problems are never cached`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")

        createUser(admin, memberBody(), key = "")
            .andExpect(status().isBadRequest)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        reset(admin, UUID.randomUUID().toString())
            .andExpect(status().isNotFound)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        clerk.down = true
        reset(admin, seedUser(gym, "MEMBER").id.toString())
            .andExpect(status().isServiceUnavailable)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    @Test
    fun `a taken username and a reused key are conflicts with their own codes`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val username = unique("m")
        val key = UUID.randomUUID().toString()
        createUser(admin, memberBody(username), key).andExpect(status().isCreated)

        createUser(admin, memberBody(username.uppercase()))
            .andExpect(status().isConflict)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("USERNAME_TAKEN"))
        createUser(admin, memberBody(unique("m")), key).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
    }

    @Test
    fun `a username the identity provider refuses is a 422 with its own code and leaves nothing behind`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val username = unique("m")
        val key = UUID.randomUUID().toString()
        clerk.script += { CreateUserResult.UsernameRejected }
        clerk.script += { CreateUserResult.UsernameRejected }

        createUser(admin, memberBody(username), key)
            .andExpect(status().isUnprocessableContent)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("USERNAME_REJECTED"))

        assertEquals(1, clerk.created.size, "a rejected username is not retried")
        assertEquals(0, asSystem { jdbc.queryForObject("select count(*) from app_user where username = ?", Int::class.java, username) })
        // The key was not consumed: the same request is decided again, not replayed and not a server error.
        createUser(admin, memberBody(username), key)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("USERNAME_REJECTED"))
        assertEquals(2, clerk.created.size)
    }

    @Test
    fun `malformed requests are validation failures that echo nothing back`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val bodies = listOf(
            memberBody("a b"),
            memberBody("ab"),
            memberBody(until = null),
            """{"username":"ana1","displayName":"  ","role":"TRAINER"}""",
            """{"username":"ana1","displayName":"Ana","role":"WIZARD"}""",
            """{"username":"ana1","displayName":"Ana"}""",
            """{"username":"ana1","displayName":"Ana","role":"MEMBER","membershipValidUntil":"secret-not-a-date"}""",
            "not json",
        )

        bodies.forEach { body ->
            createUser(admin, body)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret-not-a-date"))))
        }
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `only a gym admin creates accounts, and only trainers and members`() {
        val gym = seedGym()

        listOf("TRAINER", "MEMBER").forEach { role ->
            createUser(seedUser(gym, role), memberBody()).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        }
        val admin = seedUser(gym, "GYM_ADMIN")
        listOf("GYM_ADMIN", "SUPERADMIN").forEach { role ->
            createUser(admin, """{"username":"boss1","displayName":"Boss","role":"$role"}""")
                .andExpect(status().isForbidden)
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
        }
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `a Clerk outage is a retryable 503`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        clerk.down = true

        createUser(admin, memberBody())
            .andExpect(status().isServiceUnavailable)
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
            .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
    }

    @Test
    fun `the preflight allows the Idempotency-Key header`() {
        mvc.perform(
            options("/users")
                .header(HttpHeaders.ORIGIN, TestJwts.ALLOWED_PARTY)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type,idempotency-key"),
        ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, org.hamcrest.Matchers.containsStringIgnoringCase("Idempotency-Key")))
    }

    // ---- POST /users/{id}/password-reset

    @Test
    fun `an admin regenerates a member's password, which is shown once and forces a change`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")

        reset(admin, member.id.toString())
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.userId").value(member.id.toString()))
            .andExpect(jsonPath("$.newPassword", hasLength(16)))

        assertTrue(mustChange(member.id))
        assertEquals(1, clerk.updates.size)
    }

    @Test
    fun `resetting is refused across gyms, for admins and by non admins, and unknown ids are not found`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val foreign = seedUser(seedGym(), "MEMBER")
        val member = seedUser(gym, "MEMBER")

        reset(admin, foreign.id.toString()).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        reset(admin, UUID.randomUUID().toString()).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        reset(admin, seedUser(gym, "GYM_ADMIN").id.toString()).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        reset(seedUser(gym, "TRAINER"), member.id.toString()).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        reset(admin, "not-a-uuid").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))

        assertFalse(mustChange(foreign.id))
        assertTrue(clerk.updates.isEmpty())
    }

    @Test
    fun `resetting an account that is not active is a conflict and a Clerk outage a 503`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val pending = seedUser(gym, "MEMBER", status = "PENDING")
        val member = seedUser(gym, "MEMBER")

        reset(admin, pending.id.toString()).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CONFLICT"))

        clerk.down = true
        reset(admin, member.id.toString())
            .andExpect(status().isServiceUnavailable)
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
            .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
    }

    // ---- POST /me/password

    @Test
    fun `a user with a pending change sets a compliant password and the flag clears at once`() {
        val gym = seedGym()
        val member = seedUser(gym, "MEMBER", mustChange = true)
        me(member).andExpect(jsonPath("$.flags.mustChangePassword").value(true))

        changePassword(member, """{"currentPassword":"the-current-password","newPassword":"a-compliant-password"}""").andExpect(status().isNoContent)

        assertEquals(listOf(member.clerkId to "a-compliant-password"), clerk.updates.toList())
        assertFalse(mustChange(member.id))
        me(member).andExpect(jsonPath("$.flags.mustChangePassword").value(false))
    }

    @Test
    fun `a weak or breached password is a 422 PASSWORD_REJECTED and the flag stays`() {
        val member = seedUser(seedGym(), "MEMBER", mustChange = true)
        clerk.updateScript += UpdatePasswordResult.Rejected

        changePassword(member, """{"currentPassword":"the-current-password","newPassword":"short"}""")
            .andExpect(status().isUnprocessableContent)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("PASSWORD_REJECTED"))
            .andExpect(jsonPath("$.detail", startsWith("The password")))
        changePassword(member, """{"currentPassword":"the-current-password","newPassword":"a-breached-password"}""")
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("PASSWORD_REJECTED"))

        assertTrue(mustChange(member.id))
    }

    @Test
    fun `a malformed password request, an outage and a missing token are refused without echoing the password`() {
        val member = seedUser(seedGym(), "MEMBER", mustChange = true)

        changePassword(member, """{"currentPassword":"the-current-password","newPassword":["12345678"]}""")
            .andExpect(status().isBadRequest)
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("12345678"))))
        changePassword(member, "{}").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        changePassword(member, """{"newPassword":"a-compliant-password"}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))

        clerk.down = true
        changePassword(member, """{"currentPassword":"the-current-password","newPassword":"a-compliant-password"}""").andExpect(status().isServiceUnavailable)
        assertTrue(mustChange(member.id))

        mvc.perform(post("/me/password").contentType(MediaType.APPLICATION_JSON).content("""{"currentPassword":"the-current-password","newPassword":"a-compliant-password"}"""))
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun `the attempt past the limit is a 429 TOO_MANY_PASSWORD_ATTEMPTS with Retry-After and Clerk is not asked`() {
        val member = seedUser(seedGym(), "MEMBER")
        clerk.currentPassword = "the-real-current-password"
        val wrong = """{"currentPassword":"the-current-password","newPassword":"a-compliant-password"}"""
        repeat(5) { changePassword(member, wrong).andExpect(status().isUnprocessableContent) }
        val verifications = clerk.verifications.size

        changePassword(member, """{"currentPassword":"the-real-current-password","newPassword":"a-compliant-password"}""")
            .andExpect(status().isTooManyRequests)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, org.hamcrest.Matchers.matchesPattern("[1-9][0-9]*")))
            .andExpect(jsonPath("$.code").value("TOO_MANY_PASSWORD_ATTEMPTS"))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("a-compliant-password"))))

        assertEquals(verifications, clerk.verifications.size)
        assertTrue(clerk.updates.isEmpty())
    }

    @Test
    fun `one principal hitting the limit does not block another`() {
        val gym = seedGym()
        val noisy = seedUser(gym, "MEMBER")
        val other = seedUser(gym, "MEMBER")
        val body = """{"currentPassword":"the-current-password","newPassword":"a-compliant-password"}"""
        repeat(5) { changePassword(noisy, body) }
        changePassword(noisy, body).andExpect(status().isTooManyRequests)

        changePassword(other, body).andExpect(status().isNoContent)
    }

    @Test
    fun `a wrong current password is a 422 CURRENT_PASSWORD_INVALID and nothing changes`() {
        val member = seedUser(seedGym(), "MEMBER", mustChange = true)
        clerk.currentPassword = "the-real-current-password"

        changePassword(member, """{"currentPassword":"the-current-password","newPassword":"a-compliant-password"}""")
            .andExpect(status().isUnprocessableContent)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INVALID"))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("the-current-password"))))

        assertTrue(clerk.updates.isEmpty())
        assertTrue(mustChange(member.id))
    }

    @Test
    fun `passwords over 128 characters and bodies over 4 KB are a 400 VALIDATION_FAILED without echoing the password`() {
        val member = seedUser(seedGym(), "MEMBER", mustChange = true)
        val tooLong = "x".repeat(129)

        changePassword(member, """{"currentPassword":"the-current-password","newPassword":"$tooLong"}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(tooLong))))
        changePassword(member, """{"currentPassword":"$tooLong","newPassword":"a-compliant-password"}""")
            .andExpect(status().isBadRequest)
        changePassword(member, """{"currentPassword":"the-current-password","newPassword":"a-compliant-password","padding":"pppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppppp"}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))

        assertTrue(clerk.updates.isEmpty())
    }

    @Test
    fun `a change superseded by an admin reset is a 409 CONFLICT and the flag stays`() {
        val member = seedUser(seedGym(), "MEMBER", mustChange = true)
        clerk.onUpdate = {
            clerk.onUpdate = null
            asSystem { jdbc.update("update app_user set version = version + 1 where id = ?", member.id) }
        }

        changePassword(member, """{"currentPassword":"the-current-password","newPassword":"a-compliant-password"}""")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CONFLICT"))

        assertTrue(mustChange(member.id))
    }
}
