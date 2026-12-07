package com.stratai.gym.saas.shared

import com.stratai.gym.saas.TestcontainersConfiguration
import jakarta.persistence.EntityManagerFactory
import jakarta.persistence.EntityTransaction
import java.sql.Connection
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate

/** Wiring and failure-path behaviour of the tenant transaction manager. */
@Import(TestcontainersConfiguration::class, TenantTransactionManagerTest.Customizing::class)
@SpringBootTest
class TenantTransactionManagerTest @Autowired constructor(
    private val manager: PlatformTransactionManager,
    private val emf: EntityManagerFactory,
    private val jdbc: JdbcTemplate,
) {

    @TestConfiguration(proxyBeanMethods = false)
    class Customizing {
        @Bean
        fun timeoutCustomizer(): TransactionManagerCustomizer<JpaTransactionManager> =
            TransactionManagerCustomizer { it.defaultTimeout = CUSTOM_TIMEOUT_SECONDS }
    }

    /** Fails the tenant binding with an [Error], which a `RuntimeException` handler would miss. */
    private class ExplodingBinding(emf: EntityManagerFactory) : TenantJpaTransactionManager(emf) {
        override fun bind(connection: Connection, context: TenantContext): Unit = throw NotImplementedError("boom")
    }

    /** Fails the binding and then the rollback, recording whether cleanup still ran. */
    private class ExplodingRollback(emf: EntityManagerFactory) : TenantJpaTransactionManager(emf) {
        var cleanedUp = false

        override fun bind(connection: Connection, context: TenantContext): Unit = throw NotImplementedError("boom")

        /** Releases the connection for real, so the pool stays usable, then reports a failure. */
        override fun rollbackBinding(transaction: EntityTransaction) {
            super.rollbackBinding(transaction)
            throw IllegalStateException("rollback failed")
        }

        override fun doCleanupAfterCompletion(transaction: Any) {
            cleanedUp = true
            super.doCleanupAfterCompletion(transaction)
        }
    }

    private val member = TenantContext(GymId(java.util.UUID.randomUUID()), UserId(java.util.UUID.randomUUID()), Role.MEMBER)

    @Test
    fun `boot transaction manager customizers are applied to the tenant transaction manager`() {
        assertEquals(CUSTOM_TIMEOUT_SECONDS, (manager as TenantJpaTransactionManager).defaultTimeout)
    }

    @Test
    fun `an Error while binding the tenant abandons the transaction and releases its resources`() {
        val exploding = TransactionTemplate(ExplodingBinding(emf))

        assertFailsWith<NotImplementedError> {
            TenantContextHolder.with(member) { exploding.execute { } }
        }

        assertNull(TransactionSynchronizationManager.getResource(emf), "entity manager must be unbound")
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
        assertEquals(1, jdbc.queryForObject("select 1", Int::class.javaObjectType), "the single pooled connection must be usable")
    }

    @Test
    fun `a failing rollback still cleans up and the original error surfaces with the rollback failure suppressed`() {
        val manager = ExplodingRollback(emf)

        val failure = assertFailsWith<NotImplementedError> {
            TenantContextHolder.with(member) { TransactionTemplate(manager).execute { } }
        }

        assertTrue(manager.cleanedUp, "cleanup must run even when rollback throws")
        assertEquals("boom", failure.message)
        assertTrue(failure.suppressed.any { it is IllegalStateException && it.message == "rollback failed" })
        assertNull(TransactionSynchronizationManager.getResource(emf), "entity manager must be unbound")
        assertEquals(1, jdbc.queryForObject("select 1", Int::class.javaObjectType), "the single pooled connection must be usable")
    }

    /** Fails the binding, the rollback and the cleanup, so every failure must be kept. */
    private class ExplodingEverything(emf: EntityManagerFactory) : TenantJpaTransactionManager(emf) {
        override fun bind(connection: Connection, context: TenantContext): Unit = throw NotImplementedError("boom")

        override fun rollbackBinding(transaction: EntityTransaction) {
            super.rollbackBinding(transaction)
            throw IllegalStateException("rollback failed")
        }

        override fun doCleanupAfterCompletion(transaction: Any) {
            super.doCleanupAfterCompletion(transaction)
            throw IllegalArgumentException("cleanup failed")
        }
    }

    @Test
    fun `when rollback and cleanup both fail the original error keeps both failures`() {
        val failure = assertFailsWith<NotImplementedError> {
            TenantContextHolder.with(member) { TransactionTemplate(ExplodingEverything(emf)).execute { } }
        }

        assertEquals("boom", failure.message)
        val rollback = failure.suppressed.firstOrNull { it is IllegalStateException && it.message == "rollback failed" }
        assertTrue(rollback != null, "the rollback failure must be attached to the original error")
        assertTrue(
            rollback.suppressed.any { it is IllegalArgumentException && it.message == "cleanup failed" },
            "the cleanup failure must be attached to the rollback failure, not replace it",
        )
        assertEquals(1, jdbc.queryForObject("select 1", Int::class.javaObjectType), "the single pooled connection must be usable")
    }

    private companion object {
        const val CUSTOM_TIMEOUT_SECONDS = 42
    }
}
