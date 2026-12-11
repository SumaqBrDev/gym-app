package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.UserOrigin
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.time.Duration
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/** What one purge run did: [purged] rows removed locally, of which [orphaned] could not be removed in the identity provider. */
data class PurgeReport(val purged: Int = 0, val orphaned: Int = 0, val failed: Int = 0)

/**
 * Removes the self-registrations that stayed AWAITING_APPROVAL for longer than [expiry] (member-self-registration:
 * Pending request purge; design D14). REJECTED rows are never purged: they keep reserving their username until an
 * admin deletes them. Runs as `SYSTEM`, at most [batchSize] requests per run.
 *
 * Each request is handled in its own transaction: the row is locked, re-checked (an admin may have approved, rejected
 * or deleted it since the list was read) and deleted locally; the idempotency key goes with it by cascade. Only then
 * does Clerk delete the account, outside any transaction. Deleting locally first fails closed: an approval can no
 * longer happen, and a Clerk account left behind (logged under `identity.registration.purge.orphan`, ids only) has no
 * local user, so it cannot pass the gate. A Clerk account that is already gone counts as done.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PurgeRegistrationsUseCase(
    private val users: AppUserRepository,
    private val identity: IdentityProvider,
    private val events: ApplicationEventPublisher,
    private val tx: TransactionTemplate,
    @Value("\${identity.registration.purge.expiry:P14D}") private val expiry: Duration,
    @Value("\${identity.registration.purge.batch-size:50}") private val batchSize: Int,
) {
    fun purge(): PurgeReport {
        val expired = asSystem { users.findExpiredRegistrationIds(expiry, batchSize) }.orEmpty()
        var report = PurgeReport()
        for (id in expired) {
            report = try {
                when (val outcome = purgeOne(id)) {
                    null -> report
                    else -> report.copy(purged = report.purged + 1, orphaned = report.orphaned + if (outcome) 0 else 1)
                }
            } catch (e: RuntimeException) {
                logger.warn("Could not purge registration {}: {}", id, e.javaClass.simpleName)
                report.copy(failed = report.failed + 1)
            }
        }
        return report
    }

    /** Null when the request is no longer a pending one; otherwise whether the Clerk account was removed too. */
    private fun purgeOne(id: UserId): Boolean? {
        val removed = asSystem { deleteLocally(id) } ?: return null
        val providerUserId = removed.clerkUserId ?: return true
        return try {
            identity.deleteUser(providerUserId)
            true
        } catch (e: RuntimeException) {
            // Any failure after the local delete leaves the same orphan, not just an unreachable provider; the class only, never the message.
            logger.error("identity.registration.purge.orphan: the local request {} was removed but its identity provider account was not: {}", id, e.javaClass.simpleName)
            false
        }
    }

    /** The row removed (the Clerk id it held, if any), or null when there was nothing to purge. */
    private fun deleteLocally(id: UserId): Removed? {
        val user = users.findByIdForUpdate(id) ?: return null
        if (user.status != UserStatus.AWAITING_APPROVAL || user.origin != UserOrigin.SELF) return null
        if (!users.delete(id, user.version)) return null
        events.publishEvent(UserChanged(id))
        return Removed(user.clerkUserId)
    }

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(SYSTEM_CONTEXT) { tx.execute { block() } }

    private data class Removed(val clerkUserId: String?)

    private companion object {
        val logger = LoggerFactory.getLogger(PurgeRegistrationsUseCase::class.java)
    }
}
