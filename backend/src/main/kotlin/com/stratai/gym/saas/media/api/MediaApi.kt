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
}

/**
 * Removes a media that its owner has just stopped referencing and will never use again (a deleted progress photo), so
 * the private object does not outlive the record for the grace period of the cleanup. It runs in the caller's
 * transaction. When the storage cannot answer it does nothing and the cleanup of unused media removes the object later;
 * it never fails the caller for that. The caller must have removed its own reference first.
 */
@NamedInterface("api")
interface MediaDiscarder {
    /** Deletes the object and the row of the media with [id], when the caller's tenant sees it. */
    fun discard(id: UUID)
}
