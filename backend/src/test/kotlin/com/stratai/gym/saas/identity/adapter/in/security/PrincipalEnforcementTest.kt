package com.stratai.gym.saas.identity.adapter.`in`.security

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.GymStatusChanged
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.adapter.`in`.web.MutableClock
import com.stratai.gym.saas.training.adapter.`in`.web.MutableClockConfiguration
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * Per-request principal enforcement through the real chain and database (identity-access: Gym
 * status and expiry, Deactivated users, Member membership expiry; account-provisioning: Forced
 * password change). A request that passes the filter but matches no controller is a 404, which
 * is how these tests tell "allowed through" from "blocked".
 */
@Import(TestcontainersConfiguration::class, MutableClockConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class PrincipalEnforcementTest @Autowired constructor(
    private val mvc: MockMvc,
    private val clerk: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val events: ApplicationEventPublisher,
    private val clock: MutableClock,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    /** Today in the gym timezone from the same clock the app uses, never the DB session zone. */
    private fun gymDate(timezone: String, offsetDays: Int): LocalDate = LocalDate.now(clock.withZone(ZoneId.of(timezone))).plusDays(offsetDays.toLong())

    private fun seedGym(status: String = "ACTIVE", validUntilOffsetDays: Int = 30, timezone: String = "UTC"): UUID =
        checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, status, valid_until) " +
                        "values (?, 'Gym', 'es', ?, ?, ?) returning id",
                    UUID::class.java,
                    unique("g"),
                    timezone,
                    status,
                    gymDate(timezone, validUntilOffsetDays),
                )
            },
        )

    private fun seedUser(
        gym: UUID?,
        role: String = "TRAINER",
        status: String = "ACTIVE",
        mustChange: Boolean = false,
        membershipOffsetDays: Int? = null,
    ): Pair<String, UUID> {
        val clerkUser = unique("user_")
        val id = checkNotNull(
            asSystem {
                val userId = jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status, must_change_password) " +
                        "values (?, ?, ?, 'Ana', ?, ?, ?) returning id",
                    UUID::class.java,
                    gym,
                    clerkUser,
                    unique("u"),
                    role,
                    status,
                    mustChange,
                )
                if (membershipOffsetDays != null) {
                    jdbc.update(
                        "insert into member_profile (user_id, gym_id, membership_valid_until) values (?, ?, ?)",
                        userId,
                        gym,
                        gymDate(jdbc.queryForObject("select timezone from gym where id = ?", String::class.java, gym)!!, membershipOffsetDays),
                    )
                }
                userId
            },
        )
        return clerkUser to id
    }

    private fun call(subject: String, method: String = "GET", path: String = "/me"): ResultActions {
        val request = if (method == "GET") get(path) else post(path)
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(clerk.baseUrl(), subject = subject)}"))
    }

    private fun ResultActions.blockedWith(code: String) {
        andExpect(status().isForbidden)
        andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        andExpect(jsonPath("$.code").value(code))
    }

    @Test
    fun `a disabled user is refused with USER_DISABLED even with a valid token`() {
        val (sub) = seedUser(seedGym(), status = "DISABLED")
        call(sub).blockedWith("USER_DISABLED")
    }

    @Test
    fun `a pending user and an unmapped subject are a plain FORBIDDEN`() {
        call(seedUser(seedGym(), status = "PENDING").first).blockedWith("FORBIDDEN")
        call(unique("user_unmapped_")).blockedWith("FORBIDDEN")
    }

    @Test
    fun `an inactive gym blocks every request of its users with GYM_INACTIVE`() {
        val (sub) = seedUser(seedGym(status = "INACTIVE"))
        call(sub).blockedWith("GYM_INACTIVE")
        call(sub, "POST", "/anything").blockedWith("GYM_INACTIVE")
    }

    @Test
    fun `an expired gym blocks with GYM_EXPIRED`() {
        val (sub) = seedUser(seedGym(validUntilOffsetDays = -2))
        call(sub).blockedWith("GYM_EXPIRED")
    }

    @Test
    fun `the superadmin has no gym check`() {
        val (sub) = seedUser(null, role = "SUPERADMIN")
        call(sub).andExpect(status().isOk)
    }

    @Test
    fun `a pending password change allows only GET me and POST me password`() {
        val (sub) = seedUser(seedGym(), mustChange = true)
        call(sub).andExpect(status().isOk)
        // Past the gate and into the controller, which refuses the missing body: 400, not PASSWORD_CHANGE_REQUIRED.
        call(sub, "POST", "/me/password").andExpect(status().isBadRequest)
        call(sub, "GET", "/members").blockedWith("PASSWORD_CHANGE_REQUIRED")
        call(sub, "POST", "/me").blockedWith("PASSWORD_CHANGE_REQUIRED")
        call(sub, "GET", "/me/password").blockedWith("PASSWORD_CHANGE_REQUIRED")
    }

    @Test
    fun `an expired member reads but cannot write`() {
        val (sub) = seedUser(seedGym(), role = "MEMBER", membershipOffsetDays = -1)
        call(sub).andExpect(status().isOk)
        call(sub, "GET", "/workouts").andExpect(status().isNotFound)
        call(sub, "POST", "/workouts").blockedWith("MEMBERSHIP_EXPIRED")
    }

    @Test
    fun `a member whose membership is current can write`() {
        val (sub) = seedUser(seedGym(), role = "MEMBER", membershipOffsetDays = 0)
        call(sub, "POST", "/workouts").andExpect(status().isNotFound)
    }

    @Test
    fun `a current member in a negative-offset gym can write late in the evening`() {
        // 23:30 on 28 Feb in Sao Paulo is already 1 Mar in UTC (and in any DB session zone ahead of it).
        clock.set("2027-03-01T02:30:00Z")
        val (sub) = seedUser(seedGym(timezone = "America/Sao_Paulo"), role = "MEMBER", membershipOffsetDays = 0)
        call(sub, "POST", "/workouts").andExpect(status().isNotFound)
    }

    @Test
    fun `a deactivated gym is enforced after a GymStatusChanged event, not before`() {
        val gym = seedGym()
        val (sub) = seedUser(gym)
        call(sub).andExpect(status().isOk)

        asSystem { jdbc.update("update gym set status = 'INACTIVE' where id = ?", gym) }
        call(sub).andExpect(status().isOk)

        events.publishEvent(GymStatusChanged(GymId(gym)))
        call(sub).blockedWith("GYM_INACTIVE")
    }

    @Test
    fun `a disabled user is enforced after a UserChanged event`() {
        val (sub, id) = seedUser(seedGym())
        call(sub).andExpect(status().isOk)

        asSystem { jdbc.update("update app_user set status = 'DISABLED' where id = ?", id) }
        events.publishEvent(UserChanged(UserId(id)))

        call(sub).blockedWith("USER_DISABLED")
    }

    @Test
    fun `the tenant context is cleared after the request`() {
        val (sub) = seedUser(seedGym())
        call(sub).andExpect(status().isOk)
        assertNull(TenantContextHolder.get())
    }
}
