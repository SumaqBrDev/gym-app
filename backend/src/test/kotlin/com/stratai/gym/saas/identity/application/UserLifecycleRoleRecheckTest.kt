package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserDetail
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.lang.reflect.Proxy
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.springframework.context.ApplicationEventPublisher
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate

/**
 * The role is read twice: with the user's detail, then again on the locked row. Whatever the locked row says is what
 * the decision is made on, so a user who stopped being a manageable one meanwhile is refused and nothing is written.
 */
class UserLifecycleRoleRecheckTest {
    private val gym = GymId(UUID.randomUUID())
    private val admin = TenantContext(gym, UserId(UUID.randomUUID()), Role.GYM_ADMIN)
    private val target = UserId(UUID.randomUUID())
    private val calls = mutableListOf<String>()

    private fun user(role: Role) = AppUser(target, gym, "user_x", "u", "U", role, UserStatus.ACTIVE, false, 3)

    /** A repository that shows a MEMBER on the first read and [lockedRole] once the row is locked; any write is recorded. */
    private fun repository(lockedRole: Role): AppUserRepository =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AppUserRepository::class.java)) { _, method, _ ->
            calls += method.name.substringBefore("-")
            when (method.name.substringBefore("-")) {
                "findDetail" -> UserDetail(user(Role.MEMBER), null, null)
                "findByIdForUpdate" -> user(lockedRole)
                else -> error("unexpected call ${method.name}")
            }
        } as AppUserRepository

    private fun useCase(lockedRole: Role) = UserLifecycleUseCase(
        repository(lockedRole),
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IdentityProvider::class.java)) { _, method, _ -> error("unexpected ${method.name}") } as IdentityProvider,
        ApplicationEventPublisher { calls += "publish" },
        TransactionTemplate(object : PlatformTransactionManager {
            override fun getTransaction(definition: TransactionDefinition?): TransactionStatus = SimpleTransactionStatus()
            override fun commit(status: TransactionStatus) = Unit
            override fun rollback(status: TransactionStatus) = Unit
        }),
    )

    @Test
    fun `deactivating refuses a user whose locked row is no longer a manageable role and writes nothing`() {
        assertFailsWith<ManageUserException.NotAllowed> {
            TenantContextHolder.with(admin) { useCase(Role.GYM_ADMIN).deactivate(target) }
        }

        assertEquals(listOf("findDetail", "findByIdForUpdate"), calls)
    }

    @Test
    fun `deleting refuses a user whose locked row is no longer a member and writes nothing`() {
        assertFailsWith<ManageUserException.NotAllowed> {
            TenantContextHolder.with(admin) { useCase(Role.TRAINER).delete(target) }
        }

        assertEquals(listOf("findDetail", "findByIdForUpdate"), calls)
    }
}
