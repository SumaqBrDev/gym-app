package com.stratai.gym.saas.identity.adapter.out.persistence

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.AppUserRepository
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate

@Import(TestcontainersConfiguration::class)
@SpringBootTest
class JdbcAppUserRepositoryTest @Autowired constructor(
    private val repository: AppUserRepository,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asContext(context: TenantContext?, block: () -> T): T? =
        if (context == null) tx.execute { block() } else TenantContextHolder.with(context) { tx.execute { block() } }

    private fun uniqueName(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun seedGym(): GymId {
        val code = uniqueName("g")
        return GymId(
            checkNotNull(
                asContext(system) {
                    jdbc.queryForObject(
                        "insert into gym (code, name, language, timezone, valid_until) " +
                            "values (?, ?, 'pt-BR', 'America/Sao_Paulo', current_date + 30) returning id",
                        UUID::class.java,
                        code,
                        code,
                    )
                },
            ),
        )
    }

    private fun seedUser(gym: GymId?, role: String, clerk: String, status: String = "ACTIVE", mustChange: Boolean = false) {
        asContext(system) {
            jdbc.update(
                "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status, must_change_password) " +
                    "values (?, ?, ?, 'Display Name', ?, ?, ?)",
                gym?.value,
                clerk,
                uniqueName("u"),
                role,
                status,
                mustChange,
            )
        }
    }

    @Test
    fun `platform role finds a gym member by clerk user id with every mapped field`() {
        val gym = seedGym()
        val clerk = uniqueName("user_")
        seedUser(gym, "MEMBER", clerk, status = "DISABLED", mustChange = true)

        val user = assertNotNull(asContext(system) { repository.findByClerkUserId(clerk) })

        assertEquals(gym, user.gymId)
        assertEquals(Role.MEMBER, user.role)
        assertEquals(UserStatus.DISABLED, user.status)
        assertEquals(clerk, user.clerkUserId)
        assertEquals("Display Name", user.displayName)
        assertEquals(true, user.mustChangePassword)
    }

    @Test
    fun `superadmin maps to a null gym`() {
        val clerk = uniqueName("user_")
        seedUser(null, "SUPERADMIN", clerk)

        val user = assertNotNull(asContext(system) { repository.findByClerkUserId(clerk) })

        assertNull(user.gymId)
        assertEquals(Role.SUPERADMIN, user.role)
        assertEquals(false, user.mustChangePassword)
    }

    @Test
    fun `calling the repository outside a transaction fails loudly instead of seeing zero rows`() {
        assertFailsWith<IllegalTransactionStateException> { repository.findByClerkUserId("user_any") }
    }

    @Test
    fun `renaming returns the stored row, keeps the version and touches nothing outside the given gym`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val clerk = uniqueName("user_")
        seedUser(gymA, "TRAINER", clerk)
        val before = assertNotNull(asContext(system) { repository.findByClerkUserId(clerk) })

        val wrongGym = asContext(system) { repository.updateDisplayName(before.id, gymB, "Hijacked") }
        val renamed = asContext(system) { repository.updateDisplayName(before.id, gymA, "New Name") }

        assertNull(wrongGym)
        assertEquals("New Name", renamed?.user?.displayName)
        assertEquals(before.version, renamed?.user?.version)
        assertEquals("New Name", asContext(system) { repository.findById(before.id) }?.displayName)
    }

    @Test
    fun `unknown clerk user id yields nothing`() {
        assertNull(asContext(system) { repository.findByClerkUserId("user_missing") })
    }

    @Test
    fun `a gym scoped context cannot resolve a user of another gym and no context resolves nothing`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val clerk = uniqueName("user_")
        seedUser(gymA, "TRAINER", clerk)
        val contextB = TenantContext(gymB, UserId(UUID.randomUUID()), Role.MEMBER)
        val contextA = TenantContext(gymA, UserId(UUID.randomUUID()), Role.MEMBER)

        assertNull(asContext(contextB) { repository.findByClerkUserId(clerk) })
        assertNull(asContext(null) { repository.findByClerkUserId(clerk) })
        assertEquals(Role.TRAINER, asContext(contextA) { repository.findByClerkUserId(clerk) }?.role)
    }
}
