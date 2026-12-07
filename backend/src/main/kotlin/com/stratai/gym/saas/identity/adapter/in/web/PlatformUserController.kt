package com.stratai.gym.saas.identity.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.identity.application.ListGymAdminsUseCase
import com.stratai.gym.saas.identity.application.ProvisionResult
import com.stratai.gym.saas.identity.application.ProvisionUserUseCase
import com.stratai.gym.saas.identity.application.ProvisioningException
import com.stratai.gym.saas.identity.application.ResetPasswordUseCase
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

/**
 * Body of `POST /platform/gyms/{id}/admins`; mirrors `CreateGymAdminRequest`. The role is always GYM_ADMIN and the
 * gym is the one in the path, so any other property (a `role`, a `gymId`) is remembered and refused instead of being
 * silently ignored while the caller believes it was applied.
 */
data class CreateGymAdminRequest(val username: String, val displayName: String) {
    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    @Suppress("UNUSED_PARAMETER")
    private fun unknown(name: String, value: Any?) {
        unknownProperties++
    }

    fun hasUnknownProperties() = unknownProperties > 0
}

/** An admin of a gym as the platform lists it; mirrors `GymAdmin`. */
data class GymAdminResponse(
    val id: UUID,
    val username: String,
    val displayName: String,
    val status: UserStatus,
    val mustChangePassword: Boolean,
)

/** Response of `GET /platform/gyms/{id}/admins`; mirrors `GymAdminList`. */
data class GymAdminListResponse(val items: List<GymAdminResponse>)

/**
 * The SUPERADMIN's account operations (account-provisioning: Who creates whom, Password regeneration): create the
 * GYM_ADMIN of a gym, list the admins of a gym and regenerate any GYM_ADMIN's password. The security chain refuses
 * every other caller of the platform paths and the use cases decide on the role again. Responses that carry a
 * password are `no-store`.
 */
@RestController
class PlatformUserController(
    private val provisionUser: ProvisionUserUseCase,
    private val passwordResets: ResetPasswordUseCase,
    private val listGymAdmins: ListGymAdminsUseCase,
) {

    /** 201 with the one-time password for a new admin, 200 without it when the idempotency key was already used. */
    @PostMapping("/platform/gyms/{id}/admins")
    fun createAdmin(
        @PathVariable id: UUID,
        @RequestHeader("Idempotency-Key") idempotencyKey: String,
        @RequestBody request: CreateGymAdminRequest,
    ): ResponseEntity<ProvisionedUserResponse> {
        if (request.hasUnknownProperties()) throw ProvisioningException.Invalid("Only username and displayName are accepted")
        return when (val result = provisionUser.provisionGymAdmin(GymId(id), request.username, request.displayName, idempotencyKey)) {
            is ProvisionResult.Created -> noStore(HttpStatus.CREATED, ProvisionedUserResponse(result.user.toResponse(), result.initialPassword))
            is ProvisionResult.Replayed -> noStore(HttpStatus.OK, ProvisionedUserResponse(result.user.toResponse(), null))
        }
    }

    /** The gym's admins, by their local username (no gym prefix); never a password or a provider id. */
    @GetMapping("/platform/gyms/{id}/admins")
    fun listAdmins(@PathVariable id: UUID) =
        GymAdminListResponse(listGymAdmins.list(GymId(id)).map { GymAdminResponse(it.id.value, it.username, it.displayName, it.status, it.mustChangePassword) })

    @PostMapping("/platform/users/{id}/password-reset")
    fun resetPassword(@PathVariable id: UUID): ResponseEntity<PasswordResetResponse> {
        val result = passwordResets.resetGymAdminPassword(UserId(id))
        return noStore(HttpStatus.OK, PasswordResetResponse(result.user.id.value, result.newPassword))
    }

    private fun <T : Any> noStore(status: HttpStatus, body: T): ResponseEntity<T> =
        ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body)

    private fun AppUser.toResponse() = ManagedUserResponse(id.value, username, displayName, role, status, mustChangePassword)
}
