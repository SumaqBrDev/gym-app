package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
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

/** The platform-level context jobs run in; bound before a transaction begins, because that is when it is read. */
internal val SYSTEM_CONTEXT = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

/** What one reconciler run did. [skipped] users were taken over by a live request while the run looked at them. */
data class ReconcileReport(
    val linked: Int = 0,
    val removed: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    /** The identity provider was unreachable, so the rest of the batch was left for the next run. */
    val stoppedEarly: Boolean = false,
)

/**
 * Settles users stranded in PENDING or FAILED (design D8): a crash, a lost failure mark or a Clerk outage left them
 * between the local row and the Clerk user. For each user untouched for [staleAfter]:
 *
 * - Clerk holds a user tagged with the local id: it is linked and the user becomes ACTIVE. Nobody ever saw its
 *   password, so the user must be given a new one through a password reset.
 * - Clerk holds none: the local user and its idempotency key are removed, which frees the username for a new request.
 *
 * Every state change is fenced like the provisioning use case's: the run first takes the user over (the same
 * conditional resume a retry of its idempotency key does), which bumps the version it then holds as the fence. A live
 * request that touches the user in between wins and the run leaves the user alone. Runs as `SYSTEM`, one short
 * transaction per step and the Clerk call outside any. Only ids are logged.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ReconcileProvisioningUseCase(
    private val users: AppUserRepository,
    private val identity: IdentityProvider,
    private val events: ApplicationEventPublisher,
    private val tx: TransactionTemplate,
    @Value("\${identity.provisioning.pending-timeout:PT2M}") private val staleAfter: Duration,
    /** Bounds one run so a large backlog cannot hold the job (and Clerk) for long; the rest waits for the next run. */
    @Value("\${identity.reconciler.batch-size:50}") private val batchSize: Int,
) {
    fun reconcile(): ReconcileReport {
        val stale = asSystem { users.findStaleIds(staleAfter, batchSize) }.orEmpty()
        var report = ReconcileReport()
        for (id in stale) {
            report = try {
                report.with(settle(id))
            } catch (e: IdentityProviderUnavailableException) {
                logger.warn("Reconciliation stopped, identity provider unavailable (user {})", id)
                return report.copy(stoppedEarly = true)
            } catch (e: RuntimeException) {
                logger.warn("Could not reconcile user {}: {}", id, e.javaClass.simpleName)
                report.copy(failed = report.failed + 1)
            }
        }
        return report
    }

    private fun settle(id: UserId): Outcome {
        val user = take(id) ?: return Outcome.SKIPPED
        val providerUserId = try {
            identity.findByExternalId(user.id)
        } catch (e: RuntimeException) {
            release(user)
            throw e
        }
        try {
            val settled = asSystem {
                val done = if (providerUserId != null) users.activate(user.id, providerUserId, user.version) else users.delete(user.id, user.version)
                if (done) events.publishEvent(UserChanged(user.id))
                done
            } == true
            return when {
                !settled -> Outcome.SKIPPED
                providerUserId != null -> Outcome.LINKED
                else -> Outcome.REMOVED
            }
        } catch (e: RuntimeException) {
            release(user)
            throw e
        }
    }

    /** Takes a stuck user over (to PENDING, version bumped) or returns null when a live request owns it now. */
    private fun take(id: UserId): AppUser? = asSystem {
        // The row lock makes the conditional resume decide on the row as it is now; a missing user was settled meanwhile.
        if (users.findByIdForUpdate(id) != null && users.resume(id, staleAfter)) {
            events.publishEvent(UserChanged(id))
            users.findById(id)
        } else {
            null
        }
    }

    /** Hands a user taken over back to FAILED (fenced) so it is retried after the timeout instead of looking in progress. */
    private fun release(user: AppUser) {
        runCatching {
            asSystem { if (users.setStatus(user.id, UserStatus.FAILED, user.version)) events.publishEvent(UserChanged(user.id)) }
        }.onFailure { logger.warn("Could not release user {}: {}", user.id, it.javaClass.simpleName) }
    }

    /** Binds SYSTEM before the transaction starts: the transaction manager reads the context when it begins. */
    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(SYSTEM_CONTEXT) { tx.execute { block() } }

    private enum class Outcome { LINKED, REMOVED, SKIPPED }

    private fun ReconcileReport.with(outcome: Outcome) = when (outcome) {
        Outcome.LINKED -> copy(linked = linked + 1)
        Outcome.REMOVED -> copy(removed = removed + 1)
        Outcome.SKIPPED -> copy(skipped = skipped + 1)
    }

    private companion object {
        val logger = LoggerFactory.getLogger(ReconcileProvisioningUseCase::class.java)
    }
}
