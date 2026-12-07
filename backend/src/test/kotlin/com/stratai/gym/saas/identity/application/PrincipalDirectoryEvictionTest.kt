package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.PrincipalSnapshot
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.GymStatusChanged
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.EnableTransactionManagement
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus
import org.springframework.transaction.support.TransactionTemplate

/** Cache eviction is tied to the commit of the change it announces, never to a transaction that may roll back. */
class PrincipalDirectoryEvictionTest {
    private val gym = SNAPSHOT.gymId!!
    private val user = SNAPSHOT.userId

    @Configuration
    @EnableTransactionManagement
    open class Config {
        val loads = java.util.concurrent.atomic.AtomicInteger()

        @Bean
        open fun loader() = PrincipalLoader { loads.incrementAndGet(); SNAPSHOT }

        @Bean
        open fun directory(loader: PrincipalLoader) = PrincipalDirectory(loader)

        @Bean
        open fun transactionManager(): PlatformTransactionManager = object : AbstractPlatformTransactionManager() {
            override fun doGetTransaction(): Any = Any()
            override fun doBegin(transaction: Any, definition: TransactionDefinition) = Unit
            override fun doCommit(status: DefaultTransactionStatus) = Unit
            override fun doRollback(status: DefaultTransactionStatus) = Unit
        }
    }

    private val context = AnnotationConfigApplicationContext(Config::class.java)
    private val directory = context.getBean(PrincipalDirectory::class.java)
    private val config = context.getBean(Config::class.java)
    private val tx = TransactionTemplate(context.getBean(PlatformTransactionManager::class.java))

    init {
        directory.resolve("sub")
    }

    @AfterTest
    fun close() = context.close()

    private fun publishInTransaction(event: Any, rollback: Boolean = false) = tx.executeWithoutResult { status ->
        context.publishEvent(event)
        directory.resolve("sub")
        assertEquals(1, config.loads.get(), "nothing is evicted while the transaction is open")
        if (rollback) status.setRollbackOnly()
    }

    @Test
    fun `an event published in a transaction evicts after commit`() {
        publishInTransaction(UserChanged(user))
        directory.resolve("sub")
        assertEquals(2, config.loads.get())
    }

    @Test
    fun `a GymStatusChanged published in a transaction evicts after commit`() {
        publishInTransaction(GymStatusChanged(gym))
        directory.resolve("sub")
        assertEquals(2, config.loads.get())
    }

    @Test
    fun `a rolled back transaction evicts nothing`() {
        publishInTransaction(UserChanged(user), rollback = true)
        directory.resolve("sub")
        assertEquals(1, config.loads.get())
    }

    @Test
    fun `an event published outside a transaction still evicts at once`() {
        context.publishEvent(UserChanged(user))
        directory.resolve("sub")
        assertEquals(2, config.loads.get())
    }

    private companion object {
        val SNAPSHOT = PrincipalSnapshot(UserId(UUID.randomUUID()), GymId(UUID.randomUUID()), Role.MEMBER, UserStatus.ACTIVE, false, null, null)
    }
}
