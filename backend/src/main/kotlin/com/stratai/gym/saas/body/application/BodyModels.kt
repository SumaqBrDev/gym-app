package com.stratai.gym.saas.body.application

import com.stratai.gym.saas.shared.UserId
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** Why a body operation was refused. [message] is written for the caller and never contains request data. */
sealed class BodyException(message: String) : RuntimeException(message) {
    /** The caller's role may not do this. */
    class NotAllowed : BodyException("The caller's role may not do this")

    /** No such member for this caller; also what another gym's member, and a member the caller may not see, look like. */
    class NotFound : BodyException("Not found")

    class Invalid(message: String) : BodyException(message)
}

/** What is recorded about a member's body; every value is null until the member sets it. */
data class MemberBody(
    val heightCm: BigDecimal?,
    val startWeightKg: BigDecimal?,
    val currentWeightKg: BigDecimal?,
    val targetWeightKg: BigDecimal?,
    val avatarMediaId: UUID? = null,
)

/** A member's body with a signed URL that reads their avatar, when they have one. */
data class MemberBodyView(val body: MemberBody, val avatarUrl: String?)

/** The values a member sets; a null one is left as it is (nothing can be cleared). */
data class BodyChange(
    val heightCm: BigDecimal?,
    val startWeightKg: BigDecimal?,
    val currentWeightKg: BigDecimal?,
    val targetWeightKg: BigDecimal?,
    val avatarMediaId: UUID? = null,
)

/** Outbound port to the body columns of `member_profile`. Every method joins the caller's transaction. */
interface MemberBodyRepository {
    /** The body of [memberId], or null when the caller's tenant has no profile for them. */
    fun find(memberId: UserId): MemberBody?

    /** Applies [change] to the body of [memberId] and returns the result, or null when there is no such profile. */
    fun update(memberId: UserId, change: BodyChange): MemberBody?
}

/** A progress photo of a member; [takenAt] is the server's time when it was added. */
data class ProgressPhoto(val id: UUID, val mediaId: UUID, val takenAt: Instant, val weightKg: BigDecimal?)

/** A photo with a signed URL that reads it. */
data class PhotoView(val photo: ProgressPhoto, val url: String?)

/** Outbound port to `progress_photo`. Every method joins the caller's transaction. */
interface ProgressPhotoRepository {
    /** The newest [limit] photos of [memberId], newest first. */
    fun newest(memberId: UserId, limit: Int): List<ProgressPhoto>

    /** Whether some photo already uses the media [mediaId]. */
    fun isAttached(mediaId: UUID): Boolean

    fun insert(memberId: UserId, mediaId: UUID, takenAt: Instant, weightKg: BigDecimal?): ProgressPhoto

    /** Deletes the photo [photoId] of [memberId] and returns its media id, or null when the member has no such photo. */
    fun delete(memberId: UserId, photoId: UUID): UUID?
}
