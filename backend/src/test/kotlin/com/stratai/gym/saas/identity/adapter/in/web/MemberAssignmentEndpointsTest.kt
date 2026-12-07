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
import kotlin.test.assertTrue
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * Assigning a trainer to a member and setting the membership end through the real security chain and database
 * (account-provisioning: Member assignment and validity; identity-access: Member membership expiry).
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@AutoConfigureMockMvc
@RecordApplicationEvents
@SpringBootTest
class MemberAssignmentEndpointsTest @Autowired constructor(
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

    private fun seedUser(gym: Gym, role: String, status: String = "ACTIVE", trainer: Account? = null, validUntil: LocalDate = LocalDate.now().plusDays(30)): Account {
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
                            userId, gym.id, trainer?.id, validUntil,
                        )
                    }
                }
            },
        )
        return Account(id, clerkId)
    }

    private fun bearer(account: Account) = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = account.clerkId)}"

    private fun putJson(caller: Account, path: String, body: String): ResultActions =
        mvc.perform(put(path).header(HttpHeaders.AUTHORIZATION, bearer(caller)).contentType(MediaType.APPLICATION_JSON).content(body))

    private fun assign(caller: Account, memberId: String, body: String) = putJson(caller, "/members/$memberId/trainer", body)

    private fun setMembership(caller: Account, memberId: String, body: String) = putJson(caller, "/members/$memberId/membership", body)

    private fun trainerOf(id: UUID) =
        asSystem { jdbc.queryForObject("select trainer_id from member_profile where user_id = ?", UUID::class.java, id) }

    private fun validUntilOf(id: UUID) =
        asSystem { jdbc.queryForObject("select membership_valid_until from member_profile where user_id = ?", LocalDate::class.java, id) }

    private fun changesOf(id: UUID) = events.stream(UserChanged::class.java).filter { it.userId == UserId(id) }.count()

    // ---- PUT /members/{id}/trainer

    @Test
    fun `an admin assigns a member to a trainer of the gym and the detail shows it`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val trainer = seedUser(gym, "TRAINER")
        val member = seedUser(gym, "MEMBER")

        assign(admin, member.id.toString(), """{"trainerId":"${trainer.id}"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(member.id.toString()))
            .andExpect(jsonPath("$.role").value("MEMBER"))
            .andExpect(jsonPath("$.trainerId").value(trainer.id.toString()))
            .andExpect(jsonPath("$.membershipValidUntil").exists())

        assertEquals(trainer.id, trainerOf(member.id))
        // The cached principal of a member does not hold the trainer, so nothing is announced.
        assertEquals(0, changesOf(member.id))
    }

    @Test
    fun `reassigning moves the member to the new trainer and null clears the assignment`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val first = seedUser(gym, "TRAINER")
        val second = seedUser(gym, "TRAINER")
        val member = seedUser(gym, "MEMBER", trainer = first)

        assign(admin, member.id.toString(), """{"trainerId":"${second.id}"}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.trainerId").value(second.id.toString()))
        assertEquals(second.id, trainerOf(member.id))

        assign(admin, member.id.toString(), """{"trainerId":null}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.trainerId").doesNotExist())
        assertEquals(null, trainerOf(member.id))
        // Clearing an unassigned member is not an error.
        assign(admin, member.id.toString(), """{"trainerId":null}""").andExpect(status().isOk)
    }

    @Test
    fun `a trainer that is not an active trainer of the same gym is rejected the same way whatever the reason`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")
        val foreignTrainer = seedUser(seedGym(), "TRAINER")
        val disabled = seedUser(gym, "TRAINER", status = "DISABLED")
        val pending = seedUser(gym, "TRAINER", status = "PENDING")
        val otherMember = seedUser(gym, "MEMBER")
        val coAdmin = seedUser(gym, "GYM_ADMIN")

        val refused = listOf(foreignTrainer.id, UUID.randomUUID(), disabled.id, pending.id, otherMember.id, coAdmin.id).map { trainerId ->
            assign(admin, member.id.toString(), """{"trainerId":"$trainerId"}""")
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andReturn().response.contentAsString
        }

        // Another gym's trainer cannot be told apart from an id that does not exist.
        assertEquals(1, refused.toSet().size)
        assertEquals(null, trainerOf(member.id))
    }

    @Test
    fun `only members of the gym can be assigned and only by an admin`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val trainer = seedUser(gym, "TRAINER")
        val member = seedUser(gym, "MEMBER")
        val foreignMember = seedUser(seedGym(), "MEMBER")
        val body = """{"trainerId":"${trainer.id}"}"""

        assign(admin, foreignMember.id.toString(), body).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        assign(admin, UUID.randomUUID().toString(), body).andExpect(status().isNotFound)
        assign(admin, trainer.id.toString(), body).andExpect(status().isNotFound)
        assign(admin, admin.id.toString(), body).andExpect(status().isNotFound)
        assign(admin, "not-a-uuid", body).andExpect(status().isBadRequest)
        assign(trainer, member.id.toString(), body).andExpect(status().isForbidden)
        assign(member, member.id.toString(), body).andExpect(status().isForbidden)

        assertEquals(null, trainerOf(member.id))
        assertEquals(null, trainerOf(foreignMember.id))
    }

    @Test
    fun `the body is strict`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val trainer = seedUser(gym, "TRAINER")
        val member = seedUser(gym, "MEMBER")

        listOf(
            "{}",
            """{"trainer":"${trainer.id}"}""",
            """{"trainerId":"${trainer.id}","membershipValidUntil":"2030-01-01"}""",
            """{"trainerId":"not-a-uuid"}""",
            """{"trainerId":7}""",
            "[]",
            "",
        ).forEach { body ->
            assign(admin, member.id.toString(), body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }

        assertEquals(null, trainerOf(member.id))
    }

    // ---- PUT /members/{id}/membership

    @Test
    fun `an admin sets the membership end and the member's cached principal is dropped`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER", validUntil = LocalDate.now().minusDays(3))
        val renewed = LocalDate.now().plusMonths(1)

        setMembership(admin, member.id.toString(), """{"validUntil":"$renewed"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(member.id.toString()))
            .andExpect(jsonPath("$.membershipValidUntil").value(renewed.toString()))

        assertEquals(renewed, validUntilOf(member.id))
        assertEquals(1, changesOf(member.id))
    }

    @Test
    fun `a past date is accepted so an admin can expire a membership on purpose`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")
        val yesterday = LocalDate.now().minusDays(1)

        setMembership(admin, member.id.toString(), """{"validUntil":"$yesterday"}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.membershipValidUntil").value(yesterday.toString()))

        assertEquals(yesterday, validUntilOf(member.id))
    }

    @Test
    fun `the membership end must be a plausible date and the body is strict`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")
        val before = validUntilOf(member.id)

        listOf(
            "{}",
            """{"validUntil":null}""",
            """{"validUntil":"tomorrow"}""",
            """{"validUntil":"2030-13-40"}""",
            """{"validUntil":"+999999999-12-31"}""",
            """{"validUntil":"1999-12-31"}""",
            """{"validUntil":"2101-01-01"}""",
            """{"validUntil":"2030-01-01","trainerId":null}""",
            """{"validUntil":20300101}""",
            "[]",
            "",
        ).forEach { body ->
            setMembership(admin, member.id.toString(), body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }

        assertEquals(before, validUntilOf(member.id))
        assertEquals(0, changesOf(member.id))
    }

    @Test
    fun `the membership of a trainer, an admin or another gym's member is not found and non admins are refused`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val trainer = seedUser(gym, "TRAINER")
        val member = seedUser(gym, "MEMBER")
        val foreign = seedUser(seedGym(), "MEMBER")
        val body = """{"validUntil":"2030-01-01"}"""

        setMembership(admin, foreign.id.toString(), body).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        setMembership(admin, trainer.id.toString(), body).andExpect(status().isNotFound)
        setMembership(admin, admin.id.toString(), body).andExpect(status().isNotFound)
        setMembership(admin, UUID.randomUUID().toString(), body).andExpect(status().isNotFound)
        setMembership(trainer, member.id.toString(), body).andExpect(status().isForbidden)
        setMembership(member, member.id.toString(), body).andExpect(status().isForbidden)

        assertTrue(validUntilOf(foreign.id) != LocalDate.parse("2030-01-01"))
        assertTrue(validUntilOf(member.id) != LocalDate.parse("2030-01-01"))
        assertEquals(0, changesOf(member.id))
    }
}
