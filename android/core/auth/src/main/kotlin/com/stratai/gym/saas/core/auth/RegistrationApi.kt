package com.stratai.gym.saas.core.auth

import com.stratai.gym.saas.core.network.api.IdentityApi
import com.stratai.gym.saas.core.network.api.model.RegistrationRequest
import com.stratai.gym.saas.core.network.session.ApiProblem
import java.io.IOException
import javax.inject.Inject
import kotlinx.serialization.SerializationException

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

    /** No answer, or a server error. The same key may be retried. */
    data object Failed : RegistrationOutcome
}

/** Maps the answer of `POST /registrations` to an outcome. The problem `code` decides, never the title or detail. */
fun registrationOutcome(status: Int, body: String?, retryAfter: String?): RegistrationOutcome {
    val code = body?.let(ApiProblem::parse)?.code
    return when (status) {
        200, 201 -> RegistrationOutcome.Registered
        400 -> if (code == "VALIDATION_FAILED") RegistrationOutcome.Invalid else RegistrationOutcome.Failed
        404 -> RegistrationOutcome.Unavailable
        409 -> when (code) {
            "USERNAME_TAKEN" -> RegistrationOutcome.UsernameTaken
            "REGISTRATION_QUEUE_FULL" -> RegistrationOutcome.QueueFull
            "IDEMPOTENCY_KEY_REUSED" -> RegistrationOutcome.KeyReused
            else -> RegistrationOutcome.Failed
        }
        422 -> when (code) {
            "PASSWORD_REJECTED" -> RegistrationOutcome.PasswordRejected
            "USERNAME_REJECTED" -> RegistrationOutcome.UsernameRejected
            else -> RegistrationOutcome.Failed
        }
        429 -> RegistrationOutcome.RateLimited(retryAfter?.trim()?.toLongOrNull()?.takeIf { it > 0 })
        else -> RegistrationOutcome.Failed
    }
}

/** The public registration call, behind an interface so view models are testable. */
interface RegistrationApi {
    /** [idempotencyKey] identifies one attempt: reuse it for retries of the same attempt, never across different data. */
    suspend fun register(idempotencyKey: String, registration: NewRegistration): RegistrationOutcome
}

class RetrofitRegistrationApi @Inject constructor(private val identity: IdentityApi) : RegistrationApi {
    override suspend fun register(idempotencyKey: String, registration: NewRegistration): RegistrationOutcome = try {
        val response = identity.registerMember(
            idempotencyKey,
            RegistrationRequest(
                gymCode = registration.gymCode,
                username = registration.username,
                displayName = registration.displayName,
                password = registration.password,
            ),
        )
        registrationOutcome(response.code(), response.errorBody()?.string(), response.headers()["Retry-After"])
    } catch (_: IOException) {
        RegistrationOutcome.Failed
    } catch (_: SerializationException) {
        RegistrationOutcome.Failed
    }
}
