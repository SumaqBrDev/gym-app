package com.stratai.gym.saas.media.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.application.CompleteMediaUploadUseCase
import com.stratai.gym.saas.media.application.MediaException
import com.stratai.gym.saas.media.application.MediaUpload
import com.stratai.gym.saas.media.application.RequestMediaUploadUseCase
import com.stratai.gym.saas.media.domain.MediaObject
import com.stratai.gym.saas.media.domain.MediaStatus
import java.time.Instant
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** Body of `POST /media/uploads`; mirrors `CreateMediaUploadRequest`. Any property it does not declare is remembered and refused. */
class CreateMediaUploadRequest(val purpose: MediaPurpose, val contentType: String, val sizeBytes: Long) {
    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    @Suppress("UNUSED_PARAMETER")
    private fun unknown(name: String, value: Any?) {
        unknownProperties++
    }

    fun hasUnknownProperties() = unknownProperties > 0
}

/** Response of `POST /media/uploads`; mirrors `MediaUpload`. [uploadUrl] is a credential: it is never logged. */
data class MediaUploadResponse(val id: UUID, val uploadUrl: String, val expiresAt: Instant, val headers: Map<String, String>) {
    override fun toString() = "MediaUploadResponse(id=$id)"
}

/** Response of `POST /media/uploads/{id}:complete`; mirrors the `Media` schema. */
data class MediaResponse(val id: UUID, val purpose: MediaPurpose, val status: MediaStatus, val contentType: String, val sizeBytes: Long)

/**
 * Presigned uploads to the private bucket (exercise-catalog: Media upload and access). The file never goes through
 * the API: the client gets a signed URL, uploads straight to the storage and then completes the upload here.
 */
@RestController
class MediaController(private val requestUpload: RequestMediaUploadUseCase, private val completeUpload: CompleteMediaUploadUseCase) {

    @PostMapping("/media/uploads")
    fun create(@RequestBody request: CreateMediaUploadRequest): ResponseEntity<MediaUploadResponse> {
        if (request.hasUnknownProperties()) throw MediaException.Invalid("The body must be exactly {purpose, contentType, sizeBytes}")
        return ResponseEntity.status(HttpStatus.CREATED).body(requestUpload.request(request.purpose, request.contentType, request.sizeBytes).toResponse())
    }

    @PostMapping("/media/uploads/{id}:complete")
    fun complete(@PathVariable id: UUID): MediaResponse = completeUpload.complete(id).toResponse()

    private fun MediaUpload.toResponse() = MediaUploadResponse(media.id, upload.url, upload.expiresAt, upload.headers)

    private fun MediaObject.toResponse() = MediaResponse(id, purpose, status, contentType, sizeBytes)
}
