package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/**
 * The caller sets their own password (account-provisioning: Forced password change). The caller must prove the
 * current password first, so a hijacked session cannot lock the owner out. Clerk judges the new
 * password (length, breach list); only when it accepts does the local flag clear, so a rejected password leaves
 * the user exactly where they were. The Clerk call runs outside any transaction (see [CoordinatorUseCase]).
 * The attempts are limited per caller ([PasswordChangeLimiter]). The password is never logged.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ChangeOwnPasswordUseCase(
    private val users: AppUserRepository,
    private val identity: IdentityProvider,
    private val events: ApplicationEventPublisher,
    private val tx: TransactionTemplate,
    private val limiter: PasswordChangeLimiter,
) {
    fun changePassword(currentPassword: String, newPassword: String) {
        if (currentPassword.length !in 1..MAX_LENGTH || newPassword.length > MAX_LENGTH) {
            throw ProvisioningException.Invalid("The current password is required and passwords have at most $MAX_LENGTH characters")
        }
        // Clerk's own minimum is the binding rule; checking it here only spares a round trip for the obvious case.
        if (newPassword.length < MIN_LENGTH) throw PasswordException.PasswordRejected("The password must have at least $MIN_LENGTH characters")
        val callerId = TenantContextHolder.require().userId ?: throw PasswordException.NotAllowed()
        // Every attempt counts, wrong current passwords included: that is what the limit protects.
        limiter.acquire(callerId)
        // The version read here fences the final write: an admin reset in between bumps it (see [ResetPasswordUseCase]).
        val user = tx.execute { users.findById(callerId) } ?: throw PasswordException.AccountNotActive()
        val providerUserId = user.clerkUserId ?: throw PasswordException.AccountNotActive()
        val result = try {
            // A stolen session alone must not be enough to take over the account: prove knowledge of the current password.
            if (!identity.verifyPassword(providerUserId, currentPassword)) throw PasswordException.CurrentPasswordInvalid()
            identity.updatePassword(providerUserId, newPassword)
        } catch (e: IdentityProviderUnavailableException) {
            logger.warn("Could not change the password of user {}: {}", callerId, e.javaClass.simpleName)
            throw PasswordException.Unavailable("Identity provider unavailable")
        }
        if (result == UpdatePasswordResult.Rejected) {
            throw PasswordException.PasswordRejected("The password was rejected: it is too weak or appears in a data breach")
        }
        if (user.mustChangePassword) clearFlag(user)
    }

    private fun clearFlag(user: AppUser) {
        val cleared = try {
            tx.execute { users.clearPasswordChange(user.id, user.version).also { if (it) events.publishEvent(UserChanged(user.id)) } }
        } catch (e: RuntimeException) {
            // The new password already works at Clerk; the flag stays, so the caller just submits again.
            logger.warn("Could not clear the password change flag of user {}: {}", user.id, e.javaClass.simpleName)
            throw PasswordException.Unavailable("Could not confirm the password change; try again")
        }
        // An admin reset won the race: its password is the one in force, so the user must change it once more.
        if (cleared != true) throw PasswordException.ChangeSuperseded()
    }

    private companion object {
        const val MIN_LENGTH = 8
        const val MAX_LENGTH = 128
        val logger = LoggerFactory.getLogger(ChangeOwnPasswordUseCase::class.java)
    }
}
