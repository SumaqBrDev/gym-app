package com.stratai.gym.saas.core.data

import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred

/** A scripted body repository: set the results, inspect the writes. */
class FakeBodyRepository : BodyRepository {
    var body: DataResult<BodyData> = DataResult.Failure(FailureReason.OTHER)
    var update: DataResult<BodyData>? = null
    var avatar: DataResult<BodyData>? = null
    var photos: DataResult<PhotoList> = DataResult.Success(PhotoList(emptyList(), false))
    var add: DataResult<Photo> = DataResult.Failure(FailureReason.OTHER)
    var delete: DataResult<Unit> = DataResult.Success(Unit)
    var bodyCalls = 0
    var photoCalls = 0
    val updates = mutableListOf<BodyChanges>()
    val avatars = mutableListOf<String>()
    val added = mutableListOf<Pair<String, BigDecimal?>>()
    val deleted = mutableListOf<String>()

    override suspend fun body(memberId: String): DataResult<BodyData> {
        bodyCalls++
        return body
    }

    override suspend fun update(memberId: String, changes: BodyChanges): DataResult<BodyData> {
        updates += changes
        return update ?: DataResult.Failure(FailureReason.OTHER)
    }

    override suspend fun setAvatar(memberId: String, mediaId: String): DataResult<BodyData> {
        avatars += mediaId
        return avatar ?: DataResult.Failure(FailureReason.OTHER)
    }

    override suspend fun photos(memberId: String): DataResult<PhotoList> {
        photoCalls++
        return photos
    }

    override suspend fun addPhoto(memberId: String, mediaId: String, weightKg: BigDecimal?): DataResult<Photo> {
        added += mediaId to weightKg
        return add
    }

    override suspend fun deletePhoto(memberId: String, photoId: String): DataResult<Unit> {
        deleted += photoId
        return delete
    }
}

class FakePhotoPreparer : PhotoPreparer {
    var result: PrepareResult = PrepareResult.Unreadable
    val prepared = mutableListOf<Pair<String, UploadPurpose>>()

    override suspend fun prepare(source: String, purpose: UploadPurpose): PrepareResult {
        prepared += source to purpose
        return result
    }
}

/** Like the real one it never deletes: the view model owns the file once it is handed over, and that is what the tests check. */
class FakeMediaUploader : MediaUploader {
    var result: DataResult<String> = DataResult.Success("media-1")
    var progress: List<Float> = emptyList()
    val uploads = mutableListOf<UploadPurpose>()

    /** When set, the upload reports its progress and then waits for this to complete. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun upload(memberId: String, purpose: UploadPurpose, image: PreparedImage, onProgress: (Float) -> Unit): DataResult<String> {
        uploads += purpose
        progress.forEach(onProgress)
        gate?.await()
        return result
    }
}
