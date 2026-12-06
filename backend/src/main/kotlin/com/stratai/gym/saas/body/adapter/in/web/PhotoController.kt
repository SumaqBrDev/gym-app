package com.stratai.gym.saas.body.adapter.`in`.web

import com.stratai.gym.saas.body.application.AddPhotoUseCase
import com.stratai.gym.saas.body.application.BodyException
import com.stratai.gym.saas.body.application.DeletePhotoUseCase
import com.stratai.gym.saas.body.application.ListPhotosUseCase
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * Progress photos of a member (body-tracking). The member comes from the path, the gym from the caller's tenant; the use
 * cases decide who may read or write. Each photo carries a short-lived signed URL, so the answers are `no-store`.
 */
@RestController
class PhotoController(private val list: ListPhotosUseCase, private val add: AddPhotoUseCase, private val delete: DeletePhotoUseCase) {

    @GetMapping("/members/{id}/photos")
    fun photos(@PathVariable id: UUID): ResponseEntity<ProgressPhotoListResponse> {
        val photos = list.list(UserId(id))
        return noStore(HttpStatus.OK, ProgressPhotoListResponse(photos.items.map { it.toResponse() }, photos.truncated))
    }

    @PostMapping("/members/{id}/photos")
    fun addPhoto(@PathVariable id: UUID, @RequestBody request: AddPhotoRequest): ResponseEntity<ProgressPhotoResponse> {
        if (request.hasUnknownProperties()) throw BodyException.Invalid("The body can only have mediaId and weightKg")
        val mediaId = request.mediaId ?: throw BodyException.Invalid("mediaId is required")
        return noStore(HttpStatus.CREATED, add.add(UserId(id), mediaId, request.weightKg).toResponse())
    }

    @DeleteMapping("/members/{id}/photos/{photoId}")
    fun deletePhoto(@PathVariable id: UUID, @PathVariable photoId: UUID): ResponseEntity<Void> {
        delete.delete(UserId(id), photoId)
        return ResponseEntity.noContent().build()
    }

    private fun <T : Any> noStore(status: HttpStatus, body: T): ResponseEntity<T> = ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body)
}
