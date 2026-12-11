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
    /** The user as stored, now DISABLED, and whether the identity provider banned the account (false: only the local status blocks it). */
    data class Deactivation(val detail: UserDetail, val banned: Boolean)

    fun deactivate(id: UserId): Deactivation {
        val (detail, providerUserId) = checkNotNull(tx.execute { disableLocally(id) })
        val banned = providerUserId != null && banInProvider(id, providerUserId)
        return Deactivation(detail, banned)
    }

    /** Step 1: authorize, lock, and disable; returns the user as stored and the Clerk id to ban. */
    private fun disableLocally(id: UserId): Pair<UserDetail, String?> {
        val principal = requireGymAdmin()
        val detail = users.findManaged(principal, id)
        val user = users.findByIdForUpdate(id) ?: throw ManageUserException.NotFound()
        // The role is decided on the locked row: it may have changed since the unlocked read above.
        if (!AccessPolicy.canManageUser(principal, user.gymId, user.role)) throw ManageUserException.NotAllowed()
        return when (user.status) {
            UserStatus.DISABLED -> detail to user.clerkUserId
            UserStatus.ACTIVE -> {
                if (!users.setStatus(id, UserStatus.DISABLED, user.version)) throw ManageUserException.Conflict("The user changed meanwhile; retry")
                if (user.role == Role.TRAINER) users.unassignMembers(id, checkNotNull(principal.gymId))
                events.publishEvent(UserChanged(id))
                detail.copy(user = detail.user.copy(status = UserStatus.DISABLED, version = user.version + 1)) to user.clerkUserId
            }
            UserStatus.PENDING, UserStatus.FAILED -> throw ManageUserException.Conflict("The user's provisioning is not finished")
            UserStatus.AWAITING_APPROVAL, UserStatus.REJECTED ->
                throw ManageUserException.Conflict("The user is a self-registration that is awaiting approval or was rejected")
        }
    }

    /**
     * A gym admin deletes a MEMBER of their gym (a trainer is deactivated instead). Three steps, so that no failure
     * leaves a member who can still sign in or a Clerk account without its local row:
     *
     * 1. One transaction blocks the member (DISABLED, [UserChanged]); a member already DISABLED skips it. A self-registration
     *    awaiting approval is blocked by flipping it to REJECTED instead, and a REJECTED one is already blocked.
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
        } catch (e: ManageUserException.Conflict) {
            // Clerk no longer has the account, so the only way forward is another request, which finds it missing there and finishes.
            logger.warn("User {} changed after the identity provider deleted it; repeat the request to finish removing it", id)
            throw ManageUserException.Conflict("The account is already deleted in the identity provider; repeat the request to finish the deletion")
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
        // The role is decided on the locked row: it may have changed since the unlocked read above.
        if (!AccessPolicy.canManageUser(principal, user.gymId, user.role) || !AccessPolicy.canDeleteUser(user.role)) throw ManageUserException.NotAllowed()
        when (user.status) {
            // A rejected request is already refused at the gate.
            UserStatus.DISABLED, UserStatus.REJECTED -> Unit
            UserStatus.ACTIVE -> {
                if (!users.setStatus(id, UserStatus.DISABLED, user.version)) throw ManageUserException.Conflict("The user changed meanwhile; retry")
                events.publishEvent(UserChanged(id))
            }
            UserStatus.PENDING, UserStatus.FAILED -> throw ManageUserException.Conflict("The user's provisioning is not finished")
            // Flipped to REJECTED first (fenced), so an approval racing with this deletion finds it already closed.
            UserStatus.AWAITING_APPROVAL -> {
                if (!users.setStatus(id, UserStatus.REJECTED, user.version)) throw ManageUserException.Conflict("The user changed meanwhile; retry")
                events.publishEvent(UserChanged(id))
            }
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
        if (user.status != UserStatus.DISABLED && user.status != UserStatus.REJECTED) throw ManageUserException.Conflict("The user changed meanwhile; retry")
        if (!users.delete(id, user.version)) throw ManageUserException.Conflict("The user changed meanwhile; retry")
        events.publishEvent(UserChanged(id))
        events.publishEvent(MemberDeleted(id, gymId))
    }

    /**
     * Step 2 of [deactivate]: best effort, the local status already blocks the user. A ban that did not happen leaves
     * the account able to hold a live Clerk session until it expires, so it is logged at ERROR under a stable key
     * (`identity.ban.unavailable`, `identity.ban.failed`) that operators can alert on; ids and the exception class only.
     * Returns whether the account was banned.
     */
    private fun banInProvider(id: UserId, providerUserId: String): Boolean {
        try {
            if (identity.banUser(providerUserId) == BanResult.Banned) return true
            logger.error("identity.ban.unavailable: the identity provider offers no ban; user {} is blocked by its local status only", id)
        } catch (e: IdentityProviderUnavailableException) {
            logger.error("identity.ban.failed: could not ban deactivated user {}; repeat the deactivation to retry: {}", id, e.javaClass.simpleName)
        }
        return false
    }

    private companion object {
        val logger = LoggerFactory.getLogger(UserLifecycleUseCase::class.java)
    }
}
