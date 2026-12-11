package com.stratai.gym.saas.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.auth.AuthFacade
import com.stratai.gym.saas.core.auth.LoginIdentifier
import com.stratai.gym.saas.core.auth.NewRegistration
import com.stratai.gym.saas.core.auth.RegistrationApi
import com.stratai.gym.saas.core.auth.RegistrationOutcome
import com.stratai.gym.saas.core.auth.SignInOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class RegisterError {
    MISSING_FIELDS,
    USERNAME_FORMAT,
    DISPLAY_NAME_INVALID,
    PASSWORD_LENGTH,
    GYM_UNAVAILABLE,
    USERNAME_TAKEN,
    QUEUE_FULL,
    INVALID,
    PASSWORD_REJECTED,
    USERNAME_REJECTED,
    RATE_LIMITED,
    CHANGED_TRY_AGAIN,
    /** No answer at all: a connection problem. */
    UNAVAILABLE,

    /** The service answered with a failure: not the member's connection. */
    SERVICE_UNAVAILABLE,

    /** The request was sent but the automatic sign-in failed: the member can sign in by hand. */
    SIGN_IN_FAILED,
}

data class RegisterUiState(
    val gymCode: String = "",
    val username: String = "",
    val displayName: String = "",
    val password: String = "",
    val loading: Boolean = false,
    val error: RegisterError? = null,
    /** Whole minutes to wait, set with [RegisterError.RATE_LIMITED] or [RegisterError.SERVICE_UNAVAILABLE] when the server said how long. */
    val retryAfterMinutes: Int? = null,
    /** The server accepted the request: a retry only signs in again, with the password that was registered. */
    val registered: Boolean = false,
) {
    // The password must never reach a log through a data class dump.
    override fun toString() = "RegisterUiState(gymCode=$gymCode, username=$username, loading=$loading, error=$error, registered=$registered)"
}

/**
 * Drives the self-registration form. Every attempt has one random idempotency key, reused when the same request is
 * retried and replaced as soon as the gym code, username or display name change (the server refuses a key reused with
 * other data). The password is not part of that identity: a retry may carry a new one. After the request is accepted
 * the member is signed in with the credentials just chosen; the session manager then takes over and routes.
 */
@HiltViewModel
class RegisterViewModel @Inject constructor(
    private val registration: RegistrationApi,
    private val auth: AuthFacade,
) : ViewModel() {
    private val mutable = MutableStateFlow(RegisterUiState())
    val state: StateFlow<RegisterUiState> = mutable.asStateFlow()

    private var attemptKey: String? = null

    /** Replaceable in tests so the key can be asserted. */
    internal var newKey: () -> String = { UUID.randomUUID().toString() }

    fun onGymCodeChange(value: String) = editIdentity { it.copy(gymCode = value) }

    fun onUsernameChange(value: String) = editIdentity { it.copy(username = value) }

    fun onDisplayNameChange(value: String) = editIdentity { it.copy(displayName = value) }

    /** Ignored once the request was accepted: the password to sign in with is the one that was registered. */
    fun onPasswordChange(value: String) = mutable.update {
        if (it.registered) it else it.copy(password = value, error = null, retryAfterMinutes = null)
    }

    /** Forgets everything typed and the attempt key, for when the member leaves the form. */
    fun reset() {
        attemptKey = null
        mutable.value = RegisterUiState()
    }

    fun submit() {
        val form = mutable.value
        if (form.loading) return
        val gymCode = form.gymCode.trim().lowercase(Locale.ROOT)
        val username = form.username.trim().lowercase(Locale.ROOT)
        val displayName = form.displayName.trim()
        val invalid = validate(gymCode, username, displayName, form.password)
        if (invalid != null) {
            mutable.update { it.copy(error = invalid, retryAfterMinutes = null) }
            return
        }
        mutable.update { it.copy(loading = true, error = null, retryAfterMinutes = null) }
        if (form.registered) {
            // Already accepted: only the sign-in is retried, never the request.
            viewModelScope.launch { signIn(gymCode, username, form.password) }
            return
        }
        val key = attemptKey ?: newKey().also { attemptKey = it }
        viewModelScope.launch {
            val outcome = registration.register(key, NewRegistration(gymCode, username, displayName, form.password))
            if (outcome == RegistrationOutcome.Registered) {
                mutable.update { it.copy(registered = true) }
                signIn(gymCode, username, form.password)
            } else {
                fail(outcome)
            }
        }
    }

    /** A new identity is a new attempt: the key and the accepted state belong to the old one. */
    private fun editIdentity(change: (RegisterUiState) -> RegisterUiState) {
        attemptKey = null
        mutable.update { change(it).copy(error = null, retryAfterMinutes = null, registered = false) }
    }

    private suspend fun signIn(gymCode: String, username: String, password: String) {
        val identifier = LoginIdentifier.compose(gymCode, username)
        val outcome = if (identifier == null) SignInOutcome.InvalidCredentials else auth.signIn(identifier, password)
        if (outcome == SignInOutcome.Success) {
            // Done: the session manager routes from here, and nothing typed is kept (password included).
            reset()
        } else {
            // The password stays, so the next tap signs in again without sending the request twice.
            mutable.update { it.copy(loading = false, error = RegisterError.SIGN_IN_FAILED) }
        }
    }

    private fun fail(outcome: RegistrationOutcome) {
        if (outcome == RegistrationOutcome.KeyReused) attemptKey = null
        val seconds = when (outcome) {
            is RegistrationOutcome.RateLimited -> outcome.retryAfterSeconds
            is RegistrationOutcome.ServiceUnavailable -> outcome.retryAfterSeconds
            else -> null
        }
        val minutes = seconds?.let { ((it + 59) / 60).toInt().coerceAtLeast(1) }
        mutable.update { it.copy(loading = false, error = outcome.toError(), retryAfterMinutes = minutes) }
    }

    // PASSWORD_LENGTH and USERNAME below mirror the OpenAPI schema (RegistrationRequest); keep them in step with it.
    private fun validate(gymCode: String, username: String, displayName: String, password: String): RegisterError? = when {
        gymCode.isEmpty() || username.isEmpty() || displayName.isEmpty() || password.isEmpty() -> RegisterError.MISSING_FIELDS
        !USERNAME.matches(username) -> RegisterError.USERNAME_FORMAT
        displayName.length > MAX_DISPLAY_NAME || displayName.any { it.isISOControl() } -> RegisterError.DISPLAY_NAME_INVALID
        password.length !in PASSWORD_LENGTH -> RegisterError.PASSWORD_LENGTH
        else -> null
    }

    private fun RegistrationOutcome.toError(): RegisterError = when (this) {
        RegistrationOutcome.Registered -> error("A registered outcome is not an error")
        RegistrationOutcome.Unavailable -> RegisterError.GYM_UNAVAILABLE
        RegistrationOutcome.Invalid -> RegisterError.INVALID
        RegistrationOutcome.UsernameTaken -> RegisterError.USERNAME_TAKEN
        RegistrationOutcome.QueueFull -> RegisterError.QUEUE_FULL
        RegistrationOutcome.KeyReused -> RegisterError.CHANGED_TRY_AGAIN
        RegistrationOutcome.PasswordRejected -> RegisterError.PASSWORD_REJECTED
        RegistrationOutcome.UsernameRejected -> RegisterError.USERNAME_REJECTED
        is RegistrationOutcome.RateLimited -> RegisterError.RATE_LIMITED
        is RegistrationOutcome.ServiceUnavailable -> RegisterError.SERVICE_UNAVAILABLE
        RegistrationOutcome.Failed -> RegisterError.UNAVAILABLE
    }

    private companion object {
        /** The contract's username rule: 3 to 30 lowercase letters, digits and inner hyphens. */
        val USERNAME = Regex("^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$")
        const val MAX_DISPLAY_NAME = 100
        val PASSWORD_LENGTH = 8..128
    }
}
