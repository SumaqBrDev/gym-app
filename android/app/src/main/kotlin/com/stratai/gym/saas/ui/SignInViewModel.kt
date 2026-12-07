package com.stratai.gym.saas.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.auth.AuthFacade
import com.stratai.gym.saas.core.auth.LoginIdentifier
import com.stratai.gym.saas.core.auth.SignInOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SignInError { MISSING_FIELDS, INVALID, TOO_MANY_REQUESTS, CONTACT_ADMINISTRATOR, UNAVAILABLE }

data class SignInUiState(
    val gymCode: String = "",
    val username: String = "",
    val password: String = "",
    val loading: Boolean = false,
    val error: SignInError? = null,
)

/** Drives the sign-in form. On success nothing happens here: the session manager notices the new session and routes. */
@HiltViewModel
class SignInViewModel @Inject constructor(private val auth: AuthFacade) : ViewModel() {
    private val mutable = MutableStateFlow(SignInUiState())
    val state: StateFlow<SignInUiState> = mutable.asStateFlow()

    fun onGymCodeChange(value: String) = mutable.update { it.copy(gymCode = value, error = null) }

    fun onUsernameChange(value: String) = mutable.update { it.copy(username = value, error = null) }

    fun onPasswordChange(value: String) = mutable.update { it.copy(password = value, error = null) }

    fun submit() {
        val form = mutable.value
        if (form.loading) return
        val identifier = LoginIdentifier.compose(form.gymCode, form.username)
        if (identifier == null) {
            mutable.update { it.copy(error = SignInError.MISSING_FIELDS) }
            return
        }
        // The password leaves the UI state before the network call, so it is never kept longer than needed.
        mutable.update { it.copy(password = "", loading = true, error = null) }
        viewModelScope.launch {
            val outcome = auth.signIn(identifier, form.password)
            mutable.update { it.copy(loading = false, error = outcome.toError()) }
        }
    }

    private fun SignInOutcome.toError(): SignInError? = when (this) {
        SignInOutcome.Success -> null
        SignInOutcome.InvalidCredentials -> SignInError.INVALID
        SignInOutcome.TooManyRequests -> SignInError.TOO_MANY_REQUESTS
        SignInOutcome.ContactAdministrator -> SignInError.CONTACT_ADMINISTRATOR
        SignInOutcome.Unavailable -> SignInError.UNAVAILABLE
    }
}
