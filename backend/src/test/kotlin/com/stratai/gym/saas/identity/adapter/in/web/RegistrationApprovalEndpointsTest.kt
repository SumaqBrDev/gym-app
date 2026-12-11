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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * Approving, rejecting and deleting self-registrations through the real security chain and database
 * (member-self-registration: Approve and reject, Rejected requests reserve the username; account-provisioning: delete).
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@AutoConfigureMockMvc
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension::class)
@SpringBootTest
class RegistrationApprovalEndpointsTest @Autowired constructor(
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

    private class Account(val id: UUID, val clerkId: String)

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

    private fun seedUser(gym: Gym, role: String, status: String = "ACTIVE", origin: String = "ADMIN"): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status, origin) " +
                        "values (?, ?, ?, 'Ana', ?, ?, ?) returning id",
                    UUID::class.java, gym.id, clerkId, unique("u"), role, status, origin,
                ).also { userId ->
                    if (role == "MEMBER") {
                        jdbc.update(
                            "insert into member_profile (user_id, gym_id, membership_valid_until) values (?, ?, ?)",
                            userId, gym.id, LocalDate.now(),
                        )
                    }
                }
            },
        )
        return Account(id, clerkId)
    }

    private fun seedPending(gym: Gym) = seedUser(gym, "MEMBER", "AWAITING_APPROVAL", "SELF")

    private fun bearer(account: Account) = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = account.clerkId)}"

    private fun approve(caller: Account, id: UUID, body: String? = """{"membershipValidUntil":"2099-01-31"}"""): ResultActions =
        mvc.perform(
            post("/users/$id:approve").header(HttpHeaders.AUTHORIZATION, bearer(caller)).contentType(MediaType.APPLICATION_JSON)
                .apply { if (body != null) content(body) },
        )

    private fun reject(caller: Account, id: UUID): ResultActions =
        mvc.perform(post("/users/$id:reject").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun deleteUser(caller: Account, id: UUID): ResultActions =
        mvc.perform(delete("/users/$id").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun statusOf(id: UUID) = asSystem { jdbc.queryForObject("select status from app_user where id = ?", String::class.java, id) }

    private fun approvedAtOf(id: UUID) = asSystem { jdbc.queryForObject("select approved_at from app_user where id = ?", java.sql.Timestamp::class.java, id) }

    private fun validUntilOf(id: UUID) =
        asSystem { jdbc.queryForObject("select membership_valid_until from member_profile where user_id = ?", LocalDate::class.java, id) }

    private fun exists(id: UUID) = asSystem { jdbc.queryForObject("select count(*) from app_user where id = ?", Int::class.java, id) } == 1

    private fun changesOf(id: UUID) = events.stream(UserChanged::class.java).filter { it.userId == UserId(id) }.count()

    private fun assertNoIdentityProviderCall() {
        assertTrue(clerk.created.isEmpty() && clerk.deleted.isEmpty() && clerk.banned.isEmpty() && clerk.updates.isEmpty())
    }

    // ---- POST /users/{id}:approve

    @Test
    fun `approving sets ACTIVE, the expiry and approved_at, makes no Clerk call and lets the member in at once`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedPending(gym)
        mvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, bearer(member)))
            .andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("ACCOUNT_PENDING_APPROVAL"))

        approve(admin, member.id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(member.id.toString()))
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.membershipValidUntil").value("2099-01-31"))

        assertEquals("ACTIVE", statusOf(member.id))
        assertNotNull(approvedAtOf(member.id))
        assertEquals(LocalDate.of(2099, 1, 31), validUntilOf(member.id))
        assertEquals(1, changesOf(member.id))
        assertNoIdentityProviderCall()
        mvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, bearer(member))).andExpect(status().isOk)
    }

    @Test
    fun `a pending member of an expired or inactive gym gets the gym denial, not the pending one`() {
        val expired = seedGym()
        val inactive = seedGym()
        asSystem { jdbc.update("update gym set valid_until = current_date - 2 where id = ?", expired.id) }
        asSystem { jdbc.update("update gym set status = 'INACTIVE' where id = ?", inactive.id) }

        mvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, bearer(seedPending(expired))))
            .andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("GYM_EXPIRED"))
        mvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, bearer(seedPending(inactive))))
            .andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("GYM_INACTIVE"))
    }

    @Test
    fun `approving without a membership date is a validation error and the user stays pending`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedPending(gym)

        for (body in listOf("{}", """{"membershipValidUntil":null}""", """{"membershipValidUntil":"1999-12-31"}""", """{"membershipValidUntil":"2101-01-01"}""", """{"membershipValidUntil":"2099-01-31","x":1}""")) {
            approve(admin, member.id, body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
        approve(admin, member.id, """{"membershipValidUntil":"not-a-date"}""").andExpect(status().isBadRequest)

        assertEquals("AWAITING_APPROVAL", statusOf(member.id))
        assertNull(approvedAtOf(member.id))
        assertEquals(0, changesOf(member.id))
    }

    @Test
    fun `repeating the approval is an idempotent 200 that changes nothing`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedPending(gym)
        approve(admin, member.id).andExpect(status().isOk)
        val approvedAt = approvedAtOf(member.id)

        approve(admin, member.id, """{"membershipValidUntil":"2098-06-30"}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.status").value("ACTIVE"))

        assertEquals(approvedAt, approvedAtOf(member.id))
        assertEquals(LocalDate.of(2099, 1, 31), validUntilOf(member.id))
        assertEquals(1, changesOf(member.id))
    }

    @Test
    fun `approving a user that is not a pending self-registration is a conflict and changes nothing`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val adminCreated = seedUser(gym, "MEMBER", "ACTIVE", "ADMIN")
        val rejected = seedUser(gym, "MEMBER", "REJECTED", "SELF")
        val disabled = seedUser(gym, "MEMBER", "DISABLED", "SELF")
        // An ADMIN-origin row can never be waiting for approval, whatever its status says.
        val oddity = seedUser(gym, "MEMBER", "AWAITING_APPROVAL", "ADMIN")

        for ((account, expected) in listOf(adminCreated to "ACTIVE", rejected to "REJECTED", disabled to "DISABLED", oddity to "AWAITING_APPROVAL")) {
            approve(admin, account.id).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CONFLICT"))
            assertEquals(expected, statusOf(account.id))
            assertNull(approvedAtOf(account.id))
        }
    }

    @Test
    fun `only the admin of the same gym approves or rejects`() {
        val gym = seedGym()
        val other = seedGym()
        val trainer = seedUser(gym, "TRAINER")
        val member = seedPending(gym)
        val outsider = seedUser(other, "GYM_ADMIN")

        approve(trainer, member.id).andExpect(status().isForbidden)
        reject(trainer, member.id).andExpect(status().isForbidden)
        approve(outsider, member.id).andExpect(status().isNotFound)
        reject(outsider, member.id).andExpect(status().isNotFound)
        mvc.perform(post("/users/${member.id}:approve").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized)

        assertEquals("AWAITING_APPROVAL", statusOf(member.id))
    }

    // ---- POST /users/{id}:reject

    @Test
    fun `rejecting keeps the row, makes no Clerk call and denies the member with the rejected code`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedPending(gym)

        reject(admin, member.id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("REJECTED"))

        assertEquals("REJECTED", statusOf(member.id))
        assertNull(approvedAtOf(member.id))
        assertEquals(1, changesOf(member.id))
        assertNoIdentityProviderCall()
        mvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, bearer(member)))
            .andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("ACCOUNT_REJECTED"))
    }

    @Test
    fun `repeating the rejection is an idempotent 200`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedPending(gym)
        reject(admin, member.id).andExpect(status().isOk)

        reject(admin, member.id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("REJECTED"))

        assertEquals(1, changesOf(member.id))
    }

    @Test
    fun `rejecting a user that is not pending is a conflict`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val active = seedUser(gym, "MEMBER")
        val approved = seedPending(gym)
        approve(admin, approved.id).andExpect(status().isOk)

        reject(admin, active.id).andExpect(status().isConflict)
        reject(admin, approved.id).andExpect(status().isConflict)

        assertEquals("ACTIVE", statusOf(active.id))
        assertEquals("ACTIVE", statusOf(approved.id))
    }

    // ---- delete

    @Test
    fun `deleting a rejected request deletes the Clerk user then the row, which frees the username`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER", "REJECTED", "SELF")

        deleteUser(admin, member.id).andExpect(status().isNoContent)

        assertEquals(listOf(member.clerkId), clerk.deleted.toList())
        assertTrue(!exists(member.id))
        assertEquals(1, changesOf(member.id))
    }

    @Test
    fun `deleting a pending request flips it to rejected first and then removes it`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedPending(gym)
        var statusWhenClerkDeleted: String? = null
        clerk.onDelete = { statusWhenClerkDeleted = statusOf(member.id) }

        deleteUser(admin, member.id).andExpect(status().isNoContent)

        assertEquals("REJECTED", statusWhenClerkDeleted, "an approval racing with the deletion must find the row already rejected")
        assertEquals(listOf(member.clerkId), clerk.deleted.toList())
        assertTrue(!exists(member.id))
    }

    @Test
    fun `an approval cannot win once a deletion of the pending request has started`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedPending(gym)
        var approveStatus: Int? = null
        clerk.onDelete = { approveStatus = approve(admin, member.id).andReturn().response.status }

        deleteUser(admin, member.id).andExpect(status().isNoContent)

        assertEquals(409, approveStatus)
        assertTrue(!exists(member.id))
    }

    @Test
    fun `deactivating a pending or rejected request is a conflict`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        for (state in listOf("AWAITING_APPROVAL", "REJECTED")) {
            val member = seedUser(gym, "MEMBER", state, "SELF")
            mvc.perform(post("/users/${member.id}:deactivate").header(HttpHeaders.AUTHORIZATION, bearer(admin))).andExpect(status().isConflict)
            assertEquals(state, statusOf(member.id))
        }
        assertTrue(clerk.banned.isEmpty())
    }

    @Test
    fun `a rejected request keeps reserving its username until it is deleted`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedPending(gym)
        val username = checkNotNull(asSystem { jdbc.queryForObject("select username from app_user where id = ?", String::class.java, member.id) })
        reject(admin, member.id).andExpect(status().isOk)

        val reserved = asSystem {
            jdbc.queryForObject("select count(*) from app_user where gym_id = ? and username = ?", Int::class.java, gym.id, username)
        }
        assertEquals(1, reserved)
        deleteUser(admin, member.id).andExpect(status().isNoContent)
        val freed = asSystem {
            jdbc.queryForObject("select count(*) from app_user where gym_id = ? and username = ?", Int::class.java, gym.id, username)
        }
        assertEquals(0, freed)
    }
}
