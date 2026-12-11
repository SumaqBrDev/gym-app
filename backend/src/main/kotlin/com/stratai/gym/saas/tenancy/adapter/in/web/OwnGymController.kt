package com.stratai.gym.saas.tenancy.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.tenancy.application.GetOwnGymUseCase
import com.stratai.gym.saas.tenancy.application.GymException
import com.stratai.gym.saas.tenancy.application.UpdateOwnGymCommand
import com.stratai.gym.saas.tenancy.application.UpdateOwnGymUseCase
import com.stratai.gym.saas.tenancy.domain.Gym
import java.util.UUID
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * Body of `PATCH /gym`; mirrors `UpdateOwnGymRequest`. A null property is the same as an absent one. The timezone,
 * the validity, the status and the code belong to the platform, so a gym admin that sends a value for them is
 * refused with 403; any other property that is not a field is a 400. Both
 * are remembered and the controller refuses the request instead of silently ignoring something the caller believes
 * was applied.
 */
data class UpdateOwnGymRequest(
    val name: String? = null,
    val language: String? = null,
    val logoMediaId: UUID? = null,
    val memberSelfRegistration: Boolean? = null,
) {
    @JsonIgnore
    private var platformProperties = 0

    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    private fun other(property: String, value: Any?) {
        when {
            property in PLATFORM_PROPERTIES -> if (value != null) platformProperties++
            else -> unknownProperties++
        }
    }

    fun hasPlatformProperties() = platformProperties > 0

    fun hasUnknownProperties() = unknownProperties > 0

    private companion object {
        val PLATFORM_PROPERTIES = setOf("timezone", "validUntil", "status", "code")
    }
}

/**
 * A gym's own admin reads and edits their gym (tenant-management: Branding and language, self-registration setting). The gym always comes from the
 * caller's tenant context, never from the request.
 */
@RestController
class OwnGymController(private val ownGym: UpdateOwnGymUseCase, private val readOwnGym: GetOwnGymUseCase) {

    @GetMapping("/gym")
    fun get(): GymResponse = readOwnGym.get().toResponse()

    @PatchMapping("/gym")
    fun update(@RequestBody request: UpdateOwnGymRequest): GymResponse {
        if (request.hasPlatformProperties()) throw GymException.NotAllowed()
        if (request.hasUnknownProperties()) throw GymException.Invalid("Only name, language, logoMediaId and memberSelfRegistration can be updated")
        return ownGym.update(UpdateOwnGymCommand(request.name, request.language, request.logoMediaId, request.memberSelfRegistration)).toResponse()
    }

    private fun Gym.toResponse() = GymResponse(id.value, code.value, name, language, timezone, status, validUntil, logoMediaId, memberSelfRegistration)
}
