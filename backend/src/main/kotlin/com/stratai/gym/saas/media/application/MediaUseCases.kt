package com.stratai.gym.saas.media.application

import com.stratai.gym.saas.media.api.MediaDiscarder
import com.stratai.gym.saas.media.api.MediaImportException
import com.stratai.gym.saas.media.api.MediaImporter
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
import com.stratai.gym.saas.shared.UserId
import java.time.Clock
import java.time.Instant
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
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

    /** The caller already has the most uploads it may have waiting to be completed. */
    class TooManyPending(limit: Int) : MediaException("At most $limit uploads can wait to be completed; complete them or wait for their URLs to expire")

    /** The storage did not answer; the caller may retry. */
    class Unavailable : MediaException("The storage is unavailable")
}

/** Outbound port to `media_object`. Every method joins the caller's transaction. */
interface MediaRepository {
    fun insert(media: MediaObject)

    fun findById(id: UUID): MediaObject?

    /** The media among [ids] that the caller's tenant sees; unknown and invisible ids are simply absent. */
    fun findByIds(ids: Set<UUID>): List<MediaObject>

    /** Like [findById] but holds a row lock until the transaction ends, so competing completions are serialized. */
    fun findByIdForUpdate(id: UUID): MediaObject?

    /** Marks a PENDING object READY and records the [etag] it was verified with; false when it was not PENDING. */
    fun markReady(id: UUID, etag: String?): Boolean

    /** How many uploads of [owner] still wait to be completed and whose signed URL is still valid at [now]. */
    fun countLivePending(owner: UserId, now: Instant): Long

    /**
     * Up to [limit] media with [status] that became stale before [cutoff] (see [MediaObject.staleSince]), oldest first,
     * continuing after [after] when given. Meant for the `SYSTEM` role, which sees every gym's rows.
     */
    fun findStale(status: MediaStatus, cutoff: Instant, after: MediaObject?, limit: Int): List<MediaObject>

    /**
     * Deletes the media only if it still has [status] and is still stale before [cutoff], so an upload that completed in
     * the meantime survives. A row an owner references (a foreign key) cannot be deleted and fails the statement.
     */
    fun deleteIfStale(id: UUID, status: MediaStatus, cutoff: Instant): Boolean

    /** Deletes the media with [id]; false when the caller's tenant has none. A row an owner still references fails the statement. */
    fun deleteById(id: UUID): Boolean
}

/** A new PENDING media and the signed URL its file must be uploaded to. */
class MediaUpload(val media: MediaObject, val upload: PresignedUpload)

/**
 * Announces an upload (design D12): checks who may upload the purpose, which type and size it accepts, and hands out a
 * server-generated key and a short-lived URL bound to that type and size. The gym is the caller's tenant, never input.
 * A user may have at most [maxPendingPerUser] live announced uploads at once (a soft limit: two simultaneous requests
 * can overshoot it by one), which bounds the rows and keys a client can create before the cleanup job runs.
 */
@Service
@Transactional
class RequestMediaUploadUseCase(
    private val media: MediaRepository,
    private val storage: ObjectStorage,
    private val clock: Clock,
    @Value("\${storage.max-pending-uploads-per-user:20}") private val maxPendingPerUser: Int,
) {
    fun request(purpose: MediaPurpose, contentType: String, sizeBytes: Long): MediaUpload {
        val caller = TenantContextHolder.require()
        // Decided before anything else so a caller that may never upload learns nothing about the limits.
        val scope = MediaRules.scopeFor(purpose, caller.role) ?: throw MediaException.NotAllowed()
        val limit = MediaRules.maxSize(purpose, contentType) ?: throw MediaException.Invalid("This type is not accepted for this purpose")
        if (sizeBytes <= 0) throw MediaException.Invalid("The size must be greater than zero")
        if (sizeBytes > limit) throw MediaException.Invalid("The file is larger than the $limit bytes allowed for this purpose")
        caller.userId?.let { if (media.countLivePending(it, clock.instant()) >= maxPendingPerUser) throw MediaException.TooManyPending(maxPendingPerUser) }
        val id = UUID.randomUUID()
        val gymId = if (scope == UploadScope.GLOBAL) null else caller.gymId ?: throw MediaException.NotAllowed()
        val key = MediaRules.storageKey(gymId, purpose, id)
        val upload = try {
            storage.presignUpload(key, contentType, sizeBytes)
        } catch (_: ObjectStorageUnavailableException) {
            throw MediaException.Unavailable()
        }
        val created = MediaObject(
            id = id,
            gymId = gymId,
            storageKey = key,
            purpose = purpose,
            contentType = contentType,
            sizeBytes = sizeBytes,
            status = MediaStatus.PENDING,
            ownerUserId = caller.userId,
            createdAt = clock.instant(),
            uploadExpiresAt = upload.expiresAt,
        )
        media.insert(created)
        return MediaUpload(created, upload)
    }
}

/**
 * Finishes an upload: the stored object is verified with a HEAD (it must exist and match the announced size and type)
 * before the media becomes READY, and the ETag it had is recorded. Only the user that announced the upload completes it,
 * and anyone else, in this gym or another, gets not found. Idempotent: a READY media answers as it is.
 *
 * The HEAD runs outside any transaction (see [CoordinatorUseCase]) so no connection is held while the storage answers.
 * Only when the file does not match, the row is locked and re-checked before the object is deleted, so a completion that
 * saw a stale mismatch can never delete the file of a media another completion already made READY.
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
        val stored = head(pending) ?: throw MediaException.UploadMissing()
        if (matches(pending, stored)) return markReady(pending, stored)
        return rejectMismatch(pending)
    }

    private fun find(caller: TenantContext, id: UUID): MediaObject =
        media.findById(id)?.takeIf { it.ownerUserId != null && it.ownerUserId == caller.userId } ?: throw MediaException.NotFound()

    private fun matches(media: MediaObject, stored: StoredObject) = stored.sizeBytes == media.sizeBytes && stored.contentType == media.contentType

    /**
     * When nothing was marked the media is read again: another completion may have made it READY (answered as it is), or
     * the cleanup may have reaped it meanwhile, which looks like any other upload that does not exist.
     */
    private fun markReady(pending: MediaObject, stored: StoredObject): MediaObject {
        val settled = tx.execute {
            if (media.markReady(pending.id, stored.etag)) pending.copy(status = MediaStatus.READY, etag = stored.etag)
            else media.findById(pending.id)?.takeIf { it.status == MediaStatus.READY }
        }
        return settled ?: throw MediaException.NotFound()
    }

    /**
     * Whatever arrived is not what was announced, so it must not stay in the bucket, but only while the media is still
     * PENDING: under the row lock the media is read again (another completion may have made it READY) and so is the file.
     * The delete runs inside that short transaction on purpose, so no completion can make the media READY in between.
     */
    private fun rejectMismatch(pending: MediaObject): MediaObject {
        val settled = tx.execute {
            val locked = checkNotNull(media.findByIdForUpdate(pending.id))
            if (locked.status != MediaStatus.PENDING) return@execute locked
            val current = head(locked)
            if (current != null && matches(locked, current)) {
                media.markReady(locked.id, current.etag)
                return@execute locked.copy(status = MediaStatus.READY, etag = current.etag)
            }
            try {
                if (current != null) storage.delete(locked.storageKey)
            } catch (_: ObjectStorageUnavailableException) {
                throw MediaException.Unavailable()
            }
            null
        }
        return settled ?: throw MediaException.Invalid("The uploaded file does not match the announced size and type; upload it again")
    }

    private fun head(media: MediaObject): StoredObject? = try {
        storage.head(media.storageKey)
    } catch (_: ObjectStorageUnavailableException) {
        throw MediaException.Unavailable()
    }
}

/**
 * [MediaReader] over the repository and the storage; it joins the caller's transaction.
 *
 * Re-PUT after READY: the signed PUT URL stays valid for 5 minutes after it was issued, and its holder could replace the
 * file (same type and size, other bytes) after the upload was verified. While that window is open a read re-checks the
 * ETag recorded at completion and serves nothing when it changed; afterwards the URL is dead and the file cannot change
 * through it. A file replaced inside the window and first read after it is not detected: the holder is the authorized
 * uploader of the very same gym, and the signature pins type and size. Copying the object on completion would close it.
 */
@Service
@Transactional
class MediaReaderService(private val media: MediaRepository, private val storage: ObjectStorage, private val clock: Clock) : MediaReader {

    override fun find(id: UUID): MediaRef? =
        media.findById(id)?.let { MediaRef(it.id, it.gymId, it.purpose, it.status == MediaStatus.READY, it.contentType, it.ownerUserId) }

    override fun signedGetUrl(id: UUID): String? = media.findById(id)?.let(::urlOf)

    override fun signedGetUrls(ids: Collection<UUID>): Map<UUID, String> =
        media.findByIds(ids.toSet()).mapNotNull { found -> urlOf(found)?.let { found.id to it } }.toMap()

    private fun urlOf(media: MediaObject): String? =
        media.takeIf { it.status == MediaStatus.READY && (!it.inUploadWindow(clock.instant()) || intact(it)) }?.let { storage.presignDownload(it.storageKey) }

    private fun intact(media: MediaObject): Boolean = try {
        media.etag != null && storage.head(media.storageKey)?.etag == media.etag
    } catch (_: ObjectStorageUnavailableException) {
        false
    }
}

/**
 * [MediaDiscarder] over the repository and the storage; it must join the caller's transaction (MANDATORY: no transaction
 * means a fast failure, never an immediate delete). The row is deleted inside it and the object after it commits, so a
 * rollback leaves both and a commit never leaves a record pointing at a missing object. When the storage fails after the
 * commit the object stays orphaned: the cleanup of unused media starts from rows, and this row is gone. That trade
 * (an unreachable private object, logged by id) is preferred over a record that points at nothing.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class MediaDiscardService(private val media: MediaRepository, private val storage: ObjectStorage) : MediaDiscarder {

    override fun discard(id: UUID, purpose: MediaPurpose, ownerUserId: UserId) {
        require(purpose in DISCARDABLE) { "Media of purpose $purpose cannot be discarded" }
        val found = media.findById(id) ?: return
        require(found.purpose == purpose && found.ownerUserId == ownerUserId) { "The media is not the $purpose of the owner" }
        media.deleteById(id)
        val key = found.storageKey
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() {
                try {
                    storage.delete(key)
                } catch (_: ObjectStorageUnavailableException) {
                    logger.warn("Could not remove the object of discarded media {}; it stays orphaned in the storage", id)
                }
            }
        })
    }

    private companion object {
        val logger = LoggerFactory.getLogger(MediaDiscardService::class.java)
        val DISCARDABLE = setOf(MediaPurpose.PROGRESS_PHOTO, MediaPurpose.AVATAR)
    }
}

/**
 * [MediaImporter] over the repository and the storage (design: Import upload path). The PENDING row is written first,
 * then the object is stored and verified with a HEAD, and only then the row becomes READY, with the ETag the HEAD
 * reported (the one [MediaReaderService] compares later). A failure after the first step leaves a PENDING row, which
 * the cleanup of unused media reaps with its object, so no READY media ever points at a missing or different file.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MediaImporterService(
    private val media: MediaRepository,
    private val storage: ObjectStorage,
    private val tx: TransactionTemplate,
    private val clock: Clock,
) : MediaImporter {

    override fun importGlobal(purpose: MediaPurpose, contentType: String, bytes: ByteArray): UUID {
        val caller = TenantContextHolder.require()
        if (MediaRules.scopeFor(purpose, caller.role) != UploadScope.GLOBAL) throw MediaImportException("Only a superadmin may import global media")
        val limit = MediaRules.maxSize(purpose, contentType) ?: throw MediaImportException("This type is not accepted for this purpose")
        if (bytes.isEmpty()) throw MediaImportException("The file is empty")
        if (bytes.size > limit) throw MediaImportException("The file is larger than the $limit bytes allowed for this purpose")
        val id = UUID.randomUUID()
        val key = MediaRules.storageKey(null, purpose, id)
        tx.execute {
            media.insert(
                MediaObject(
                    id = id, gymId = null, storageKey = key, purpose = purpose, contentType = contentType, sizeBytes = bytes.size.toLong(),
                    status = MediaStatus.PENDING, ownerUserId = caller.userId, createdAt = clock.instant(),
                ),
            )
        }
        val stored = try {
            storage.put(key, contentType, bytes)
            storage.head(key)
        } catch (e: ObjectStorageUnavailableException) {
            throw MediaImportException("The storage is unavailable", e, e.detail)
        }
        if (stored == null || stored.sizeBytes != bytes.size.toLong() || stored.contentType != contentType) {
            throw MediaImportException("The stored file does not match what was imported")
        }
        val marked = tx.execute { media.markReady(id, stored.etag) }
        if (marked != true) throw MediaImportException("The imported media was removed before it could be completed")
        return id
    }
}
