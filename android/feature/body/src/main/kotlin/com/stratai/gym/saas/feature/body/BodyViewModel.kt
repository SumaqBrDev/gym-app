package com.stratai.gym.saas.feature.body

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.data.BodyData
import com.stratai.gym.saas.core.data.BodyField
import com.stratai.gym.saas.core.data.BodyInput
import com.stratai.gym.saas.core.data.BodyRepository
import com.stratai.gym.saas.core.data.BodyRules
import com.stratai.gym.saas.core.data.CurrentMember
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.DraftResult
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FieldError
import com.stratai.gym.saas.core.data.MediaUploader
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Photo
import com.stratai.gym.saas.core.data.PhotoWeight
import com.stratai.gym.saas.core.data.PhotoPreparer
import com.stratai.gym.saas.core.data.PrepareResult
import com.stratai.gym.saas.core.data.UploadPurpose
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class BodyStatus { LOADING, FAILED, READY }

enum class UploadStage { PREPARING, UPLOADING, SAVING }

/** [progress] is 0 to 1 and only meaningful while [stage] is [UploadStage.UPLOADING]. */
data class UploadState(val stage: UploadStage, val progress: Float = 0f)

/** One-off feedback for the screen to show and dismiss. */
enum class BodyMessage { SAVED, MEMBERSHIP_EXPIRED, NETWORK, SERVER, TOO_MANY_UPLOADS, PHOTO_TOO_LARGE, PHOTO_UNREADABLE, PHOTO_UNPROCESSABLE, FILE_REJECTED, UPLOAD_EXPIRED, UPLOAD_INCOMPLETE, FAILED }

data class BodyUiState(
    val status: BodyStatus = BodyStatus.LOADING,
    val saved: BodyData? = null,
    val input: BodyInput = BodyInput("", "", "", ""),
    val errors: Map<BodyField, FieldError> = emptyMap(),
    val saving: Boolean = false,
    val photos: List<Photo> = emptyList(),
    val photosTruncated: Boolean = false,
    val photoWeight: String = "",
    val photoWeightError: FieldError? = null,
    val upload: UploadState? = null,
    val pendingDelete: Photo? = null,
    val message: BodyMessage? = null,
    val readOnly: Boolean = false,
)

/**
 * The member's measurements, avatar and progress photos. It lives in the member scope: when the scope is cleared the
 * view model scope ends, which cancels a running upload and removes its temporary file. The expired flag only
 * shows a banner; the server decides on every write.
 */
@HiltViewModel
class BodyViewModel @Inject constructor(
    private val repository: BodyRepository,
    private val uploader: MediaUploader,
    private val preparer: PhotoPreparer,
    private val currentMember: CurrentMember,
    private val membership: MembershipStatus,
) : ViewModel() {
    private val mutable = MutableStateFlow(BodyUiState())
    val state: StateFlow<BodyUiState> = mutable.asStateFlow()

    /**
     * Pictures whose signed URL was already refreshed after a load error, so a broken one cannot loop. A full
     * [refresh] or a reload that was not caused by a load error empties it: URLs expire again, so a picture may ask again.
     */
    private val refreshed = mutableSetOf<String>()

    init {
        currentMember.id()?.let { member ->
            viewModelScope.launch { membership.isExpired(member).collect { expired -> mutable.update { it.copy(readOnly = expired) } } }
        }
        refresh()
    }

    /** Loads the measurements and the photos. The form is only filled from the first answer, so edits survive a reload. */
    fun refresh() {
        val member = currentMember.id()
        if (member == null) {
            mutable.update { it.copy(status = BodyStatus.FAILED) }
            return
        }
        if (mutable.value.status == BodyStatus.FAILED) mutable.update { it.copy(status = BodyStatus.LOADING) }
        refreshed.clear()
        viewModelScope.launch {
            when (val body = repository.body(member)) {
                is DataResult.Success -> mutable.update { current ->
                    val first = current.status != BodyStatus.READY
                    current.copy(status = BodyStatus.READY, saved = body.value, input = if (first) body.value.toInput() else current.input)
                }
                is DataResult.Failure -> mutable.update { if (it.status == BodyStatus.READY) it else it.copy(status = BodyStatus.FAILED) }
            }
            loadPhotos(member)
        }
    }

    private suspend fun loadPhotos(member: String, afterImageError: Boolean = false) {
        val photos = repository.photos(member)
        if (photos is DataResult.Success) {
            if (!afterImageError) refreshed.clear()
            mutable.update { it.copy(photos = photos.value.items, photosTruncated = photos.value.truncated) }
        }
    }

    fun onInput(field: BodyField, text: String) = mutable.update { current ->
        val input = when (field) {
            BodyField.HEIGHT -> current.input.copy(height = text)
            BodyField.START_WEIGHT -> current.input.copy(start = text)
            BodyField.CURRENT_WEIGHT -> current.input.copy(current = text)
            BodyField.TARGET_WEIGHT -> current.input.copy(target = text)
        }
        current.copy(input = input, errors = current.errors - field)
    }

    fun onPhotoWeight(text: String) = mutable.update { it.copy(photoWeight = text, photoWeightError = null) }

    /** Validates like the server and sends only the fields that differ from what is saved. */
    fun save() {
        val member = currentMember.id() ?: return
        val current = mutable.value
        val saved = current.saved ?: return
        if (current.saving) return
        when (val draft = BodyRules.validate(saved, current.input)) {
            is DraftResult.Invalid -> mutable.update { it.copy(errors = draft.errors) }
            is DraftResult.Valid -> {
                if (draft.changes.isEmpty) return
                mutable.update { it.copy(saving = true, errors = emptyMap()) }
                viewModelScope.launch {
                    when (val result = repository.update(member, draft.changes)) {
                        is DataResult.Success -> mutable.update {
                            it.copy(saving = false, saved = result.value, input = result.value.toInput(), message = BodyMessage.SAVED)
                        }
                        is DataResult.Failure -> mutable.update { it.copy(saving = false, message = result.reason.toMessage()) }
                    }
                }
            }
        }
    }

    /** Uploads the picked picture as a progress photo with the optional weight typed above the picker. */
    fun addPhoto(source: String) {
        val weight = when (val parsed = BodyRules.photoWeight(mutable.value.photoWeight)) {
            PhotoWeight.Absent -> null
            is PhotoWeight.Valid -> parsed.kg
            is PhotoWeight.Rejected -> {
                mutable.update { it.copy(photoWeightError = parsed.error) }
                return
            }
        }
        upload(source, UploadPurpose.PROGRESS_PHOTO) { member, mediaId ->
            when (val added = repository.addPhoto(member, mediaId, weight)) {
                is DataResult.Failure -> fail(added.reason)
                is DataResult.Success -> {
                    mutable.update { it.copy(photoWeight = "") }
                    loadPhotos(member)
                }
            }
        }
    }

    /** Uploads the picked picture and makes it the avatar, replacing the current one. */
    fun setAvatar(source: String) = upload(source, UploadPurpose.AVATAR) { member, mediaId ->
        when (val body = repository.setAvatar(member, mediaId)) {
            is DataResult.Failure -> fail(body.reason)
            is DataResult.Success -> mutable.update { it.copy(saved = body.value) }
        }
    }

    /**
     * Prepare, upload, then [register] the media. One transfer at a time. The prepared file is deleted however this
     * ends, including when the scope is cleared in the middle of it.
     */
    private fun upload(source: String, purpose: UploadPurpose, register: suspend (String, String) -> Unit) {
        val member = currentMember.id() ?: return
        if (mutable.value.upload != null) return
        mutable.update { it.copy(upload = UploadState(UploadStage.PREPARING)) }
        viewModelScope.launch {
            try {
                val image = when (val prepared = preparer.prepare(source, purpose)) {
                    is PrepareResult.Ready -> prepared.image
                    PrepareResult.TooLarge -> return@launch showMessage(BodyMessage.PHOTO_TOO_LARGE)
                    PrepareResult.Unreadable -> return@launch showMessage(BodyMessage.PHOTO_UNREADABLE)
                    PrepareResult.TooLargeToProcess -> return@launch showMessage(BodyMessage.PHOTO_UNPROCESSABLE)
                }
                try {
                    mutable.update { it.copy(upload = UploadState(UploadStage.UPLOADING)) }
                    val mediaId = when (val sent = uploader.upload(member, purpose, image) { p -> mutable.update { it.copy(upload = UploadState(UploadStage.UPLOADING, p)) } }) {
                        is DataResult.Failure -> return@launch fail(sent.reason)
                        is DataResult.Success -> sent.value
                    }
                    mutable.update { it.copy(upload = UploadState(UploadStage.SAVING)) }
                    register(member, mediaId)
                } finally {
                    image.file.delete()
                }
            } finally {
                mutable.update { it.copy(upload = null) }
            }
        }
    }

    fun askDelete(photoId: String) = mutable.update { current -> current.copy(pendingDelete = current.photos.firstOrNull { it.id == photoId }) }

    fun cancelDelete() = mutable.update { it.copy(pendingDelete = null) }

    fun confirmDelete() {
        val member = currentMember.id() ?: return
        val photo = mutable.value.pendingDelete ?: return
        mutable.update { it.copy(pendingDelete = null) }
        viewModelScope.launch {
            when (val result = repository.deletePhoto(member, photo.id)) {
                is DataResult.Success -> mutable.update { current -> current.copy(photos = current.photos.filterNot { it.id == photo.id }) }
                is DataResult.Failure -> fail(result.reason)
            }
        }
    }

    /**
     * A picture failed to load, most likely because its signed URL expired. Reloads the URLs, once per picture, so a
     * picture that is simply broken does not loop.
     */
    fun onImageError(mediaId: String) {
        val member = currentMember.id() ?: return
        if (!refreshed.add(mediaId)) return
        viewModelScope.launch {
            if (mediaId == mutable.value.saved?.avatarMediaId) {
                (repository.body(member) as? DataResult.Success)?.let { body -> mutable.update { it.copy(saved = body.value) } }
            } else {
                loadPhotos(member, afterImageError = true)
            }
        }
    }

    fun dismissMessage() = mutable.update { it.copy(message = null) }

    private fun fail(reason: FailureReason) = showMessage(reason.toMessage())

    private fun showMessage(message: BodyMessage) = mutable.update { it.copy(message = message) }
}

private fun BodyData.toInput() = BodyInput(heightCm.text(), startWeightKg.text(), currentWeightKg.text(), targetWeightKg.text())

private fun BigDecimal?.text(): String = this?.stripTrailingZeros()?.toPlainString() ?: ""

private fun FailureReason.toMessage() = when (this) {
    FailureReason.MEMBERSHIP_EXPIRED -> BodyMessage.MEMBERSHIP_EXPIRED
    FailureReason.NETWORK -> BodyMessage.NETWORK
    FailureReason.SERVER -> BodyMessage.SERVER
    FailureReason.TOO_MANY_PENDING_UPLOADS -> BodyMessage.TOO_MANY_UPLOADS
    FailureReason.PAYLOAD_TOO_LARGE -> BodyMessage.PHOTO_TOO_LARGE
    FailureReason.BAD_REQUEST -> BodyMessage.FILE_REJECTED
    FailureReason.UPLOAD_LINK_EXPIRED -> BodyMessage.UPLOAD_EXPIRED
    FailureReason.CONFLICT -> BodyMessage.UPLOAD_INCOMPLETE
    FailureReason.LOG_DATE_NOT_ALLOWED, FailureReason.TOO_MANY_PROGRAMS, FailureReason.NOT_FOUND, FailureReason.OTHER -> BodyMessage.FAILED
}
