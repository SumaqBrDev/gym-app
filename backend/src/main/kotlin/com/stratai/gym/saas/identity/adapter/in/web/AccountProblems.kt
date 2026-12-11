package com.stratai.gym.saas.identity.adapter.`in`.web

import com.stratai.gym.saas.identity.adapter.`in`.security.ProblemResponses
import com.stratai.gym.saas.identity.application.ManageUserException
import com.stratai.gym.saas.identity.application.PasswordException
import com.stratai.gym.saas.identity.application.ProvisioningException
import com.stratai.gym.saas.identity.application.RegistrationRateLimitedException
import com.stratai.gym.saas.identity.application.RegistrationUnavailableException
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.MissingRequestHeaderException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

/**
 * Maps the failures of the account endpoints to RFC 9457 problems with the stable `code` of the contract.
 * Details are fixed strings or messages the use cases wrote for callers: nothing of the request body (which can
 * hold a password) or of an exception is echoed back.
 */
@Order(Ordered.LOWEST_PRECEDENCE - 1)
@RestControllerAdvice(assignableTypes = [UserController::class, MeController::class, PlatformUserController::class, UserAdminController::class, MemberAdminController::class, RegistrationController::class])
class AccountProblems {

    @ExceptionHandler(
        AccessDeniedException::class, PasswordException.NotAllowed::class, ProvisioningException.NotAllowed::class,
        ManageUserException.NotAllowed::class,
    )
    fun forbidden() = problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "Forbidden")

    @ExceptionHandler(PasswordException.UserNotFound::class, ProvisioningException.GymNotFound::class, ManageUserException.NotFound::class)
    fun notFound() = problem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Not found")

    @ExceptionHandler(ManageUserException.Invalid::class)
    fun invalidUser(failure: ManageUserException.Invalid) =
        problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", failure.message)

    @ExceptionHandler(ManageUserException.Conflict::class)
    fun userConflict(failure: ManageUserException.Conflict) = problem(HttpStatus.CONFLICT, "CONFLICT", "Conflict", failure.message)

    @ExceptionHandler(MissingRequestHeaderException::class, HttpMessageNotReadableException::class, MethodArgumentTypeMismatchException::class)
    fun malformed() = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", "The request is malformed")

    @ExceptionHandler(ProvisioningException.Invalid::class)
    fun invalid(failure: ProvisioningException.Invalid) =
        problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", failure.message)

    @ExceptionHandler(ProvisioningException.UsernameTaken::class)
    fun usernameTaken() = problem(HttpStatus.CONFLICT, "USERNAME_TAKEN", "Username already taken")

    @ExceptionHandler(ProvisioningException.UsernameRejected::class)
    fun usernameRejected(failure: ProvisioningException.UsernameRejected) =
        problem(HttpStatus.UNPROCESSABLE_CONTENT, "USERNAME_REJECTED", "Username rejected", failure.message)

    @ExceptionHandler(ProvisioningException.PasswordRejected::class)
    fun registrationPasswordRejected() =
        problem(HttpStatus.UNPROCESSABLE_CONTENT, "PASSWORD_REJECTED", "Password rejected", "The password was not accepted; choose another one")

    /** One answer for every reason a gym does not take registrations, so a caller cannot tell them apart. */
    @ExceptionHandler(RegistrationUnavailableException::class)
    fun registrationUnavailable() = problem(HttpStatus.NOT_FOUND, "REGISTRATION_UNAVAILABLE", "Registration unavailable", "Registration is not available")

    @ExceptionHandler(ProvisioningException.QueueFull::class)
    fun registrationQueueFull() =
        problem(HttpStatus.CONFLICT, "REGISTRATION_QUEUE_FULL", "Registration queue full", "The gym has too many registrations awaiting approval; try again later")

    @ExceptionHandler(RegistrationRateLimitedException::class)
    fun registrationRateLimited(failure: RegistrationRateLimitedException): ResponseEntity<ProblemDetail> =
        problem(HttpStatus.TOO_MANY_REQUESTS, "REGISTRATION_RATE_LIMITED", "Too many registration attempts", failure.message)
            .also { it.headers.set(HttpHeaders.RETRY_AFTER, failure.retryAfterSeconds.toString()) }

    @ExceptionHandler(ProvisioningException.IdempotencyKeyReused::class)
    fun keyReused() = problem(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "Idempotency key reused", "The key was used for a different request")

    @ExceptionHandler(PasswordException.AccountNotActive::class)
    fun notActive() = problem(HttpStatus.CONFLICT, "CONFLICT", "Conflict", "The user's account is not active")

    @ExceptionHandler(PasswordException.ChangeSuperseded::class)
    fun changeSuperseded(failure: PasswordException.ChangeSuperseded) = problem(HttpStatus.CONFLICT, "CONFLICT", "Conflict", failure.message)

    @ExceptionHandler(PasswordException.PasswordRejected::class)
    fun passwordRejected(failure: PasswordException.PasswordRejected) =
        problem(HttpStatus.UNPROCESSABLE_CONTENT, "PASSWORD_REJECTED", "Password rejected", failure.message)

    @ExceptionHandler(PasswordException.CurrentPasswordInvalid::class)
    fun currentPasswordInvalid(failure: PasswordException.CurrentPasswordInvalid) =
        problem(HttpStatus.UNPROCESSABLE_CONTENT, "CURRENT_PASSWORD_INVALID", "Current password invalid", failure.message)

    @ExceptionHandler(PasswordException.TooManyAttempts::class)
    fun tooManyAttempts(failure: PasswordException.TooManyAttempts): ResponseEntity<ProblemDetail> =
        problem(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_PASSWORD_ATTEMPTS", "Too many password attempts", failure.message)
            .also { it.headers.set(HttpHeaders.RETRY_AFTER, failure.retryAfterSeconds.toString()) }

    @ExceptionHandler(ProvisioningException.GymMismatch::class)
    fun gymMismatch() = problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "Forbidden")

    @ExceptionHandler(ProvisioningException.Unavailable::class, PasswordException.Unavailable::class, ManageUserException.Unavailable::class)
    fun unavailable(): ResponseEntity<ProblemDetail> =
        problem(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "Service Unavailable", "A dependency is unavailable; retry")
            .also { it.headers.set(HttpHeaders.RETRY_AFTER, ProblemResponses.RETRY_AFTER_SECONDS) }

    private fun problem(status: HttpStatus, code: String, title: String, detail: String? = null): ResponseEntity<ProblemDetail> {
        val body = ProblemDetail.forStatus(status).apply {
            this.title = title
            detail?.let { this.detail = it }
            setProperty("code", code)
        }
        // Problems can describe a password operation; none of them may be stored by a cache or proxy.
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
            .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON).body(body)
    }
}
