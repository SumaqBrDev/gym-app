package com.stratai.gym.saas.body.application

import com.stratai.gym.saas.body.domain.BodyRules
import com.stratai.gym.saas.media.api.MediaDiscarder
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.shared.UserId
import java.math.BigDecimal
import java.time.Clock
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The newest photos a list returns; older ones are not reachable until a paging contract exists. */
const val MAX_LISTED_PHOTOS = 200

/** The listed photos, newest first; [truncated] says that older ones exist beyond [MAX_LISTED_PHOTOS]. */
data class PhotoList(val items: List<PhotoView>, val truncated: Boolean)

/** A member's photos, newest first, for whoever may read them; an expired member's too. */
@Service
@Transactional
class ListPhotosUseCase(private val access: MemberBodyAccess, private val photos: ProgressPhotoRepository, private val media: MediaReader) {
    fun list(memberId: UserId): PhotoList {
        access.readable(memberId)
        val found = photos.newest(memberId, MAX_LISTED_PHOTOS + 1)
        return PhotoList(found.take(MAX_LISTED_PHOTOS).map { PhotoView(it, media.signedGetUrl(it.mediaId)) }, found.size > MAX_LISTED_PHOTOS)
    }
}

/**
 * The member attaches a photo they uploaded: the media must be their own READY PROGRESS_PHOTO and not used by another
 * photo. The time is the server's, never the caller's.
 */
@Service
@Transactional
class AddPhotoUseCase(
    private val access: MemberBodyAccess,
    private val photos: ProgressPhotoRepository,
    private val media: MediaReader,
    private val clock: Clock,
) {
    fun add(memberId: UserId, mediaId: UUID, weightKg: BigDecimal?): PhotoView {
        access.writable(memberId)
        weightKg?.let { BodyRules.weightProblem(it, "weightKg") }?.let { throw BodyException.Invalid(it) }
        val found = media.find(mediaId)
        if (found == null || !found.ready || found.purpose != MediaPurpose.PROGRESS_PHOTO || found.ownerUserId != memberId) {
            throw BodyException.Invalid("mediaId must be a completed PROGRESS_PHOTO upload of the member")
        }
        if (photos.isAttached(mediaId)) throw BodyException.Invalid("mediaId is already used by a photo")
        return PhotoView(photos.insert(memberId, mediaId, clock.instant(), weightKg), media.signedGetUrl(mediaId))
    }
}

/** The member deletes one of their photos: the record and its media row go with the transaction, the stored object after it commits (see [MediaDiscarder]). */
@Service
@Transactional
class DeletePhotoUseCase(private val access: MemberBodyAccess, private val photos: ProgressPhotoRepository, private val discarder: MediaDiscarder) {
    fun delete(memberId: UserId, photoId: UUID) {
        access.writable(memberId)
        val mediaId = photos.delete(memberId, photoId) ?: throw BodyException.NotFound()
        discarder.discard(mediaId, MediaPurpose.PROGRESS_PHOTO, memberId)
    }
}
