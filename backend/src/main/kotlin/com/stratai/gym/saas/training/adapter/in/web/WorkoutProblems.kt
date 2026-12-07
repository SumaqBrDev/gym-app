package com.stratai.gym.saas.training.adapter.`in`.web

import com.stratai.gym.saas.training.application.TrainingException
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
 * Maps the failures of the workout endpoints to RFC 9457 problems with the stable `code` of the contract. `LOG_DATE_NOT_ALLOWED`
 * is the code of its own schema, not of `ErrorCode`. Details are messages the use cases wrote for callers; nothing of the
 * request is echoed back.
 */
@RestControllerAdvice(assignableTypes = [WorkoutController::class, ProgressController::class])
class WorkoutProblems {

    @ExceptionHandler(TrainingException.NotAllowed::class, AccessDeniedException::class)
    fun forbidden() = problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "Forbidden")

    @ExceptionHandler(TrainingException.NotFound::class)
    fun notFound() = problem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Not found")

    @ExceptionHandler(TrainingException.LogDateNotAllowed::class)
    fun dateNotAllowed(failure: TrainingException.LogDateNotAllowed) =
        problem(HttpStatus.UNPROCESSABLE_CONTENT, "LOG_DATE_NOT_ALLOWED", "Log date not allowed", failure.message)

    @ExceptionHandler(WorkoutRequestInvalid::class)
    fun invalid(failure: WorkoutRequestInvalid) = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", failure.message)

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
