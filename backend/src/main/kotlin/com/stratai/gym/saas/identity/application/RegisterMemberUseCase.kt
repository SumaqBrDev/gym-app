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

/** What a prospective member sends to register. The password only travels to the identity provider. */
data class RegisterMemberCommand(
    val gymCode: String,
    val username: String,
    val displayName: String,
    val password: String,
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
) {
    fun register(command: RegisterMemberCommand): RegistrationResult {
        // Input that needs no gym is checked first, so an invalid request gets the same answer whatever the gym is:
        // validation errors must not become a way to tell which gyms exist or accept registrations.
        requireValidInput(command)
        val target = findTarget(command.gymCode)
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
            passwordSource = PasswordSource.Supplied(command.password),
        )
        val result = TenantContextHolder.with(TenantContext(target.gymId, null, Role.SYSTEM)) { provisioning.register(provision) }
        return when (result) {
            is ProvisionResult.Created -> RegistrationResult.Registered(result.user)
            is ProvisionResult.Replayed -> RegistrationResult.Replayed(result.user)
        }
    }

    /** The gym a code points at, looked up as `SYSTEM`; a malformed code is just an unknown one. */
    private fun findTarget(rawCode: String): RegistrationTarget? {
        val code = rawCode.trim().lowercase()
        if (!GYM_CODE_FORMAT.matches(code)) return null
        return TenantContextHolder.with(SYSTEM_CONTEXT) { tx.execute { gyms.findRegistrationTarget(code) } }
    }

    private fun requireValidInput(command: RegisterMemberCommand) {
        if (!USERNAME_FORMAT.matches(command.username.trim().lowercase())) {
            throw ProvisioningException.Invalid("Username must be 3-30 lowercase letters, digits or hyphens, not starting or ending with a hyphen")
        }
        if (command.displayName.isBlank()) throw ProvisioningException.Invalid("A display name is required")
        if (command.password.length !in PASSWORD_LENGTH) {
            throw ProvisioningException.Invalid("The password must have ${PASSWORD_LENGTH.first} to ${PASSWORD_LENGTH.last} characters")
        }
    }

    private companion object {
        /** Mirrors the `gym_code_format` check of the table. */
        val GYM_CODE_FORMAT = Regex("^[a-z0-9]{3,20}$")
        val PASSWORD_LENGTH = 8..128
    }
}
