package com.stratai.gym.saas.body.adapter.`in`.web

import com.stratai.gym.saas.body.application.BodyException
import org.springframework.dao.DuplicateKeyException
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
 * Maps the failures of the body endpoints to RFC 9457 problems with the stable `code` of the contract. Details are
 * messages the use cases wrote for callers; nothing of the request is echoed back.
 */
@RestControllerAdvice(assignableTypes = [BodyController::class, PhotoController::class])
class BodyProblems {

    @ExceptionHandler(BodyException.NotAllowed::class, AccessDeniedException::class)
    fun forbidden() = problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "Forbidden")

    @ExceptionHandler(BodyException.NotFound::class)
    fun notFound() = problem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Not found")

    @ExceptionHandler(BodyException.Invalid::class)
    fun invalid(failure: BodyException.Invalid) = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", failure.message)

    /** Two requests attached the same media at once; the second lost the unique key. */
    @ExceptionHandler(DuplicateKeyException::class)
    fun duplicate() = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", "mediaId is already used by a photo")

    @ExceptionHandler(HttpMessageNotReadableException::class, MethodArgumentTypeMismatchException::class)
    fun malformed() = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", "The request is malformed")

    private fun problem(status: HttpStatus, code: String, title: String, detail: String? = null): ResponseEntity<ProblemDetail> {
        val body = ProblemDetail.forStatus(status).apply {
            this.title = title
            detail?.let { this.detail = it }
            setProperty("code", code)
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body)
    }
}
