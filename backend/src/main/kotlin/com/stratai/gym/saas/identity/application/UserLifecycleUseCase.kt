package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.UserDetail
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/**
 * A gym admin deactivates the trainers and members of their own gym (account-provisioning: Deactivate and delete
 * users; identity-access: Deactivated users, assumption A3).
 *
 * The Clerk call runs outside any transaction (see [CoordinatorUseCase]). The order makes every failure safe:
 *
 * 1. In one transaction the row is locked and set DISABLED (with the version fence), the members of a deactivated
 *    trainer are unassigned and [UserChanged] is published. From that commit on the principal filter refuses the user,
 *    so the local status is the primary enforcement.
 * 2. Clerk then bans the account, which also revokes its sessions. A plan without bans, or a Clerk outage, does NOT fail
 *    the request: the user is already blocked, and the same request repeated re-attempts the ban (deactivating a user
 *    that is already DISABLED skips step 1 and only retries step 2). Only ids are logged.
 *
 * There is no reactivation: the specification has none. A member's principal snapshot does not hold the trainer, so
 * unassigning members publishes no event for them.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class UserLifecycleUseCase(
    private val users: AppUserRepository,
    private val identity: IdentityProvider,
    private val events: ApplicationEventPublisher,
    private val tx: TransactionTemplate,
) {
    fun deactivate(id: UserId): UserDetail {
        val (detail, providerUserId) = checkNotNull(tx.execute { disableLocally(id) })
        if (providerUserId != null) banInProvider(id, providerUserId)
        return detail
    }

    /** Step 1: authorize, lock, and disable; returns the user as stored and the Clerk id to ban. */
    private fun disableLocally(id: UserId): Pair<UserDetail, String?> {
        val principal = requireGymAdmin()
        val detail = users.findManaged(principal, id)
        val user = users.findByIdForUpdate(id) ?: throw ManageUserException.NotFound()
        return when (user.status) {
            UserStatus.DISABLED -> detail to user.clerkUserId
            UserStatus.ACTIVE -> {
                if (!users.setStatus(id, UserStatus.DISABLED, user.version)) throw ManageUserException.Conflict("The user changed meanwhile; retry")
                if (user.role == Role.TRAINER) users.unassignMembers(id, checkNotNull(principal.gymId))
                events.publishEvent(UserChanged(id))
                detail.copy(user = detail.user.copy(status = UserStatus.DISABLED, version = user.version + 1)) to user.clerkUserId
            }
            UserStatus.PENDING, UserStatus.FAILED -> throw ManageUserException.Conflict("The user's provisioning is not finished")
        }
    }

    /** Step 2: best effort; the local status already blocks the user. */
    private fun banInProvider(id: UserId, providerUserId: String) {
        try {
            if (identity.banUser(providerUserId) == BanResult.NotAvailable) {
                logger.warn("The identity provider offers no ban; user {} stays blocked by its local status only", id)
            }
        } catch (e: IdentityProviderUnavailableException) {
            logger.warn("Could not ban deactivated user {} in the identity provider; repeat the request to retry: {}", id, e.javaClass.simpleName)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(UserLifecycleUseCase::class.java)
    }
}
