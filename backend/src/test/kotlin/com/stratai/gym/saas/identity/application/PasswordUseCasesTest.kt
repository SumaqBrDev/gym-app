package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/** account-provisioning: Password regeneration, Forced password change, Generated password; design D9. */
@Import(TestcontainersConfiguration::class, PasswordUseCasesTest.Fakes::class)
@SpringBootTest
class PasswordUseCasesTest @Autowired constructor(
    private val reset: ResetPasswordUseCase,
    private val change: ChangeOwnPasswordUseCase,
    private val clerk: FakeIdentityProvider,
    private val events: PasswordUseCasesTest.Events,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @TestConfiguration(proxyBeanMethods = false)
    class Fakes {
        @Bean
        @Primary
        fun fakeIdentityProvider() = FakeIdentityProvider()

        @Bean
        fun events() = Events()
    }

    class Events {
        val users = CopyOnWriteArrayList<UserId>()

        @EventListener
        fun on(event: UserChanged) {
            users += event.userId
        }
    }

    private companion object {
        const val CURRENT = "the-current-password"
    }

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    @AfterTest
    fun cleanUp() {
        clerk.reset()
        events.users.clear()
    }

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun seedGym(): GymId = GymId(
        checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, valid_until) " +
                        "values (?, ?, 'en', 'UTC', current_date + 30) returning id",
                    UUID::class.java, unique("g"), "Gym",
                )
            },
        ),
    )

    private class Seeded(val id: UserId, val gym: GymId, val role: Role, val clerkId: String)

    private fun seedUser(gym: GymId, role: Role, status: String = "ACTIVE", mustChange: Boolean = false): Seeded {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status, must_change_password) " +
                        "values (?, ?, ?, 'Ana', ?, ?, ?) returning id",
                    UUID::class.java, gym.value, clerkId.takeIf { status != "PENDING" }, unique("u"), role.name, status, mustChange,
                )
            },
        )
        return Seeded(UserId(id), gym, role, clerkId)
    }

    private fun <T> actingAs(caller: Seeded, block: () -> T): T =
        TenantContextHolder.with(TenantContext(caller.gym, caller.id, caller.role), block)

    private fun mustChange(user: Seeded): Boolean = checkNotNull(
        asSystem { jdbc.queryForObject("select must_change_password from app_user where id = ?", Boolean::class.java, user.id.value) },
    )

    @Test
    fun `an admin regenerates a member's password, which is set in Clerk, shown once and forces a change`() {
        val gym = seedGym()
        val admin = seedUser(gym, Role.GYM_ADMIN)
        val member = seedUser(gym, Role.MEMBER, mustChange = false)

        val result = actingAs(admin) { reset.resetPassword(member.id) }

        assertEquals(16, result.newPassword.length)
        assertEquals(listOf(member.clerkId to result.newPassword), clerk.updates.toList())
        assertTrue(mustChange(member))
        assertTrue(result.user.mustChangePassword)
        assertTrue(member.id in events.users, "UserChanged must be published when the flag changes")
        val row = checkNotNull(asSystem { jdbc.queryForMap("select * from app_user where id = ?", member.id.value) })
        assertFalse(row.values.any { it.toString().contains(result.newPassword) }, "the password must not be stored")
    }

    @Test
    fun `no event is published when the flag was already set`() {
        val gym = seedGym()
        val admin = seedUser(gym, Role.GYM_ADMIN)
        val member = seedUser(gym, Role.TRAINER, mustChange = true)

        actingAs(admin) { reset.resetPassword(member.id) }

        assertTrue(member.id !in events.users)
        assertEquals(1, clerk.updates.size)
    }

    @Test
    fun `a breached regenerated password is replaced by a new one and exhausted attempts fail`() {
        val gym = seedGym()
        val admin = seedUser(gym, Role.GYM_ADMIN)
        val member = seedUser(gym, Role.MEMBER)
        clerk.updateScript += UpdatePasswordResult.Rejected

        val result = actingAs(admin) { reset.resetPassword(member.id) }

        assertEquals(2, clerk.updates.size)
        assertNotEquals(clerk.updates[0].second, clerk.updates[1].second)
        assertEquals(clerk.updates[1].second, result.newPassword)

        clerk.reset()
        repeat(3) { clerk.updateScript += UpdatePasswordResult.Rejected }
        assertFailsWith<PasswordException.Unavailable> { actingAs(admin) { reset.resetPassword(member.id) } }
        assertEquals(3, clerk.updates.size)
    }

    @Test
    fun `a Clerk outage fails the reset but the user is already forced to change the password`() {
        val gym = seedGym()
        val admin = seedUser(gym, Role.GYM_ADMIN)
        val member = seedUser(gym, Role.MEMBER)
        clerk.down = true

        assertFailsWith<PasswordException.Unavailable> { actingAs(admin) { reset.resetPassword(member.id) } }

        assertTrue(mustChange(member), "fail safe: the flag is set before Clerk is asked")
    }

    @Test
    fun `an admin cannot reset a user of another gym, who is simply not found`() {
        val admin = seedUser(seedGym(), Role.GYM_ADMIN)
        val foreign = seedUser(seedGym(), Role.MEMBER)

        assertFailsWith<PasswordException.UserNotFound> { actingAs(admin) { reset.resetPassword(foreign.id) } }
        assertFailsWith<PasswordException.UserNotFound> { actingAs(admin) { reset.resetPassword(UserId(UUID.randomUUID())) } }

        assertTrue(clerk.updates.isEmpty())
        assertFalse(mustChange(foreign))
    }

    @Test
    fun `only a gym admin may reset, and never another admin or a platform user`() {
        val gym = seedGym()
        val admin = seedUser(gym, Role.GYM_ADMIN)
        val otherAdmin = seedUser(gym, Role.GYM_ADMIN)
        val member = seedUser(gym, Role.MEMBER)
        val trainer = seedUser(gym, Role.TRAINER)

        assertFailsWith<PasswordException.NotAllowed> { actingAs(admin) { reset.resetPassword(otherAdmin.id) } }
        assertFailsWith<PasswordException.NotAllowed> { actingAs(trainer) { reset.resetPassword(member.id) } }
        assertFailsWith<PasswordException.NotAllowed> { actingAs(member) { reset.resetPassword(trainer.id) } }
        assertFailsWith<PasswordException.NotAllowed> {
            TenantContextHolder.with(TenantContext(null, UserId(UUID.randomUUID()), Role.SUPERADMIN)) { reset.resetPassword(member.id) }
        }

        assertTrue(clerk.updates.isEmpty())
        assertFalse(mustChange(otherAdmin))
    }

    @Test
    fun `a user without a Clerk account has nothing to reset`() {
        val gym = seedGym()
        val admin = seedUser(gym, Role.GYM_ADMIN)
        val pending = seedUser(gym, Role.MEMBER, status = "PENDING")

        assertFailsWith<PasswordException.AccountNotActive> { actingAs(admin) { reset.resetPassword(pending.id) } }

        assertTrue(clerk.updates.isEmpty())
    }

    @Test
    fun `a user sets their own password and the change flag is cleared`() {
        val member = seedUser(seedGym(), Role.MEMBER, mustChange = true)

        actingAs(member) { change.changePassword(CURRENT, "a-compliant-password") }

        assertEquals(listOf(member.clerkId to "a-compliant-password"), clerk.updates.toList())
        assertFalse(mustChange(member))
        assertTrue(member.id in events.users, "UserChanged must be published when the flag is cleared")
    }

    @Test
    fun `a voluntary change by a user who owed none publishes no event`() {
        val member = seedUser(seedGym(), Role.MEMBER, mustChange = false)

        actingAs(member) { change.changePassword(CURRENT, "a-compliant-password") }

        assertEquals(1, clerk.updates.size)
        assertTrue(member.id !in events.users)
    }

    @Test
    fun `a short password is rejected locally and the flag stays`() {
        val member = seedUser(seedGym(), Role.MEMBER, mustChange = true)

        assertFailsWith<PasswordException.PasswordRejected> { actingAs(member) { change.changePassword(CURRENT, "short") } }

        assertTrue(clerk.updates.isEmpty())
        assertTrue(mustChange(member))
    }

    @Test
    fun `a password Clerk rejects keeps the flag and an outage is retryable`() {
        val member = seedUser(seedGym(), Role.MEMBER, mustChange = true)
        clerk.updateScript += UpdatePasswordResult.Rejected

        assertFailsWith<PasswordException.PasswordRejected> { actingAs(member) { change.changePassword(CURRENT, "a-breached-password") } }
        assertTrue(mustChange(member))

        clerk.down = true
        assertFailsWith<PasswordException.Unavailable> { actingAs(member) { change.changePassword(CURRENT, "a-compliant-password") } }
        assertTrue(mustChange(member))
    }

    @Test
    fun `the current password is verified before the new one is set, and a wrong one changes nothing`() {
        val member = seedUser(seedGym(), Role.MEMBER, mustChange = true)
        clerk.currentPassword = CURRENT

        assertFailsWith<PasswordException.CurrentPasswordInvalid> {
            actingAs(member) { change.changePassword("not-the-current-one", "a-compliant-password") }
        }
        assertTrue(clerk.updates.isEmpty(), "the new password must not reach Clerk")
        assertTrue(mustChange(member))

        actingAs(member) { change.changePassword(CURRENT, "a-compliant-password") }
        assertEquals(listOf(member.clerkId to "not-the-current-one", member.clerkId to CURRENT), clerk.verifications.toList())
        assertEquals(listOf(member.clerkId to "a-compliant-password"), clerk.updates.toList())
        assertFalse(mustChange(member))
    }

    @Test
    fun `a Clerk outage while verifying the current password is retryable and sets nothing`() {
        val member = seedUser(seedGym(), Role.MEMBER, mustChange = true)
        clerk.down = true

        assertFailsWith<PasswordException.Unavailable> { actingAs(member) { change.changePassword(CURRENT, "a-compliant-password") } }

        assertTrue(mustChange(member))
    }

    @Test
    fun `passwords longer than 128 characters or an empty current password are invalid and never reach Clerk`() {
        val member = seedUser(seedGym(), Role.MEMBER, mustChange = true)
        val tooLong = "x".repeat(129)

        assertFailsWith<ProvisioningException.Invalid> { actingAs(member) { change.changePassword(CURRENT, tooLong) } }
        assertFailsWith<ProvisioningException.Invalid> { actingAs(member) { change.changePassword(tooLong, "a-compliant-password") } }
        assertFailsWith<ProvisioningException.Invalid> { actingAs(member) { change.changePassword("", "a-compliant-password") } }
        actingAs(member) { change.changePassword("y".repeat(128), "z".repeat(128)) }

        assertEquals(1, clerk.verifications.size)
        assertEquals(1, clerk.updates.size)
    }

    private fun version(user: Seeded): Long = checkNotNull(
        asSystem { jdbc.queryForObject("select version from app_user where id = ?", Long::class.java, user.id.value) },
    )

    @Test
    fun `an own change racing an admin reset keeps the flag set and tells the user to change again`() {
        val gym = seedGym()
        val admin = seedUser(gym, Role.GYM_ADMIN)
        val member = seedUser(gym, Role.MEMBER, mustChange = true)
        clerk.onUpdate = {
            clerk.onUpdate = null
            actingAs(admin) { reset.resetPassword(member.id) }
        }

        assertFailsWith<PasswordException.ChangeSuperseded> { actingAs(member) { change.changePassword(CURRENT, "a-compliant-password") } }

        assertTrue(mustChange(member), "the reset won: the user must change the password again")
    }

    @Test
    fun `a reset that finishes after an own change started still leaves the flag set`() {
        val gym = seedGym()
        val admin = seedUser(gym, Role.GYM_ADMIN)
        val member = seedUser(gym, Role.MEMBER, mustChange = false)
        clerk.onUpdate = {
            clerk.onUpdate = null
            actingAs(member) { change.changePassword(CURRENT, "a-compliant-password") }
        }

        actingAs(admin) { reset.resetPassword(member.id) }

        assertTrue(mustChange(member), "the admin-shown password is in force, so the user must still change it")
    }

    @Test
    fun `every reset advances the user's version even when the flag was already set`() {
        val gym = seedGym()
        val admin = seedUser(gym, Role.GYM_ADMIN)
        val member = seedUser(gym, Role.MEMBER, mustChange = true)
        val before = version(member)

        actingAs(admin) { reset.resetPassword(member.id) }

        assertTrue(version(member) > before)
    }
}
