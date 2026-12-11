package com.stratai.gym.saas.identity.adapter.`in`.web

import com.stratai.gym.saas.identity.application.ProvisioningException
import org.slf4j.LoggerFactory
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

/**
 * A gym that vanishes while a registration is in flight is refused like every other reason a gym takes no
 * registrations. Highest precedence, so it wins over the generic not-found mapping of [AccountProblems].
 */
@RestControllerAdvice(assignableTypes = [RegistrationController::class])
@Order(Ordered.HIGHEST_PRECEDENCE)
class RegistrationGymProblems {
    @ExceptionHandler(ProvisioningException.GymNotFound::class)
    fun gymNotFound() = AccountProblems().registrationUnavailable()
}

/**
 * What the public registration endpoint answers when nothing in [AccountProblems] does. Left unhandled, a failure here
 * would go to the container's error dispatch, which runs outside the registration chain and would be turned into a
 * 401 by the main one: a caller would see a misleading refusal instead of the real one. Lowest precedence, so every
 * specific handler wins. Details are fixed strings: nothing of the request or the exception is echoed back.
 */
@RestControllerAdvice(assignableTypes = [RegistrationController::class])
@Order(Ordered.LOWEST_PRECEDENCE)
class RegistrationFallbackProblems {

    @ExceptionHandler(HttpMediaTypeNotSupportedException::class)
    fun unsupportedMediaType() = problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "VALIDATION_FAILED", "Unsupported media type", "The body must be application/json")

    @ExceptionHandler(Exception::class)
    fun unexpected(failure: Exception): ResponseEntity<ProblemDetail> {
        // Class only: the message could quote the request, which holds a password.
        logger.error("Unexpected failure registering a member: {}", failure.javaClass.name)
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Internal error", null)
    }

    private fun problem(status: HttpStatus, code: String, title: String, detail: String?): ResponseEntity<ProblemDetail> {
        val body = ProblemDetail.forStatus(status).apply {
            this.title = title
            detail?.let { this.detail = it }
            setProperty("code", code)
        }
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body)
    }

    private companion object {
        val logger = LoggerFactory.getLogger(RegistrationFallbackProblems::class.java)
    }
}
