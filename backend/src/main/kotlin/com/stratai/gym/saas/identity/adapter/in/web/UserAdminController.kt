package com.stratai.gym.saas.identity.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.identity.application.ApproveRegistrationUseCase
import com.stratai.gym.saas.identity.application.ManageUserException
import com.stratai.gym.saas.identity.application.ManageUsersUseCase
import com.stratai.gym.saas.identity.application.UserLifecycleUseCase
import com.stratai.gym.saas.identity.application.UserPage
import com.stratai.gym.saas.identity.domain.UserDetail
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** Body of `PATCH /users/{id}`; mirrors `UpdateUserRequest`. Any other property is remembered and refused, never silently ignored. */
data class UpdateUserRequest(val displayName: String? = null) {
    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    @Suppress("UNUSED_PARAMETER")
    private fun unknown(name: String, value: Any?) {
        unknownProperties++
    }

    fun hasUnknownProperties() = unknownProperties > 0
}

/** A trainer or member as the admin manages it; mirrors the `ManagedUserDetail` schema. */
data class ManagedUserDetailResponse(
    val id: UUID,
    val username: String,
    val displayName: String,
    val role: Role,
    val status: UserStatus,
    val mustChangePassword: Boolean,
    val trainerId: UUID?,
    val membershipValidUntil: LocalDate?,
)

/** Body of `POST /users/{id}:approve`; mirrors `ApproveRegistrationRequest`. */
class ApproveRegistrationRequest : StrictRequest() {
    var membershipValidUntil: LocalDate? = null
}

/** Response of `POST /users/{id}:deactivate`; mirrors the `DeactivatedUser` schema: the user plus whether the identity provider banned the account. */
data class DeactivatedUserResponse(
    val id: UUID,
    val username: String,
    val displayName: String,
    val role: Role,
    val status: UserStatus,
    val mustChangePassword: Boolean,
    val trainerId: UUID?,
    val membershipValidUntil: LocalDate?,
    val banned: Boolean,
)

/** Response of `GET /users`; mirrors the `ManagedUserPage` schema. */
data class ManagedUserPageResponse(val items: List<ManagedUserDetailResponse>, val total: Long, val limit: Int, val offset: Int)

internal fun UserDetail.toDetailResponse() = ManagedUserDetailResponse(
    user.id.value, user.username, user.displayName, user.role, user.status, user.mustChangePassword, trainerId?.value, membershipValidUntil,
)

/**
 * A gym admin's administration of the trainers and members of their gym (account-provisioning: Deactivate and delete
 * users). The gym always comes from the caller's tenant context, never from the request.
 */
@RestController
class UserAdminController(
    private val manageUsers: ManageUsersUseCase,
    private val lifecycle: UserLifecycleUseCase,
    private val registrations: ApproveRegistrationUseCase,
) {

    @GetMapping("/users")
    fun list(
        @RequestParam(required = false) role: Role?,
        @RequestParam(required = false) status: UserStatus?,
        @RequestParam(required = false) q: String?,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestParam(defaultValue = "0") offset: Int,
    ): ManagedUserPageResponse = manageUsers.list(role, status, q, limit, offset).toResponse()

    @GetMapping("/users/{id}")
    fun get(@PathVariable id: UUID): ManagedUserDetailResponse = manageUsers.get(UserId(id)).toDetailResponse()

    @PatchMapping("/users/{id}")
    fun update(@PathVariable id: UUID, @RequestBody request: UpdateUserRequest): ManagedUserDetailResponse {
        if (request.hasUnknownProperties()) throw ManageUserException.Invalid("Only displayName can be updated")
        return manageUsers.rename(UserId(id), request.displayName).toDetailResponse()
    }

    @PostMapping("/users/{id}:deactivate")
    fun deactivate(@PathVariable id: UUID): DeactivatedUserResponse {
        val result = lifecycle.deactivate(UserId(id))
        val user = result.detail.toDetailResponse()
        return DeactivatedUserResponse(
            user.id, user.username, user.displayName, user.role, user.status, user.mustChangePassword,
            user.trainerId, user.membershipValidUntil, result.banned,
        )
    }

    @PostMapping("/users/{id}:approve")
    fun approve(@PathVariable id: UUID, @RequestBody request: ApproveRegistrationRequest): ManagedUserDetailResponse {
        if (request.hasUnknownProperties()) throw ManageUserException.Invalid("The body must be exactly {\"membershipValidUntil\": <date>}")
        return registrations.approve(UserId(id), request.membershipValidUntil).toDetailResponse()
    }

    @PostMapping("/users/{id}:reject")
    fun reject(@PathVariable id: UUID): ManagedUserDetailResponse = registrations.reject(UserId(id)).toDetailResponse()

    @DeleteMapping("/users/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id: UUID) = lifecycle.delete(UserId(id))

    private fun UserPage.toResponse() = ManagedUserPageResponse(items.map { it.toDetailResponse() }, total, limit, offset)
}
