package com.stratai.gym.saas.tenancy.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.tenancy.application.GymException
import com.stratai.gym.saas.tenancy.application.UpdateOwnGymCommand
import com.stratai.gym.saas.tenancy.application.UpdateOwnGymUseCase
import com.stratai.gym.saas.tenancy.domain.Gym
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * Body of `PATCH /gym`; mirrors `UpdateOwnGymRequest`. A null property is the same as an absent one. The code, the
 * status and the validity belong to the platform and the logo to the media endpoints, so any property that is not a
 * field is remembered and the controller refuses the request instead of silently ignoring something the caller
 * believes was applied.
 */
data class UpdateOwnGymRequest(val name: String? = null, val language: String? = null, val timezone: String? = null) {
    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    @Suppress("UNUSED_PARAMETER")
    private fun unknown(name: String, value: Any?) {
        unknownProperties++
    }

    fun hasUnknownProperties() = unknownProperties > 0
}

/**
 * A gym's own admin edits their gym (tenant-management: Branding and language). The gym always comes from the
 * caller's tenant context, never from the request.
 */
@RestController
class OwnGymController(private val ownGym: UpdateOwnGymUseCase) {

    @PatchMapping("/gym")
    fun update(@RequestBody request: UpdateOwnGymRequest): GymResponse {
        if (request.hasUnknownProperties()) throw GymException.Invalid("Only name, language and timezone can be updated")
        return ownGym.update(UpdateOwnGymCommand(request.name, request.language, request.timezone)).toResponse()
    }

    private fun Gym.toResponse() = GymResponse(id.value, code.value, name, language, timezone, status, validUntil, logoMediaId)
}
