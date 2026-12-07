package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.api.BodyApi
import com.stratai.gym.saas.core.network.api.model.AddPhotoRequest
import com.stratai.gym.saas.core.network.api.model.UpdateBodyRequest
import java.math.BigDecimal
import java.util.UUID
import javax.inject.Inject
import com.stratai.gym.saas.core.network.api.model.MemberBody as ApiBody
import com.stratai.gym.saas.core.network.api.model.ProgressPhoto as ApiPhoto

/** The member's measurements, avatar and progress photos, behind an interface so view models are tested with a fake. */
interface BodyRepository {
    suspend fun body(memberId: String): DataResult<BodyData>

    /** Sends only the fields in [changes]; the answer is the whole saved record. */
    suspend fun update(memberId: String, changes: BodyChanges): DataResult<BodyData>

    /** Makes the uploaded media the avatar. */
    suspend fun setAvatar(memberId: String, mediaId: String): DataResult<BodyData>

    suspend fun photos(memberId: String): DataResult<PhotoList>

    /** Attaches an uploaded media to the member's photos. The server stamps the date. */
    suspend fun addPhoto(memberId: String, mediaId: String, weightKg: BigDecimal?): DataResult<Photo>

    suspend fun deletePhoto(memberId: String, photoId: String): DataResult<Unit>
}

class RetrofitBodyRepository @Inject constructor(
    private val api: BodyApi,
    private val membership: MembershipStatus,
) : BodyRepository {
    override suspend fun body(memberId: String) =
        membership.send(memberId, write = false) { api.getMemberBody(UUID.fromString(memberId)) }.require { it.toDomain() }

    override suspend fun update(memberId: String, changes: BodyChanges) = patch(
        memberId,
        UpdateBodyRequest(
            heightCm = changes.heightCm,
            startWeightKg = changes.startWeightKg,
            currentWeightKg = changes.currentWeightKg,
            targetWeightKg = changes.targetWeightKg,
        ),
    )

    override suspend fun setAvatar(memberId: String, mediaId: String) = patch(memberId, UpdateBodyRequest(avatarMediaId = UUID.fromString(mediaId)))

    override suspend fun photos(memberId: String) =
        membership.send(memberId, write = false) { api.listMemberPhotos(UUID.fromString(memberId)) }
            .require { list -> PhotoList(list.items.map { it.toDomain() }, list.truncated) }

    override suspend fun addPhoto(memberId: String, mediaId: String, weightKg: BigDecimal?) =
        membership.send(memberId, write = true) { api.addMemberPhoto(UUID.fromString(memberId), AddPhotoRequest(UUID.fromString(mediaId), weightKg)) }
            .require { it.toDomain() }

    override suspend fun deletePhoto(memberId: String, photoId: String): DataResult<Unit> =
        when (val result = membership.send(memberId, write = true) { api.deleteMemberPhoto(UUID.fromString(memberId), UUID.fromString(photoId)) }) {
            is DataResult.Failure -> result
            is DataResult.Success -> DataResult.Success(Unit)
        }

    private suspend fun patch(memberId: String, request: UpdateBodyRequest) =
        membership.send(memberId, write = true) { api.updateMemberBody(UUID.fromString(memberId), request) }.require { it.toDomain() }
}

private fun ApiBody.toDomain() = BodyData(heightCm, startWeightKg, currentWeightKg, targetWeightKg, avatarMediaId?.toString(), avatarUrl?.toString())

private fun ApiPhoto.toDomain() = Photo(id.toString(), mediaId.toString(), takenAt.toInstant(), weightKg, url?.toString())
