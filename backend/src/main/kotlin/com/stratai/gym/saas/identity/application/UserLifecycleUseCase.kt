package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.domain.UserDetail
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.MemberDeleted
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/**
 * A gym admin deactivates the trainers and members of their own gym and deletes its members (account-provisioning:
 * Deactivate and delete users; identity-access: Deactivated users, assumption A3).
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

    /**
     * A gym admin deletes a MEMBER of their gym (a trainer is deactivated instead). Three steps, so that no failure
     * leaves a member who can still sign in or a Clerk account without its local row:
     *
     * 1. One transaction blocks the member (DISABLED, [UserChanged]); a member already DISABLED skips it.
     * 2. Clerk deletes the account outside any transaction; a missing account counts as done. A Clerk failure is a 503
     *    and leaves the member blocked, so the admin simply repeats the request.
     * 3. One transaction deletes the local rows (the member profile and the idempotency keys with it) under the version
     *    fence and publishes [UserChanged] and [MemberDeleted]. A row that is already gone is done.
     */
    fun delete(id: UserId) {
        val providerUserId = tx.execute { blockForDeletion(id) }
        if (providerUserId != null) deleteInProvider(id, providerUserId)
        try {
            tx.executeWithoutResult { removeLocally(id) }
        } catch (e: DataAccessException) {
            logger.warn("Could not remove user {} locally after the identity provider deleted it: {}", id, e.javaClass.simpleName)
            throw ManageUserException.Unavailable("Could not finish the deletion; retry it")
        }
    }

    private fun blockForDeletion(id: UserId): String? {
        val principal = requireGymAdmin()
        val detail = users.findManaged(principal, id)
        if (!AccessPolicy.canDeleteUser(detail.user.role)) throw ManageUserException.NotAllowed()
        val user = users.findByIdForUpdate(id) ?: throw ManageUserException.NotFound()
        when (user.status) {
            UserStatus.DISABLED -> Unit
            UserStatus.ACTIVE -> {
                if (!users.setStatus(id, UserStatus.DISABLED, user.version)) throw ManageUserException.Conflict("The user changed meanwhile; retry")
                events.publishEvent(UserChanged(id))
            }
            UserStatus.PENDING, UserStatus.FAILED -> throw ManageUserException.Conflict("The user's provisioning is not finished")
        }
        return user.clerkUserId
    }

    private fun deleteInProvider(id: UserId, providerUserId: String) {
        try {
            identity.deleteUser(providerUserId)
        } catch (e: IdentityProviderUnavailableException) {
            logger.warn("Could not delete user {} in the identity provider; the user stays deactivated: {}", id, e.javaClass.simpleName)
            throw ManageUserException.Unavailable("Identity provider unavailable")
        }
    }

    /** Step 3, in the caller's tenant: the row is locked, so a concurrent request for the same user waits and then finds it gone. */
    private fun removeLocally(id: UserId) {
        val gymId = checkNotNull(requireGymAdmin().gymId)
        val user = users.findByIdForUpdate(id)?.takeIf { it.gymId == gymId } ?: return
        if (user.status != UserStatus.DISABLED) throw ManageUserException.Conflict("The user changed meanwhile; retry")
        if (!users.delete(id, user.version)) throw ManageUserException.Conflict("The user changed meanwhile; retry")
        events.publishEvent(UserChanged(id))
        events.publishEvent(MemberDeleted(id, gymId))
    }

    /** Step 2 of [deactivate]: best effort; the local status already blocks the user. */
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
