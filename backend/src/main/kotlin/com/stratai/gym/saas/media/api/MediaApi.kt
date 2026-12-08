package com.stratai.gym.saas.media.api

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.springframework.modulith.NamedInterface

/** What a media object is for; it decides who may upload it, which types and sizes it accepts, and who may read it. */
@NamedInterface("api")
enum class MediaPurpose { GYM_LOGO, EXERCISE_MEDIA, PROGRESS_PHOTO, AVATAR }

/** A media object as other modules see it: whose it is, what it is for, and whether its upload finished, and the MIME type it was announced with. */
@NamedInterface("api")
data class MediaRef(
    val id: UUID,
    val gymId: GymId?,
    val purpose: MediaPurpose,
    val ready: Boolean,
    val contentType: String? = null,
    /** Who announced the upload; null for global media. A module that attaches a member's own media checks it is that member. */
    val ownerUserId: UserId? = null,
)

/**
 * Read access to media for the modules that attach it to their own data (a gym's logo, an exercise's video, a
 * progress photo). It runs in the caller's transaction, so row level security already hides every other gym's objects.
 * Deciding WHO may see a given object is the caller's job (for example `AccessPolicy.canReadMember` for photos): a
 * signed URL is issued to whoever asks for a media id this port can see.
 */
@NamedInterface("api")
interface MediaReader {
    /** The media with [id], or null when it does not exist or is not visible to the caller's tenant. */
    fun find(id: UUID): MediaRef?

    /** A short-lived URL to read the media with [id]; null unless it exists, is visible and its upload is complete. */
    fun signedGetUrl(id: UUID): String?

    /**
     * The URLs [signedGetUrl] would give for [ids], looked up together so a page of items costs one query. An id with no
     * URL (unknown, invisible or not complete) is absent from the result.
     */
    fun signedGetUrls(ids: Collection<UUID>): Map<UUID, String>
}

/**
 * Removes a media that its owner has just stopped referencing and will never use again (a deleted progress photo or a
 * replaced avatar), so the private object does not outlive the record. It must run inside the caller's transaction (it
 * fails fast otherwise): the media row is deleted with that transaction, so a rollback restores it, and the object is
 * deleted only after the commit. A storage failure after the commit is logged (ids only) and never reaches the caller;
 * the object then stays orphaned in the storage, because the row the cleanup of unused media works from is already gone.
 * The caller must have removed its own reference first.
 *
 * Only the media of an owner-bound purpose ([MediaPurpose.PROGRESS_PHOTO], [MediaPurpose.AVATAR]) can be discarded, and
 * only when it has the purpose and owner the caller names; anything else is refused and nothing is deleted. A media that
 * another module still references cannot be deleted either: its foreign key refuses the statement.
 */
@NamedInterface("api")
interface MediaDiscarder {
    /**
     * Deletes the media with [id], when the caller's tenant sees it. Throws [IllegalArgumentException] when its purpose is
     * not [purpose], [purpose] is not discardable, or its owner is not [ownerUserId].
     */
    fun discard(id: UUID, purpose: MediaPurpose, ownerUserId: UserId)
}

/** An import into the media store was refused or could not finish; [message] and [detail] never contain a key, a URL or a secret; [detail] is the safe diagnosis of the storage failure behind it, when there is one. */
@NamedInterface("api")
class MediaImportException(message: String, cause: Throwable? = null, val detail: String? = null) : RuntimeException(message, cause)

/**
 * Stores a file that the server itself holds (the operator's one-off import of exercise images) as a READY global media,
 * without the presigned-URL round trip a client makes. Only a SUPERADMIN caller may import, and only a purpose it may
 * upload globally; the type and size limits are the ones every upload of that purpose has. It runs outside any
 * transaction and opens short ones itself, so no connection is held while the storage answers. A crash between the
 * steps leaves a PENDING row that the cleanup of unused media reaps; nothing ever points at a half-written object.
 */
@NamedInterface("api")
interface MediaImporter {
    /** Stores [bytes] as a global media of [purpose] and [contentType] and returns its id once it is READY; throws [MediaImportException]. */
    fun importGlobal(purpose: MediaPurpose, contentType: String, bytes: ByteArray): UUID
}
