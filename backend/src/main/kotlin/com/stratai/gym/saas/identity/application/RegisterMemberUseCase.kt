package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserOrigin
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/**
 * What a prospective member sends to register. The password only travels to the identity provider. It may be left out
 * to replay a registration that already settled (a lost response); any request that has to create the account needs it.
 * Retrying the same key while the earlier attempt is FAILED, or PENDING and stale, resumes it with the password of the
 * retry, not the first one.
 */
data class RegisterMemberCommand(
    val gymCode: String,
    val username: String,
    val displayName: String,
    val password: String?,
    val idempotencyKey: String,
) {
    /** A data class would print the password; nothing that logs a command may ever see it. */
    override fun toString() = "RegisterMemberCommand(gymCode=$gymCode, username=$username)"
}

sealed interface RegistrationResult {
    /** The account was created and waits for the gym admin's approval. */
    data class Registered(val user: AppUser) : RegistrationResult

    /** The idempotency key was already used by an equal request; this is where that registration stands now. */
    data class Replayed(val user: AppUser) : RegistrationResult
}

/**
 * The gym does not accept this registration. One failure for every cause (unknown code, self-registration off, gym
 * inactive, gym expired), so a caller cannot tell whether a gym exists or what state it is in.
 */
class RegistrationUnavailableException : RuntimeException("Registration is not available")

/**
 * A prospective member asks for an account with a gym code and their own password (member-self-registration).
 *
 * The caller has no tenant yet: the gym is looked up by code as `SYSTEM`, and the saga then runs bound to that gym,
 * like `provisionGymAdmin`, so the writes pass row level security and the gym check of [ProvisionUserUseCase] holds.
 * Every refusal is decided here, before any Clerk call. The membership date is a placeholder (today in the gym's
 * timezone): the real one is set when the gym admin approves.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class RegisterMemberUseCase(
    private val gyms: GymBrandingReader,
    private val provisioning: ProvisionUserUseCase,
    private val tx: TransactionTemplate,
    private val clock: Clock,
    private val limiter: RegistrationLimiter,
) {
    fun register(command: RegisterMemberCommand): RegistrationResult {
        // Input that needs no gym is checked first, so an invalid request gets the same answer whatever the gym is:
        // validation errors must not become a way to tell which gyms exist or accept registrations.
        requireValidInput(command)
        val code = command.gymCode.trim().lowercase()
        // Both limits are counted before the lookup, so an unknown code costs the same as a real one and the limiter
        // cannot be used to tell them apart. Malformed codes share one counter so they cannot fill the tracked keys.
        val wellFormed = GYM_CODE_FORMAT.matches(code)
        limiter.acquireForCode(if (wellFormed) code else MALFORMED_CODE_KEY)
        if (wellFormed) limiter.acquireForUsername(code, command.username.trim().lowercase())
        val target = findTarget(code)
        if (target == null || !target.selfRegistrationEnabled || !target.active) throw RegistrationUnavailableException()
        val today = LocalDate.now(clock.withZone(ZoneId.of(target.timezone)))
        if (today > target.validUntil) throw RegistrationUnavailableException()
        val provision = ProvisionUserCommand(
            gymId = target.gymId,
            role = Role.MEMBER,
            username = command.username,
            displayName = command.displayName.trim(),
            membershipValidUntil = today,
            idempotencyKey = command.idempotencyKey,
            origin = UserOrigin.SELF,
            passwordSource = command.password?.let { PasswordSource.Supplied(it) } ?: PasswordSource.Absent,
        )
        val result = TenantContextHolder.with(TenantContext(target.gymId, null, Role.SYSTEM)) { provisioning.register(provision) }
        return when (result) {
            is ProvisionResult.Created -> RegistrationResult.Registered(result.user)
            is ProvisionResult.Replayed -> RegistrationResult.Replayed(result.user)
        }
    }

    /** The gym a code points at, looked up as `SYSTEM`; a malformed code is just an unknown one. */
    private fun findTarget(code: String): RegistrationTarget? {
        if (!GYM_CODE_FORMAT.matches(code)) return null
        return TenantContextHolder.with(SYSTEM_CONTEXT) { tx.execute { gyms.findRegistrationTarget(code) } }
    }

    private fun requireValidInput(command: RegisterMemberCommand) {
        if (!USERNAME_FORMAT.matches(command.username.trim().lowercase())) {
            throw ProvisioningException.Invalid("Username must be 3-30 lowercase letters, digits or hyphens, not starting or ending with a hyphen")
        }
        val displayName = command.displayName.trim()
        if (displayName.isEmpty()) throw ProvisioningException.Invalid("A display name is required")
        if (displayName.length > DISPLAY_NAME_MAX_LENGTH || displayName.any { it.isISOControl() }) {
            throw ProvisioningException.Invalid("The display name must have at most $DISPLAY_NAME_MAX_LENGTH characters and no control characters")
        }
        // The key is judged here too: a bad one is refused the same way whatever the gym, not after its lookup.
        if (command.idempotencyKey.length !in 1..MAX_KEY_LENGTH || !command.idempotencyKey.all { it in '!'..'~' }) {
            throw ProvisioningException.Invalid("The idempotency key must have 1 to $MAX_KEY_LENGTH printable ASCII characters without spaces")
        }
        // A missing password is not judged here: it is fine for a replay, and the saga refuses it where it would matter.
        if (command.password != null && command.password.length !in PASSWORD_LENGTH) {
            throw ProvisioningException.Invalid("The password must have ${PASSWORD_LENGTH.first} to ${PASSWORD_LENGTH.last} characters")
        }
    }

    private companion object {
        /** Mirrors the `gym_code_format` check of the table. */
        val GYM_CODE_FORMAT = Regex("^[a-z0-9]{3,20}$")
        val PASSWORD_LENGTH = 8..128
        const val DISPLAY_NAME_MAX_LENGTH = 100
        const val MALFORMED_CODE_KEY = "!malformed"

        /** What the 255 characters of the stored key leave once the saga prefixes it with `registration:` (13 characters). */
        const val MAX_KEY_LENGTH = 255 - 13
    }
}
