package com.stratai.gym.saas.media.application

import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.media.api.MediaRef
import com.stratai.gym.saas.media.domain.MediaObject
import com.stratai.gym.saas.media.domain.MediaRules
import com.stratai.gym.saas.media.domain.MediaStatus
import com.stratai.gym.saas.media.domain.UploadScope
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Clock
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/** Why a media operation was refused. [message] is written for the caller and never contains request data. */
sealed class MediaException(message: String) : RuntimeException(message) {
    /** The caller's role may not upload this purpose. */
    class NotAllowed : MediaException("The caller's role may not upload this")

    /** No such upload for this caller; also what another gym's, or another user's, upload looks like. */
    class NotFound : MediaException("Upload not found")

    class Invalid(message: String) : MediaException(message)

    /** The upload cannot be completed because the file is not in the storage (yet). */
    class UploadMissing : MediaException("The file has not been uploaded")

    /** The storage did not answer; the caller may retry. */
    class Unavailable : MediaException("The storage is unavailable")
}

/** Outbound port to `media_object`. Every method joins the caller's transaction. */
interface MediaRepository {
    fun insert(media: MediaObject)

    fun findById(id: UUID): MediaObject?

    /** Marks a PENDING object READY; false when it was not PENDING. */
    fun markReady(id: UUID): Boolean
}

/** A new PENDING media and the signed URL its file must be uploaded to. */
class MediaUpload(val media: MediaObject, val upload: PresignedUpload)

/**
 * Announces an upload (design D12): checks who may upload the purpose, which type and size it accepts, and hands out a
 * server-generated key and a short-lived URL bound to that type and size. The gym is the caller's tenant, never input.
 */
@Service
@Transactional
class RequestMediaUploadUseCase(
    private val media: MediaRepository,
    private val storage: ObjectStorage,
    private val clock: Clock,
) {
    fun request(purpose: MediaPurpose, contentType: String, sizeBytes: Long): MediaUpload {
        val caller = TenantContextHolder.require()
        // Decided before anything else so a caller that may never upload learns nothing about the limits.
        val scope = MediaRules.scopeFor(purpose, caller.role) ?: throw MediaException.NotAllowed()
        val limit = MediaRules.maxSize(purpose, contentType) ?: throw MediaException.Invalid("This type is not accepted for this purpose")
        if (sizeBytes <= 0) throw MediaException.Invalid("The size must be greater than zero")
        if (sizeBytes > limit) throw MediaException.Invalid("The file is larger than the $limit bytes allowed for this purpose")
        val id = UUID.randomUUID()
        val gymId = if (scope == UploadScope.GLOBAL) null else caller.gymId ?: throw MediaException.NotAllowed()
        val created = MediaObject(
            id = id,
            gymId = gymId,
            storageKey = MediaRules.storageKey(gymId, purpose, id),
            purpose = purpose,
            contentType = contentType,
            sizeBytes = sizeBytes,
            status = MediaStatus.PENDING,
            ownerUserId = caller.userId,
            createdAt = clock.instant(),
        )
        val upload = try {
            storage.presignUpload(created.storageKey, contentType, sizeBytes)
        } catch (_: ObjectStorageUnavailableException) {
            throw MediaException.Unavailable()
        }
        media.insert(created)
        return MediaUpload(created, upload)
    }
}

/**
 * Finishes an upload: the stored object is verified with a HEAD (it must exist and match the announced size and type)
 * before the media becomes READY. Only the user that announced the upload completes it, and anyone else, in this
 * gym or another, gets not found. Idempotent: a READY media answers as it is.
 *
 * The HEAD runs outside any transaction (see [CoordinatorUseCase]) so no connection is held while the storage answers.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CompleteMediaUploadUseCase(
    private val media: MediaRepository,
    private val storage: ObjectStorage,
    private val tx: TransactionTemplate,
) {
    fun complete(id: UUID): MediaObject {
        val caller = TenantContextHolder.require()
        val pending = checkNotNull(tx.execute { find(caller, id) })
        if (pending.status == MediaStatus.READY) return pending
        verify(pending)
        tx.executeWithoutResult { media.markReady(id) }
        return pending.copy(status = MediaStatus.READY)
    }

    private fun find(caller: TenantContext, id: UUID): MediaObject =
        media.findById(id)?.takeIf { it.ownerUserId != null && it.ownerUserId == caller.userId } ?: throw MediaException.NotFound()

    private fun verify(pending: MediaObject) {
        val stored = try {
            storage.head(pending.storageKey)
        } catch (_: ObjectStorageUnavailableException) {
            throw MediaException.Unavailable()
        } ?: throw MediaException.UploadMissing()
        if (stored.sizeBytes != pending.sizeBytes || stored.contentType != pending.contentType) {
            // Whatever arrived is not what was announced, so it must not stay in the bucket.
            try {
                storage.delete(pending.storageKey)
            } catch (_: ObjectStorageUnavailableException) {
                throw MediaException.Unavailable()
            }
            throw MediaException.Invalid("The uploaded file does not match the announced size and type; upload it again")
        }
    }
}

/** [MediaReader] over the repository and the storage; it joins the caller's transaction. */
@Service
@Transactional
class MediaReaderService(private val media: MediaRepository, private val storage: ObjectStorage) : MediaReader {

    override fun find(id: UUID): MediaRef? = media.findById(id)?.let { MediaRef(it.id, it.gymId, it.purpose, it.status == MediaStatus.READY) }

    override fun signedGetUrl(id: UUID): String? =
        media.findById(id)?.takeIf { it.status == MediaStatus.READY }?.let { storage.presignDownload(it.storageKey) }
}
