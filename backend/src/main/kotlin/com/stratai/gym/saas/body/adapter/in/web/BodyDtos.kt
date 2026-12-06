package com.stratai.gym.saas.body.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.body.application.BodyChange
import com.stratai.gym.saas.body.application.MemberBodyView
import com.stratai.gym.saas.body.application.PhotoView
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import tools.jackson.databind.annotation.JsonDeserialize

/** Counts the properties a request body has that are not declared, so the controller can refuse them. */
abstract class StrictRequest {
    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    @Suppress("UNUSED_PARAMETER")
    private fun unknown(name: String, value: Any?) {
        unknownProperties++
    }

    /** Whether the body had a property that is not a field. */
    fun hasUnknownProperties() = unknownProperties > 0
}

/**
 * Body of `PATCH /members/{id}/body`; mirrors `UpdateBodyRequest`. A property that is absent or null is left as it is, and
 * any property that is not declared makes the request invalid.
 */
class UpdateBodyRequest(
    @param:JsonDeserialize(using = StrictNumber::class) val heightCm: BigDecimal? = null,
    @param:JsonDeserialize(using = StrictNumber::class) val startWeightKg: BigDecimal? = null,
    @param:JsonDeserialize(using = StrictNumber::class) val currentWeightKg: BigDecimal? = null,
    @param:JsonDeserialize(using = StrictNumber::class) val targetWeightKg: BigDecimal? = null,
    val avatarMediaId: UUID? = null,
) : StrictRequest() {
    fun toChange() = BodyChange(heightCm, startWeightKg, currentWeightKg, targetWeightKg, avatarMediaId)
}

/** Mirrors `MemberBody`. */
data class MemberBodyResponse(
    val heightCm: BigDecimal?,
    val startWeightKg: BigDecimal?,
    val currentWeightKg: BigDecimal?,
    val targetWeightKg: BigDecimal?,
    val avatarMediaId: UUID?,
    val avatarUrl: String?,
)

fun MemberBodyView.toResponse() = MemberBodyResponse(
    body.heightCm, body.startWeightKg, body.currentWeightKg, body.targetWeightKg, body.avatarMediaId, avatarUrl,
)

/** Body of `POST /members/{id}/photos`; mirrors `AddPhotoRequest`. The time of the photo is the server's, so it has no property for it. */
class AddPhotoRequest(
    val mediaId: UUID? = null,
    @param:JsonDeserialize(using = StrictNumber::class) val weightKg: BigDecimal? = null,
) : StrictRequest()

/** Mirrors `ProgressPhoto`. */
data class ProgressPhotoResponse(val id: UUID, val mediaId: UUID, val takenAt: Instant, val weightKg: BigDecimal?, val url: String?)

/** Mirrors `ProgressPhotoList`. */
data class ProgressPhotoListResponse(val items: List<ProgressPhotoResponse>, val truncated: Boolean)

fun PhotoView.toResponse() = ProgressPhotoResponse(photo.id, photo.mediaId, photo.takenAt, photo.weightKg, url)
