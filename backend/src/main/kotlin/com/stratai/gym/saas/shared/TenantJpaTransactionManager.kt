package com.stratai.gym.saas.shared

import jakarta.persistence.EntityManagerFactory
import jakarta.persistence.EntityTransaction
import java.sql.Connection
import org.hibernate.Session
import org.hibernate.jdbc.Work
import org.springframework.orm.jpa.EntityManagerHolder
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * The single place that tells Postgres which tenant a transaction belongs to (design D3).
 *
 * Right after a transaction begins it issues `set_config('app.gym_id' | 'app.role', ..., true)`.
 * The `true` makes the settings transaction-local (equivalent to `SET LOCAL`), so they vanish on
 * commit or rollback and can never leak to the next user of a pooled connection. Without a bound
 * [TenantContext] nothing is set and row level security fails closed.
 *
 * Joined transactions (REQUIRED inside an existing one) never reach [doBegin], so the context of
 * the outermost transaction wins. Nothing else in the codebase may call `set_config`.
 */
open class TenantJpaTransactionManager(entityManagerFactory: EntityManagerFactory) :
    JpaTransactionManager(entityManagerFactory) {

    override fun doBegin(transaction: Any, definition: TransactionDefinition) {
        super.doBegin(transaction, definition)
        val context = TenantContextHolder.get() ?: return
        val holder = TransactionSynchronizationManager.getResource(obtainEntityManagerFactory()) as EntityManagerHolder
        try {
            val session: Session = holder.entityManager.unwrap(Session::class.java)
            session.doWork(Work { connection: Connection -> bind(connection, context) })
        } catch (ex: Throwable) {
            try {
                abandon(transaction, holder)
            } catch (abandonFailure: Throwable) {
                ex.addSuppressed(abandonFailure)
            }
            throw ex
        }
    }

    /** Open only so tests can inject a failing binding. */
    protected open fun bind(connection: Connection, context: TenantContext) {
        connection.prepareStatement("select set_config('app.gym_id', ?, true), set_config('app.role', ?, true)")
            .use { statement ->
                statement.setString(1, context.gymId?.value?.toString().orEmpty())
                statement.setString(2, context.role.name)
                statement.execute()
            }
    }

    /**
     * Rolls back and releases a transaction whose tenant binding failed, so nothing half-bound
     * survives. Cleanup always runs; if both steps fail the cleanup failure is attached to the
     * rollback failure, so neither is lost.
     */
    private fun abandon(transaction: Any, holder: EntityManagerHolder) {
        val jpaTransaction = holder.entityManager.transaction
        var rollbackFailure: Throwable? = null
        try {
            if (jpaTransaction.isActive) rollbackBinding(jpaTransaction)
        } catch (ex: Throwable) {
            rollbackFailure = ex
        }
        try {
            doCleanupAfterCompletion(transaction)
        } catch (cleanupFailure: Throwable) {
            if (rollbackFailure == null) throw cleanupFailure
            rollbackFailure.addSuppressed(cleanupFailure)
        }
        if (rollbackFailure != null) throw rollbackFailure
    }

    /** Open only so tests can make the rollback itself fail. */
    protected open fun rollbackBinding(transaction: EntityTransaction) {
        transaction.rollback()
    }
}
