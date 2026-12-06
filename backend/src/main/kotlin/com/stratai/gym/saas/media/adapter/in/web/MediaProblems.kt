package com.stratai.gym.saas.media.adapter.`in`.web

import com.stratai.gym.saas.media.application.MediaException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

/**
 * Maps the failures of the media endpoints to RFC 9457 problems with the stable `code` of the contract. Details are
 * messages the use cases wrote for callers; nothing of the request (a signed URL is a credential) is echoed back.
 */
@RestControllerAdvice(assignableTypes = [MediaController::class])
class MediaProblems {

    @ExceptionHandler(MediaException.NotAllowed::class, AccessDeniedException::class)
    fun forbidden() = problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "Forbidden")

    @ExceptionHandler(MediaException.NotFound::class)
    fun notFound() = problem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Not found")

    @ExceptionHandler(MediaException.Invalid::class)
    fun invalid(failure: MediaException.Invalid) = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", failure.message)

    @ExceptionHandler(HttpMessageNotReadableException::class, MethodArgumentTypeMismatchException::class)
    fun malformed() = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", "The request is malformed")

    @ExceptionHandler(MediaException.UploadMissing::class)
    fun uploadMissing(failure: MediaException.UploadMissing) = problem(HttpStatus.CONFLICT, "CONFLICT", "Conflict", failure.message)

    @ExceptionHandler(MediaException.TooManyPending::class)
    fun tooManyPending(failure: MediaException.TooManyPending) =
        problem(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_PENDING_UPLOADS", "Too many pending uploads", failure.message)

    @ExceptionHandler(MediaException.Unavailable::class)
    fun unavailable(): ResponseEntity<ProblemDetail> =
        problem(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "Service Unavailable", "A dependency is unavailable; retry")
            .also { it.headers.set(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS) }

    private fun problem(status: HttpStatus, code: String, title: String, detail: String? = null): ResponseEntity<ProblemDetail> {
        val body = ProblemDetail.forStatus(status).apply {
            this.title = title
            detail?.let { this.detail = it }
            setProperty("code", code)
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body)
    }

    private companion object {
        const val RETRY_AFTER_SECONDS = "5"
    }
}
