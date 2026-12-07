package com.stratai.gym.saas.identity.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.BanResult
import com.stratai.gym.saas.identity.application.FakeIdentityProvider
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.MemberDeleted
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
import kotlin.test.assertTrue
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * Deactivating and deleting the users of a gym through the real security chain and database
 * (account-provisioning: Deactivate and delete users; identity-access: Deactivated users, A3).
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@AutoConfigureMockMvc
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension::class)
@SpringBootTest
class UserLifecycleEndpointsTest @Autowired constructor(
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

    private fun seedUser(gym: Gym, role: String, status: String = "ACTIVE", trainer: Account? = null): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, ?) returning id",
                    UUID::class.java, gym.id, clerkId, unique("u"), role, status,
                ).also { userId ->
                    if (role == "MEMBER") {
                        jdbc.update(
                            "insert into member_profile (user_id, gym_id, trainer_id, membership_valid_until) values (?, ?, ?, ?)",
                            userId, gym.id, trainer?.id, LocalDate.now().plusDays(30),
                        )
                    }
                }
            },
        )
        return Account(id, clerkId)
    }

    private fun bearer(account: Account) = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = account.clerkId)}"

    private fun deactivate(caller: Account, id: String): ResultActions =
        mvc.perform(post("/users/$id:deactivate").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun deleteUser(caller: Account, id: String): ResultActions =
        mvc.perform(delete("/users/$id").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun statusOf(id: UUID) = asSystem { jdbc.queryForObject("select status from app_user where id = ?", String::class.java, id) }

    private fun trainerOf(id: UUID) =
        asSystem { jdbc.queryForObject("select trainer_id from member_profile where user_id = ?", UUID::class.java, id) }

    private fun changesOf(id: UUID) = events.stream(UserChanged::class.java).filter { it.userId == UserId(id) }.count()

    // ---- POST /users/{id}:deactivate

    @Test
    fun `an admin deactivates a member, who is refused at once while the data stays and Clerk bans the account`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")

        deactivate(admin, member.id.toString())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DISABLED"))
            .andExpect(jsonPath("$.id").value(member.id.toString()))
            .andExpect(jsonPath("$.banned").value(true))

        assertEquals("DISABLED", statusOf(member.id))
        assertEquals(1, changesOf(member.id))
        assertEquals(listOf(member.clerkId), clerk.banned.toList())
        mvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, bearer(member)))
            .andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("USER_DISABLED"))
        assertEquals(1, asSystem { jdbc.queryForObject("select count(*) from member_profile where user_id = ?", Int::class.java, member.id) })
    }

    @Test
    fun `deactivating a trainer unassigns their members, who stay active`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val trainer = seedUser(gym, "TRAINER")
        val otherTrainer = seedUser(gym, "TRAINER")
        val mine = seedUser(gym, "MEMBER", trainer = trainer)
        val alsoMine = seedUser(gym, "MEMBER", trainer = trainer)
        val theirs = seedUser(gym, "MEMBER", trainer = otherTrainer)

        deactivate(admin, trainer.id.toString()).andExpect(status().isOk).andExpect(jsonPath("$.role").value("TRAINER"))

        assertEquals(null, trainerOf(mine.id))
        assertEquals(null, trainerOf(alsoMine.id))
        assertEquals(otherTrainer.id, trainerOf(theirs.id))
        assertEquals("ACTIVE", statusOf(mine.id))
        assertEquals(1, changesOf(trainer.id))
        assertEquals(listOf(trainer.clerkId), clerk.banned.toList())
    }

    @Test
    fun `deactivating a deactivated user changes nothing locally but tries the Clerk ban again`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER", status = "DISABLED")

        deactivate(admin, member.id.toString()).andExpect(status().isOk).andExpect(jsonPath("$.status").value("DISABLED"))

        assertEquals(0, changesOf(member.id))
        assertEquals(listOf(member.clerkId), clerk.banned.toList())
    }

    @Test
    fun `a user whose provisioning is not finished cannot be deactivated`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")

        listOf("PENDING", "FAILED").forEach { state ->
            val member = seedUser(gym, "MEMBER", status = state)

            deactivate(admin, member.id.toString()).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CONFLICT"))
            assertEquals(state, statusOf(member.id))
        }
        assertEquals(emptyList(), clerk.banned.toList())
    }

    @Test
    fun `the local deactivation holds when Clerk cannot ban, because the status already blocks the user`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val noBans = seedUser(gym, "MEMBER")
        val outage = seedUser(gym, "MEMBER")

        clerk.banResult = BanResult.NotAvailable
        deactivate(admin, noBans.id.toString())
            .andExpect(status().isOk).andExpect(jsonPath("$.status").value("DISABLED")).andExpect(jsonPath("$.banned").value(false))
        clerk.banResult = BanResult.Banned
        clerk.banDown = true
        deactivate(admin, outage.id.toString())
            .andExpect(status().isOk).andExpect(jsonPath("$.status").value("DISABLED")).andExpect(jsonPath("$.banned").value(false))

        assertEquals("DISABLED", statusOf(noBans.id))
        assertEquals("DISABLED", statusOf(outage.id))
        // The same request, repeated once Clerk is back, re-attempts the ban.
        clerk.banDown = false
        deactivate(admin, outage.id.toString()).andExpect(status().isOk).andExpect(jsonPath("$.banned").value(true))
        assertEquals(outage.clerkId, clerk.banned.last())
    }

    @Test
    fun `a ban that did not happen is logged at ERROR with a stable key and ids only, so it can be alerted on`(output: CapturedOutput) {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val noBans = seedUser(gym, "MEMBER")
        val outage = seedUser(gym, "MEMBER")

        clerk.banResult = BanResult.NotAvailable
        deactivate(admin, noBans.id.toString()).andExpect(status().isOk)
        clerk.banResult = BanResult.Banned
        clerk.banDown = true
        deactivate(admin, outage.id.toString()).andExpect(status().isOk)

        val errors = output.all.lines().filter { " ERROR " in it }
        assertTrue(errors.any { "identity.ban.unavailable" in it && noBans.id.toString() in it }, "no unavailable alert in: $errors")
        assertTrue(errors.any { "identity.ban.failed" in it && outage.id.toString() in it }, "no failed alert in: $errors")
        // Ids and the exception class only: neither the Clerk id nor the failure message is logged.
        assertTrue(errors.none { noBans.clerkId in it || outage.clerkId in it }, "provider ids leaked: $errors")
    }

    // ---- DELETE /users/{id}

    private fun rowsOf(id: UUID) = asSystem {
        jdbc.queryForObject("select count(*) from app_user where id = ?", Int::class.java, id)!! +
            jdbc.queryForObject("select count(*) from member_profile where user_id = ?", Int::class.java, id)!!
    }

    private fun deletions(id: UUID) = events.stream(MemberDeleted::class.java).filter { it.userId == UserId(id) }.toList()

    @Test
    fun `an admin deletes a member, removing the Clerk user and every local row and announcing it`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")
        asSystem {
            jdbc.update("insert into idempotency_key (gym_id, key, fingerprint, user_id) values (?, 'k1', 'f', ?)", gym.id, member.id)
        }

        deleteUser(admin, member.id.toString()).andExpect(status().isNoContent)

        assertEquals(0, rowsOf(member.id))
        assertEquals(0, asSystem { jdbc.queryForObject("select count(*) from idempotency_key where user_id = ?", Int::class.java, member.id) })
        assertEquals(listOf(member.clerkId), clerk.deleted.toList())
        assertEquals(listOf(MemberDeleted(UserId(member.id), GymId(gym.id))), deletions(member.id))
        // Once when the member is blocked and once when the row is gone.
        assertEquals(2, changesOf(member.id))
    }

    @Test
    fun `a deactivated member can still be deleted`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER", status = "DISABLED")

        deleteUser(admin, member.id.toString()).andExpect(status().isNoContent)

        assertEquals(0, rowsOf(member.id))
        assertEquals(1, changesOf(member.id))
    }

    @Test
    fun `a trainer is not deleted but deactivated instead, and admins, other gyms and bad ids are refused`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val trainer = seedUser(gym, "TRAINER")
        val coAdmin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")
        val foreign = seedUser(seedGym(), "MEMBER")

        deleteUser(admin, trainer.id.toString()).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        deleteUser(admin, coAdmin.id.toString()).andExpect(status().isForbidden)
        deleteUser(admin, foreign.id.toString()).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        deleteUser(admin, UUID.randomUUID().toString()).andExpect(status().isNotFound)
        deleteUser(admin, "not-a-uuid").andExpect(status().isBadRequest)
        deleteUser(seedUser(gym, "TRAINER"), member.id.toString()).andExpect(status().isForbidden)
        deleteUser(member, member.id.toString()).andExpect(status().isForbidden)

        listOf(trainer, coAdmin, member, foreign).forEach { assertEquals("ACTIVE", statusOf(it.id)) }
        assertEquals(listOf(1, 1, 2, 2), listOf(trainer, coAdmin, member, foreign).map { rowsOf(it.id) })
        assertEquals(emptyList(), clerk.deleted.toList())
        assertEquals(0, deletions(member.id).size)
        assertEquals(0, changesOf(member.id))
    }

    @Test
    fun `when Clerk cannot delete, the member stays deactivated locally and the admin may retry`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")

        clerk.deleteDown = true
        deleteUser(admin, member.id.toString())
            .andExpect(status().isServiceUnavailable).andExpect(header().exists(HttpHeaders.RETRY_AFTER))
            .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))

        assertEquals("DISABLED", statusOf(member.id))
        assertEquals(2, rowsOf(member.id))
        assertEquals(0, deletions(member.id).size)

        clerk.deleteDown = false
        deleteUser(admin, member.id.toString()).andExpect(status().isNoContent)

        assertEquals(0, rowsOf(member.id))
        assertEquals(1, deletions(member.id).size)
        // Blocked once on the first attempt; the retry found it already blocked and announced only the removal.
        assertEquals(2, changesOf(member.id))
    }

    @Test
    fun `when the member changes after Clerk deleted the account, the conflict says so and a retry finishes the deletion`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")

        // A concurrent request reactivates the member while Clerk is deleting the account (between the two transactions).
        clerk.onDelete = { asSystem { jdbc.update("update app_user set status = 'ACTIVE' where id = ?", member.id) } }
        deleteUser(admin, member.id.toString())
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CONFLICT"))
            .andExpect(jsonPath("$.detail").value(containsString("already deleted in the identity provider")))
        assertEquals(2, rowsOf(member.id))

        clerk.onDelete = null
        deleteUser(admin, member.id.toString()).andExpect(status().isNoContent)
        assertEquals(0, rowsOf(member.id))
        assertEquals(2, clerk.deleted.size)
    }

    @Test
    fun `a member whose provisioning is not finished cannot be deleted`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")

        listOf("PENDING", "FAILED").forEach { state ->
            val member = seedUser(gym, "MEMBER", status = state)

            deleteUser(admin, member.id.toString()).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CONFLICT"))
            assertEquals(state, statusOf(member.id))
        }
        assertEquals(emptyList(), clerk.deleted.toList())
    }

    @Test
    fun `deactivating refuses other gyms, admins, non admins and bad ids and changes nothing`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")
        val foreign = seedUser(seedGym(), "MEMBER")
        val coAdmin = seedUser(gym, "GYM_ADMIN")

        deactivate(admin, foreign.id.toString()).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        deactivate(admin, UUID.randomUUID().toString()).andExpect(status().isNotFound)
        deactivate(admin, coAdmin.id.toString()).andExpect(status().isForbidden)
        deactivate(admin, "not-a-uuid").andExpect(status().isBadRequest)
        deactivate(seedUser(gym, "TRAINER"), member.id.toString()).andExpect(status().isForbidden)
        deactivate(member, member.id.toString()).andExpect(status().isForbidden)

        assertEquals("ACTIVE", statusOf(foreign.id))
        assertEquals("ACTIVE", statusOf(coAdmin.id))
        assertEquals("ACTIVE", statusOf(member.id))
        assertEquals(emptyList(), clerk.banned.toList())
        assertEquals(0, changesOf(member.id))
    }
}
