package com.stratai.gym.saas.identity.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonInclude
import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.application.ProvisionResult
import com.stratai.gym.saas.identity.application.ProvisionUserCommand
import com.stratai.gym.saas.identity.application.ProvisionUserUseCase
import com.stratai.gym.saas.identity.application.ResetPasswordUseCase
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import java.util.UUID
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

/** Body of `POST /users`; mirrors the `CreateUserRequest` schema of the OpenAPI contract. */
data class CreateUserRequest(
    val username: String,
    val displayName: String,
    val role: Role,
    val membershipValidUntil: LocalDate? = null,
)

/** A user as the admin sees it; mirrors the `ManagedUser` schema. */
data class ManagedUserResponse(
    val id: UUID,
    val username: String,
    val displayName: String,
    val role: Role,
    val status: UserStatus,
    val mustChangePassword: Boolean,
)

/** Response of `POST /users`; [initialPassword] is present only when the account was just created. */
data class ProvisionedUserResponse(
    val user: ManagedUserResponse,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val initialPassword: String?,
) {
    /** Never print the password: a data class would, and a response may end up in a log line. */
    override fun toString() = "ProvisionedUserResponse(user=${user.id})"
}

/** Response of `POST /users/{id}/password-reset`; mirrors the `PasswordResetResult` schema. */
data class PasswordResetResponse(val userId: UUID, val newPassword: String) {
    override fun toString() = "PasswordResetResponse(userId=$userId)"
}

/**
 * Account administration of a gym: create TRAINER and MEMBER accounts and regenerate their passwords
 * (account-provisioning). The gym always comes from the caller's tenant context, never from the request.
 * Responses that carry a password are marked `no-store`.
 */
@RestController
class UserController(
    private val provisionUser: ProvisionUserUseCase,
    private val passwordResets: ResetPasswordUseCase,
) {

    /** 201 with the one-time password for a new account, 200 without it when the idempotency key was already used. */
    @PostMapping("/users")
    fun create(
        @RequestHeader("Idempotency-Key") idempotencyKey: String,
        @RequestBody request: CreateUserRequest,
    ): ResponseEntity<ProvisionedUserResponse> {
        val principal = caller()
        if (!AccessPolicy.canCreateUser(principal, request.role)) throw AccessDeniedException("The caller may not create this role")
        val command = ProvisionUserCommand(
            gymId = checkNotNull(principal.gymId),
            role = request.role,
            username = request.username,
            displayName = request.displayName.trim(),
            membershipValidUntil = request.membershipValidUntil,
            idempotencyKey = idempotencyKey,
        )
        return when (val result = provisionUser.provision(command)) {
            is ProvisionResult.Created -> noStore(HttpStatus.CREATED, ProvisionedUserResponse(result.user.toResponse(), result.initialPassword))
            is ProvisionResult.Replayed -> noStore(HttpStatus.OK, ProvisionedUserResponse(result.user.toResponse(), null))
        }
    }

    @PostMapping("/users/{id}/password-reset")
    fun resetPassword(@PathVariable id: UUID): ResponseEntity<PasswordResetResponse> {
        val result = passwordResets.resetPassword(UserId(id))
        return noStore(HttpStatus.OK, PasswordResetResponse(result.user.id.value, result.newPassword))
    }

    private fun caller(): AccessPrincipal {
        val context = TenantContextHolder.require()
        return AccessPrincipal(checkNotNull(context.userId), context.gymId, context.role)
    }

    private fun <T : Any> noStore(status: HttpStatus, body: T): ResponseEntity<T> =
        ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body)

    private fun AppUser.toResponse() = ManagedUserResponse(id.value, username, displayName, role, status, mustChangePassword)
}
