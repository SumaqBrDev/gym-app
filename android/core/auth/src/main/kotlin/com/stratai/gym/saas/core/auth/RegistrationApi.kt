package com.stratai.gym.saas.core.auth

import com.stratai.gym.saas.core.network.di.RegistrationService
import com.stratai.gym.saas.core.network.api.model.RegistrationRequest
import com.stratai.gym.saas.core.network.session.ApiProblem
import java.io.IOException
import javax.inject.Inject
import okhttp3.ResponseBody

/** What the member typed, already normalized: gym code and username trimmed and lowercased, display name trimmed. */
data class NewRegistration(val gymCode: String, val username: String, val displayName: String, val password: String) {
    // The password must never reach a log through a data class dump.
    override fun toString() = "NewRegistration(gymCode=$gymCode, username=$username)"
}

/** The answer to a registration request, reduced to what the UI must tell the member. */
sealed interface RegistrationOutcome {
    /** `201` (created) or `200` (a retry of the same attempt): the account exists and awaits approval. */
    data object Registered : RegistrationOutcome

    /** Unknown code, registrations off, inactive or expired gym: deliberately one answer, so the cause is not leaked. */
    data object Unavailable : RegistrationOutcome

    /** The input failed server-side validation. */
    data object Invalid : RegistrationOutcome

    data object UsernameTaken : RegistrationOutcome

    /** The gym already holds as many open requests as it accepts. */
    data object QueueFull : RegistrationOutcome

    /** The attempt key was already used with different fields. */
    data object KeyReused : RegistrationOutcome

    data object PasswordRejected : RegistrationOutcome

    data object UsernameRejected : RegistrationOutcome

    /** Too many requests; [retryAfterSeconds] is the server hint when it sent a usable one. */
    data class RateLimited(val retryAfterSeconds: Long?) : RegistrationOutcome

    /** The service failed or answered something unexpected; [retryAfterSeconds] is the server hint when it sent one. */
    data class ServiceUnavailable(val retryAfterSeconds: Long?) : RegistrationOutcome

    /** No answer at all (no connection, timeout). The same key may be retried. */
    data object Failed : RegistrationOutcome
}

/**
 * Maps the answer of `POST /registrations` to an outcome. Any 200 or 201 is a registration whatever the body holds.
 * For errors the problem `code` decides, never the title or detail; anything unrecognized is a service problem.
 */
fun registrationOutcome(status: Int, body: String?, retryAfter: String?): RegistrationOutcome {
    if (status == 200 || status == 201) return RegistrationOutcome.Registered
    val code = body?.let(ApiProblem::parse)?.code
    val wait = retryAfter?.trim()?.toLongOrNull()?.takeIf { it > 0 }
    return when (status) {
        400 -> if (code == "VALIDATION_FAILED") RegistrationOutcome.Invalid else RegistrationOutcome.ServiceUnavailable(wait)
        404 -> RegistrationOutcome.Unavailable
        409 -> when (code) {
            "USERNAME_TAKEN" -> RegistrationOutcome.UsernameTaken
            "REGISTRATION_QUEUE_FULL" -> RegistrationOutcome.QueueFull
            "IDEMPOTENCY_KEY_REUSED" -> RegistrationOutcome.KeyReused
            else -> RegistrationOutcome.ServiceUnavailable(wait)
        }
        422 -> when (code) {
            "PASSWORD_REJECTED" -> RegistrationOutcome.PasswordRejected
            "USERNAME_REJECTED" -> RegistrationOutcome.UsernameRejected
            else -> RegistrationOutcome.ServiceUnavailable(wait)
        }
        429 -> RegistrationOutcome.RateLimited(wait)
        else -> RegistrationOutcome.ServiceUnavailable(wait)
    }
}

private const val MAX_ERROR_BODY_BYTES = 64L * 1024

/** At most a bounded prefix of an error body: a hostile or broken server must not make the app read without limit. */
internal fun ResponseBody?.boundedText(): String? = this?.source()?.let { source ->
    source.request(MAX_ERROR_BODY_BYTES)
    source.buffer.readUtf8(minOf(source.buffer.size, MAX_ERROR_BODY_BYTES))
}

/** The public registration call, behind an interface so view models are testable. */
interface RegistrationApi {
    /** [idempotencyKey] identifies one attempt: reuse it for retries of the same attempt, never across different data. */
    suspend fun register(idempotencyKey: String, registration: NewRegistration): RegistrationOutcome
}

class RetrofitRegistrationApi @Inject constructor(private val service: RegistrationService) : RegistrationApi {
    override suspend fun register(idempotencyKey: String, registration: NewRegistration): RegistrationOutcome = try {
        val response = service.register(
            idempotencyKey,
            RegistrationRequest(
                gymCode = registration.gymCode,
                username = registration.username,
                displayName = registration.displayName,
                password = registration.password,
            ),
        )
        // A success body is never read: the status alone says the account exists.
        val body = if (response.isSuccessful) null else response.errorBody().boundedText()
        response.body()?.close()
        response.errorBody()?.close()
        registrationOutcome(response.code(), body, response.headers()["Retry-After"])
    } catch (_: IOException) {
        RegistrationOutcome.Failed
    }
}
