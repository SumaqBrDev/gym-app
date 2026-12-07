package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.PasswordGenerator
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/** The user whose password was regenerated and the new password, shown to the admin this once and never stored. */
class PasswordReset(val user: AppUser, val newPassword: String) {
    override fun toString() = "PasswordReset(user=${user.id})"
}

/**
 * Regenerates a user's password (account-provisioning: Password regeneration; design D9).
 *
 * The Clerk calls run outside any transaction (see [CoordinatorUseCase]); the order is chosen so that every
 * failure leaves the account safe:
 *
 * 1. The user is forced to change the password (flag and [UserChanged]) BEFORE Clerk is asked, so a half-done
 *    reset can never leave an account with a password somebody was told but no obligation to replace it.
 * 2. Clerk gets the new password (a rejected one is regenerated, up to [MAX_ATTEMPTS] attempts).
 *    The same call signs the user out of every session, so the previous password and any stolen session stop working.
 * 3. The user's version advances once more, fencing out any own change that started while Clerk was being asked
 *    (see [ChangeOwnPasswordUseCase]); the first advance fences out the ones that started earlier.
 *
 * If step 2 fails the request fails and nothing is shown; the admin simply retries. The password is
 * never logged.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ResetPasswordUseCase(
    private val users: AppUserRepository,
    private val identity: IdentityProvider,
    private val passwords: PasswordGenerator,
    private val events: ApplicationEventPublisher,
    private val tx: TransactionTemplate,
) {
    /** A GYM_ADMIN regenerates the password of a TRAINER or MEMBER of their own gym. */
    fun resetPassword(targetId: UserId): PasswordReset = reset(targetId, Scope.GYM)

    /** The SUPERADMIN regenerates the password of any GYM_ADMIN, in whatever gym; every other role is refused. */
    fun resetGymAdminPassword(targetId: UserId): PasswordReset = reset(targetId, Scope.PLATFORM)

    private enum class Scope(val caller: Role) { GYM(Role.GYM_ADMIN), PLATFORM(Role.SUPERADMIN) }

    private fun reset(targetId: UserId, scope: Scope): PasswordReset {
        val caller = TenantContextHolder.require()
        val principal = AccessPrincipal(caller.userId ?: throw PasswordException.NotAllowed(), caller.gymId, caller.role)
        val (user, providerUserId) = checkNotNull(tx.execute { forceChange(principal, targetId, scope) })
        val password = setNewPassword(providerUserId)
        seal(user)
        return PasswordReset(user.copy(mustChangePassword = true), password)
    }

    /**
     * Step 1: authorize against the stored user and flag it. A gym admin never sees another gym's user, hence not found;
     * the superadmin passes row level security as a privileged role and sees every user, so the target's role decides.
     */
    private fun forceChange(principal: AccessPrincipal, targetId: UserId, scope: Scope): Pair<AppUser, String> {
        // Decided before the lookup so a caller that may never reset learns nothing about which ids exist.
        if (principal.role != scope.caller) throw PasswordException.NotAllowed()
        val user = users.findById(targetId)?.takeIf { scope == Scope.PLATFORM || it.gymId == principal.gymId } ?: throw PasswordException.UserNotFound()
        val allowed = when (scope) {
            Scope.GYM -> AccessPolicy.canResetPassword(principal, user.gymId, user.role)
            Scope.PLATFORM -> AccessPolicy.canResetGymAdminPassword(principal, user.role)
        }
        if (!allowed) throw PasswordException.NotAllowed()
        val providerUserId = user.clerkUserId?.takeIf { user.status == UserStatus.ACTIVE } ?: throw PasswordException.AccountNotActive()
        users.requirePasswordChange(user.id)
        if (!user.mustChangePassword) events.publishEvent(UserChanged(user.id))
        return user to providerUserId
    }

    /**
     * Step 3: advances the user's version once more now that the password is in force. An own change that read the
     * user while this reset was talking to Clerk could otherwise clear the flag although the admin's password won.
     */
    private fun seal(user: AppUser) {
        try {
            tx.executeWithoutResult { users.requirePasswordChange(user.id) }
        } catch (e: RuntimeException) {
            logger.warn("Could not seal the reset of user {}: {}", user.id, e.javaClass.simpleName)
            throw PasswordException.Unavailable("Could not confirm the reset; retry it")
        }
    }

    /** Step 2: returns the password Clerk accepted. */
    private fun setNewPassword(providerUserId: String): String {
        repeat(MAX_ATTEMPTS) {
            val password = passwords.generate()
            val result = try {
                identity.updatePassword(providerUserId, password)
            } catch (e: IdentityProviderUnavailableException) {
                logger.warn("Could not set a new password: {}", e.javaClass.simpleName)
                throw PasswordException.Unavailable("Identity provider unavailable")
            }
            if (result == UpdatePasswordResult.Updated) return password
        }
        throw PasswordException.Unavailable("The identity provider rejected every generated password")
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
        val logger = LoggerFactory.getLogger(ResetPasswordUseCase::class.java)
    }
}
