package com.stratai.gym.saas.identity.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonInclude
import com.stratai.gym.saas.identity.application.ChangeOwnPasswordUseCase
import com.stratai.gym.saas.identity.application.GetMeUseCase
import com.stratai.gym.saas.identity.application.MeProfile
import com.stratai.gym.saas.shared.Role
import java.time.LocalDate
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** Response of `GET /me`; mirrors the `Me` schema of the OpenAPI contract. */
data class MeResponse(
    val id: UUID,
    val role: Role,
    val gymId: UUID?,
    val displayName: String,
    val locale: String,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val gym: GymResponse?,
    val flags: FlagsResponse,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val membership: MembershipResponse?,
    @field:JsonInclude(JsonInclude.Include.NON_NULL) val activeProgramId: UUID?,
)

data class GymResponse(val code: String, val name: String, val logoMediaId: UUID?, val logoUrl: String?, val timezone: String) {
    /** The logo URL is a short-lived credential: it is never printed. */
    override fun toString() = "GymResponse(code=$code)"
}

data class FlagsResponse(val mustChangePassword: Boolean)

data class MembershipResponse(val validUntil: LocalDate, val expired: Boolean)

/** Body of `POST /me/password`; mirrors the `ChangePasswordRequest` schema. */
data class ChangePasswordRequest(val currentPassword: String, val newPassword: String) {
    /** Never print the passwords: a data class would, and a request may end up in a log line. */
    override fun toString() = "ChangePasswordRequest()"
}

/**
 * `GET /me`: who the caller is, as the local database knows them (identity-access: Local user mapping).
 */
@RestController
class MeController(private val getMe: GetMeUseCase, private val changeOwnPassword: ChangeOwnPasswordUseCase) {

    /** 204 once the new password is accepted and the forced change, if any, is cleared. Reachable while a change is pending. */
    @PostMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun changePassword(@RequestBody request: ChangePasswordRequest) = changeOwnPassword.changePassword(request.currentPassword, request.newPassword)


    /**
     * Reads the caller's profile from the JWT `sub`. By now the principal resolution filter has
     * mapped the caller, refused blocked ones and bound their tenant context for this request.
     */
    @GetMapping("/me")
    fun me(@AuthenticationPrincipal jwt: Jwt): MeResponse {
        // The token validators already require `sub`; a missing one is refused like an unmapped user.
        val subject = jwt.subject ?: throw AccessDeniedException("The token has no subject")
        val profile = getMe.getMe(subject) ?: throw AccessDeniedException("No active local user for the token subject")
        return profile.toResponse()
    }

    private fun MeProfile.toResponse() = MeResponse(
        id = id.value,
        role = role,
        gymId = gymId?.value,
        displayName = displayName,
        locale = locale,
        gym = gym?.let { GymResponse(it.code, it.name, it.logoMediaId, it.logoUrl, it.timezone) },
        flags = FlagsResponse(mustChangePassword),
        membership = membership?.let { MembershipResponse(it.validUntil, it.expired) },
        activeProgramId = activeProgramId,
    )
}
