package com.stratai.gym.saas.identity.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.training.adapter.`in`.web.MutableClock
import com.stratai.gym.saas.training.adapter.`in`.web.MutableClockConfiguration
import java.util.UUID
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * `GET /me` tells a member, up front, how long the membership runs, whether it has expired and which program they follow
 * (identity-access: Member membership expiry). The expiry is judged on the gym's calendar, like the request gate does.
 */
@Import(TestcontainersConfiguration::class, MutableClockConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class MeMembershipEndpointTest @Autowired constructor(
    private val mvc: MockMvc,
    private val clerk: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val clock: MutableClock,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    @BeforeEach
    fun resetClock() = clock.set("2027-03-01T10:00:00Z")

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private class Account(val id: UUID, val clerkId: String, val gymId: UUID)

    private fun seedGym(timezone: String = "UTC"): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', ?, date '2100-01-01') returning id",
                UUID::class.java, unique("g"), timezone,
            )
        },
    )

    private fun seedUser(gymId: UUID, role: String, membershipUntil: String? = null): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, 'ACTIVE') returning id",
                    UUID::class.java, gymId, clerkId, unique("u"), role,
                )
            },
        )
        if (membershipUntil != null) {
            asSystem { jdbc.update("insert into member_profile (user_id, gym_id, membership_valid_until) values (?, ?, date '$membershipUntil')", id, gymId) }
        }
        return Account(id, clerkId, gymId)
    }

    private fun follow(member: Account): UUID {
        val programId = UUID.randomUUID()
        asSystem {
            jdbc.update("insert into program (id, gym_id, member_id, source, name, days_per_week) values (?, ?, ?, 'TRAINER', 'Plan', 1)", programId, member.gymId, member.id)
            jdbc.update("update member_profile set active_program_id = ?, active_program_since = date '2027-01-01' where user_id = ?", programId, member.id)
        }
        return programId
    }

    private fun me(caller: Account) =
        mvc.perform(get("/me").header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(clerk.baseUrl(), subject = caller.clerkId)}"))

    @Test
    fun `a member with a running membership sees its end date and that it has not expired`() {
        val member = seedUser(seedGym(), "MEMBER", membershipUntil = "2027-06-30")

        me(member)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.membership.validUntil").value("2027-06-30"))
            .andExpect(jsonPath("$.membership.expired").value(false))
    }

    @Test
    fun `the last day of the membership is still a valid one`() {
        val member = seedUser(seedGym(), "MEMBER", membershipUntil = "2027-03-01")

        me(member).andExpect(status().isOk).andExpect(jsonPath("$.membership.expired").value(false))
    }

    @Test
    fun `the day after the membership ends it has expired, and the member can still read their profile`() {
        val member = seedUser(seedGym(), "MEMBER", membershipUntil = "2027-02-28")

        me(member)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.membership.validUntil").value("2027-02-28"))
            .andExpect(jsonPath("$.membership.expired").value(true))
    }

    @Test
    fun `expiry is judged on the calendar of the gym, not the server's`() {
        clock.set("2027-03-01T02:00:00Z")
        val lima = seedUser(seedGym("America/Lima"), "MEMBER", membershipUntil = "2027-02-28")
        val utc = seedUser(seedGym("UTC"), "MEMBER", membershipUntil = "2027-02-28")

        me(lima).andExpect(status().isOk).andExpect(jsonPath("$.membership.expired").value(false))
        me(utc).andExpect(status().isOk).andExpect(jsonPath("$.membership.expired").value(true))
    }

    @Test
    fun `a member sees the program they follow, and none when there is none`() {
        val gym = seedGym()
        val following = seedUser(gym, "MEMBER", membershipUntil = "2027-06-30")
        val programId = follow(following)
        val idle = seedUser(gym, "MEMBER", membershipUntil = "2027-06-30")

        me(following).andExpect(status().isOk).andExpect(jsonPath("$.activeProgramId").value(programId.toString()))
        me(idle).andExpect(status().isOk).andExpect(jsonPath("$.activeProgramId").doesNotExist())
    }

    @Test
    fun `staff get neither a membership nor an active program`() {
        val gym = seedGym()
        listOf("TRAINER", "GYM_ADMIN").forEach { role ->
            me(seedUser(gym, role))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.membership").doesNotExist())
                .andExpect(jsonPath("$.activeProgramId").doesNotExist())
        }
    }
}
