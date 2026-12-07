package com.stratai.gym.saas.core.auth

import com.stratai.gym.saas.core.network.api.IdentityApi
import com.stratai.gym.saas.core.network.api.model.ChangePasswordRequest
import com.stratai.gym.saas.core.network.api.model.Me
import com.stratai.gym.saas.core.network.api.model.Role
import com.stratai.gym.saas.core.network.session.ApiProblem
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.serialization.SerializationException

/** How long a member's membership runs and whether the server judged it over, on the calendar of the gym. */
data class Membership(val validUntil: LocalDate, val expired: Boolean)

/** The signed-in user's profile and branding, as `/me` reports it. Ids are opaque strings. */
data class Profile(
    val userId: String,
    val role: Role,
    /** BCP 47 tag of the gym language: `es`, `en` or `pt-BR`. */
    val locale: String,
    val gymId: String?,
    val gymName: String?,
    val logoMediaId: String?,
    /** Signed, short-lived, a credential: never log it and never use it as a cache key. */
    val logoUrl: String?,
    val mustChangePassword: Boolean,
    /** Only a member has one, and only a server that reports it (`/me` gained it after the first release). */
    val membership: Membership? = null,
    /** The program a member follows, as of the last `/me`; the training screen re-checks it against `/today`. */
    val activeProgramId: String? = null,
) {
    /** Only members and trainers use the mobile app; admins work in the web panel. */
    val usesMobileApp: Boolean get() = role == Role.MEMBER || role == Role.TRAINER
}

sealed interface PasswordChangeOutcome {
    data object Success : PasswordChangeOutcome

    data object CurrentPasswordInvalid : PasswordChangeOutcome

    data object PasswordRejected : PasswordChangeOutcome

    /** An administrator reset the password while the change ran: the user must change it again. */
    data object Conflict : PasswordChangeOutcome

    /** The per-user attempt limit was reached: the user must wait before trying again. */
    data object TooManyAttempts : PasswordChangeOutcome

    data object Failed : PasswordChangeOutcome
}

/** Maps the answer of `POST /me/password` to an outcome; the problem body decides the 422 variant. */
fun passwordChangeOutcome(status: Int, body: String?): PasswordChangeOutcome = when (status) {
    204 -> PasswordChangeOutcome.Success
    409 -> PasswordChangeOutcome.Conflict
    429 -> PasswordChangeOutcome.TooManyAttempts
    422 -> when (body?.let(ApiProblem::parse)?.code) {
        "CURRENT_PASSWORD_INVALID" -> PasswordChangeOutcome.CurrentPasswordInvalid
        "PASSWORD_REJECTED" -> PasswordChangeOutcome.PasswordRejected
        else -> PasswordChangeOutcome.Failed
    }
    else -> PasswordChangeOutcome.Failed
}

/** Account calls the sign-in flow needs, behind an interface so view models are testable. */
interface AccountApi {
    /** The profile, or null when it could not be loaded (a blocking response is also published as a session event). */
    suspend fun me(): Profile?

    suspend fun changePassword(currentPassword: String, newPassword: String): PasswordChangeOutcome
}

class RetrofitAccountApi @Inject constructor(private val identity: IdentityApi) : AccountApi {
    override suspend fun me(): Profile? = try {
        identity.getMe().takeIf { it.isSuccessful }?.body()?.toProfile()
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    override suspend fun changePassword(currentPassword: String, newPassword: String): PasswordChangeOutcome = try {
        val response = identity.changeMyPassword(ChangePasswordRequest(currentPassword, newPassword))
        passwordChangeOutcome(response.code(), response.errorBody()?.string())
    } catch (_: IOException) {
        PasswordChangeOutcome.Failed
    }
}

internal fun Me.toProfile() = Profile(
    userId = id.toString(),
    role = role,
    locale = locale.value,
    gymId = gymId?.toString(),
    gymName = gym?.name,
    logoMediaId = gym?.logoMediaId?.toString(),
    logoUrl = gym?.logoUrl?.toString(),
    mustChangePassword = flags?.mustChangePassword ?: false,
    membership = membership?.let { Membership(it.validUntil, it.expired) },
    activeProgramId = activeProgramId?.toString(),
)
