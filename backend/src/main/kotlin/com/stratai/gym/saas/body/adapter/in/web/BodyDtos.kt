package com.stratai.gym.saas.body.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.body.application.BodyChange
import com.stratai.gym.saas.body.application.MemberBody
import java.math.BigDecimal

/**
 * Body of `PATCH /members/{id}/body`; mirrors `UpdateBodyRequest`. A property that is absent or null is left as it is, and
 * any property that is not declared makes the request invalid.
 */
class UpdateBodyRequest(
    val heightCm: BigDecimal? = null,
    val startWeightKg: BigDecimal? = null,
    val currentWeightKg: BigDecimal? = null,
    val targetWeightKg: BigDecimal? = null,
) {
    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    @Suppress("UNUSED_PARAMETER")
    private fun unknown(name: String, value: Any?) {
        unknownProperties++
    }

    /** Whether the body had a property that is not a field. */
    fun hasUnknownProperties() = unknownProperties > 0

    fun toChange() = BodyChange(heightCm, startWeightKg, currentWeightKg, targetWeightKg)
}

/** Mirrors `MemberBody`. */
data class MemberBodyResponse(val heightCm: BigDecimal?, val startWeightKg: BigDecimal?, val currentWeightKg: BigDecimal?, val targetWeightKg: BigDecimal?)

fun MemberBody.toResponse() = MemberBodyResponse(heightCm, startWeightKg, currentWeightKg, targetWeightKg)
