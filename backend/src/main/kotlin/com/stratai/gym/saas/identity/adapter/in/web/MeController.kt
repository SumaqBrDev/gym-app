package com.stratai.gym.saas.identity.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonInclude
import com.stratai.gym.saas.identity.application.GetMeUseCase
import com.stratai.gym.saas.identity.application.MeProfile
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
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
)

data class GymResponse(val code: String, val name: String, val logoMediaId: UUID?)

data class FlagsResponse(val mustChangePassword: Boolean)

/**
 * `GET /me`: who the caller is, as the local database knows them (identity-access: Local user mapping).
 */
@RestController
class MeController(private val getMe: GetMeUseCase) {

    /**
     * Resolves the caller from the JWT `sub`. The user is looked up before any tenant is known, so
     * the `SYSTEM` context is bound here, BEFORE the use case's transaction begins (the tenant
     * transaction manager reads it at that moment). The principal resolution filter (task 3.4) will
     * take over this binding; until then this controller is the only place that does it.
     * A token whose `sub` has no active local user is refused with 403.
     */
    @GetMapping("/me")
    fun me(@AuthenticationPrincipal jwt: Jwt): MeResponse {
        // The token validators already require `sub`; a missing one is refused like an unmapped user.
        val subject = jwt.subject ?: throw AccessDeniedException("The token has no subject")
        val profile = TenantContextHolder.with(SYSTEM_CONTEXT) { getMe.getMe(subject) }
            ?: throw AccessDeniedException("No active local user for the token subject")
        return profile.toResponse()
    }

    private fun MeProfile.toResponse() = MeResponse(
        id = id.value,
        role = role,
        gymId = gymId?.value,
        displayName = displayName,
        locale = locale,
        gym = gym?.let { GymResponse(it.code, it.name, it.logoMediaId) },
        flags = FlagsResponse(mustChangePassword),
    )

    private companion object {
        val SYSTEM_CONTEXT = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    }
}
