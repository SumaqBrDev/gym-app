package com.stratai.gym.saas.tenancy.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.jayway.jsonpath.JsonPath
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.FakeIdentityProvider
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.tenancy.application.PlatformDashboardReader
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
 * `GET /platform/dashboard` through the real security chain and database (superadmin-dashboard). The database is
 * shared with other tests, so a metric is asserted as the change a test's own data makes to it, and a list through the
 * entries of the gyms the test created.
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@AutoConfigureMockMvc
@SpringBootTest
class PlatformDashboardEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val reader: PlatformDashboardReader,
    @Suppress("unused") private val clerk: FakeIdentityProvider,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private class Account(val id: UUID, val clerkId: String, val username: String)

    /** A global media row: a gym logo is a foreign key, so it must exist. */
    private fun seedLogo(): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into media_object (storage_key, purpose, content_type, size_bytes, status) values (?, 'GYM_LOGO', 'image/png', 3, 'READY') returning id",
                UUID::class.java, "dashboard-test/${UUID.randomUUID()}",
            )
        },
    )

    private fun seedGym(
        timezone: String = "UTC",
        validUntil: LocalDate = LocalDate.now().plusDays(60),
        status: String = "ACTIVE",
        name: String = "Seed",
        logo: UUID? = null,
    ): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into gym (code, name, language, timezone, status, valid_until, logo_media_id) values (?, ?, 'en', ?, ?, ?, ?) returning id",
                UUID::class.java, unique("g"), name, timezone, status, validUntil, logo,
            )
        },
    )

    private fun seedUser(gymId: UUID?, role: String, status: String = "ACTIVE"): Account {
        val clerkId = unique("user_")
        val username = unique("u")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Secret Name', ?, ?) returning id",
                    UUID::class.java, gymId, clerkId, username, role, status,
                )
            },
        )
        return Account(id, clerkId, username)
    }

    private val superadmin by lazy { seedUser(null, "SUPERADMIN") }

    private fun bearer(account: Account) = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = account.clerkId)}"

    private fun dashboardBody(caller: Account = superadmin): String =
        mvc.perform(get("/platform/dashboard").header(HttpHeaders.AUTHORIZATION, bearer(caller))).andExpect(status().isOk).andReturn().response.contentAsString

    private fun number(body: String, path: String): Int = JsonPath.read(body, path)

    private fun expiringEntry(body: String, gymId: UUID): Map<String, Any?>? =
        JsonPath.read<List<Map<String, Any?>>>(body, "$.expiringSoon").firstOrNull { it["gymId"] == gymId.toString() }

    private fun today(timezone: String) = LocalDate.now(ZoneId.of(timezone))

    // ---- authorization

    @Test
    fun `a gym admin is forbidden`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")

        mvc.perform(get("/platform/dashboard").header(HttpHeaders.AUTHORIZATION, bearer(admin)))
            .andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
    }

    @Test
    fun `a request without a token is unauthenticated`() {
        mvc.perform(get("/platform/dashboard")).andExpect(status().isUnauthorized)
    }

    @Test
    fun `a superadmin who must still change the password is refused`() {
        val pending = seedUser(null, "SUPERADMIN")
        asSystem { jdbc.update("update app_user set must_change_password = true where id = ?", pending.id) }

        mvc.perform(get("/platform/dashboard").header(HttpHeaders.AUTHORIZATION, bearer(pending)))
            .andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"))
    }

    // ---- gym counts

    @Test
    fun `the counters follow status and validity`() {
        val before = dashboardBody()
        repeat(7) { seedGym() }
        seedGym(status = "INACTIVE")
        seedGym(validUntil = today("UTC").minusDays(1))
        seedGym(validUntil = today("UTC").plusDays(5))

        val after = dashboardBody()

        assertEquals(10, number(after, "$.gyms.total") - number(before, "$.gyms.total"))
        assertEquals(8, number(after, "$.gyms.active") - number(before, "$.gyms.active"))
        assertEquals(1, number(after, "$.gyms.inactive") - number(before, "$.gyms.inactive"))
        assertEquals(1, number(after, "$.gyms.expired") - number(before, "$.gyms.expired"))
        assertEquals(1, number(after, "$.gyms.expiringSoon") - number(before, "$.gyms.expiringSoon"))
    }

    @Test
    fun `an inactive gym counts as inactive whatever its validity and never as expired or expiring`() {
        val before = dashboardBody()
        val expiringButInactive = seedGym(status = "INACTIVE", validUntil = today("UTC").plusDays(3))
        seedGym(status = "INACTIVE", validUntil = today("UTC").minusDays(30))

        val after = dashboardBody()

        assertEquals(2, number(after, "$.gyms.inactive") - number(before, "$.gyms.inactive"))
        assertEquals(0, number(after, "$.gyms.expired") - number(before, "$.gyms.expired"))
        assertEquals(0, number(after, "$.gyms.expiringSoon") - number(before, "$.gyms.expiringSoon"))
        assertNull(expiringEntry(after, expiringButInactive))
    }

    @Test
    fun `an empty platform reports zero everywhere and an empty list`() {
        // Everything is deleted inside one transaction that is rolled back, so the data of other tests survives.
        val empty = TenantContextHolder.with(system) {
            tx.execute { status ->
                jdbc.update("delete from member_profile")
                jdbc.update("delete from idempotency_key")
                jdbc.update("delete from app_user")
                jdbc.update("delete from gym")
                reader.read(Instant.now()).also { status.setRollbackOnly() }
            }
        }

        assertEquals(0, empty?.gyms?.total)
        assertEquals(0, empty?.gyms?.active)
        assertEquals(0, empty?.gyms?.inactive)
        assertEquals(0, empty?.gyms?.expired)
        assertEquals(0, empty?.gyms?.expiringSoon)
        assertEquals(0, empty?.users?.members)
        assertEquals(emptyList(), empty?.membersByGym)
        assertEquals(emptyList(), empty?.expiringSoon)
    }

    // ---- expiring soon

    @Test
    fun `day 0 and day 15 are expiring soon, day 16 is not and an expired gym is not listed`() {
        val tz = "America/Sao_Paulo"
        val day0 = seedGym(tz, today(tz))
        val day15 = seedGym(tz, today(tz).plusDays(15))
        val day16 = seedGym(tz, today(tz).plusDays(16))
        val yesterday = seedGym(tz, today(tz).minusDays(1))

        val body = dashboardBody()

        assertEquals(0, expiringEntry(body, day0)?.get("daysLeft"))
        assertEquals(15, expiringEntry(body, day15)?.get("daysLeft"))
        assertNull(expiringEntry(body, day16))
        assertNull(expiringEntry(body, yesterday))
    }

    @Test
    fun `each gym is judged in its own timezone`() {
        val west = "Pacific/Pago_Pago"
        val east = "Pacific/Kiritimati"
        val westToday = today(west)
        val eastToday = today(east)
        val gap = ChronoUnit.DAYS.between(westToday, eastToday).toInt()
        val before = dashboardBody()
        // One validity date, the western gym's today: the western gym expires today, the eastern one is already a day or two past it.
        val westGym = seedGym(west, westToday)
        val eastGym = seedGym(east, westToday)
        // One validity date, the eastern gym's today: still ahead in the west by the gap.
        val westAhead = seedGym(west, eastToday)

        val after = dashboardBody()

        assertEquals(0, expiringEntry(after, westGym)?.get("daysLeft"))
        assertNull(expiringEntry(after, eastGym))
        assertEquals(gap, expiringEntry(after, westAhead)?.get("daysLeft"))
        assertEquals(1, number(after, "$.gyms.expired") - number(before, "$.gyms.expired"), "only the eastern gym is past its validity")
    }

    @Test
    fun `the list is ordered by validity and shows the logo, the days left and the admin logins but no one else`() {
        val logo = seedLogo()
        val later = seedGym(validUntil = today("UTC").plusDays(12), name = "Later")
        val sooner = seedGym(validUntil = today("UTC").plusDays(4), name = "Sooner", logo = logo)
        val admin1 = seedUser(sooner, "GYM_ADMIN")
        val admin2 = seedUser(sooner, "GYM_ADMIN")
        val trainer = seedUser(sooner, "TRAINER")
        val member = seedUser(sooner, "MEMBER")

        val body = dashboardBody()

        val ids = JsonPath.read<List<Map<String, Any?>>>(body, "$.expiringSoon").map { it["gymId"] }.filter { it == sooner.toString() || it == later.toString() }
        assertEquals(listOf(sooner.toString(), later.toString()), ids)
        val entry = checkNotNull(expiringEntry(body, sooner))
        assertEquals("Sooner", entry["name"])
        assertEquals(logo.toString(), entry["logoMediaId"])
        assertEquals(4, entry["daysLeft"])
        assertEquals(listOf(admin1.username, admin2.username).sorted(), entry["adminUsernames"])
        assertFalse(body.contains(trainer.username) || body.contains(member.username) || body.contains("Secret Name"), "no trainer or member data")
    }

    // ---- users

    @Test
    fun `accounts are counted by role and members by gym without exposing any member`() {
        val before = dashboardBody()
        val gym = seedGym()
        val other = seedGym()
        seedUser(gym, "GYM_ADMIN")
        seedUser(gym, "TRAINER")
        val members = List(3) { seedUser(gym, "MEMBER") }
        seedUser(gym, "MEMBER", status = "DISABLED")
        seedUser(gym, "MEMBER", status = "PENDING")
        seedUser(other, "MEMBER")

        val after = dashboardBody()

        assertEquals(1, number(after, "$.users.gymAdmins") - number(before, "$.users.gymAdmins"))
        assertEquals(1, number(after, "$.users.trainers") - number(before, "$.users.trainers"))
        assertEquals(4, number(after, "$.users.members") - number(before, "$.users.members"))
        val perGym = JsonPath.read<List<Map<String, Any?>>>(after, "$.membersByGym").associate { it["gymId"] to it["members"] }
        assertEquals(3, perGym[gym.toString()])
        assertEquals(1, perGym[other.toString()])
        assertFalse(members.any { after.contains(it.username) } || after.contains("Secret Name"), "no member data")
    }

    @Test
    fun `a gym without members is listed with zero`() {
        val gym = seedGym()

        val perGym = JsonPath.read<List<Map<String, Any?>>>(dashboardBody(), "$.membersByGym").associate { it["gymId"] to it["members"] }

        assertEquals(0, perGym[gym.toString()])
    }
}
