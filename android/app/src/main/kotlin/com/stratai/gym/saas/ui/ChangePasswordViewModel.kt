package com.stratai.gym.saas.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.auth.AccountApi
import com.stratai.gym.saas.core.auth.AuthFacade
import com.stratai.gym.saas.core.auth.PasswordChangeOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ChangePasswordError { MISMATCH, LENGTH, CURRENT_INVALID, REJECTED, CONFLICT, TOO_MANY_ATTEMPTS, UNAVAILABLE }

data class ChangePasswordUiState(
    val current: String = "",
    val new: String = "",
    val confirm: String = "",
    val loading: Boolean = false,
    val error: ChangePasswordError? = null,
)

/** Forces the first password change. The backend revokes every session on success, so the app then signs out. */
@HiltViewModel
class ChangePasswordViewModel @Inject constructor(
    private val account: AccountApi,
    private val auth: AuthFacade,
) : ViewModel() {
    private val mutable = MutableStateFlow(ChangePasswordUiState())
    val state: StateFlow<ChangePasswordUiState> = mutable.asStateFlow()

    fun onCurrentChange(value: String) = mutable.update { it.copy(current = value, error = null) }

    fun onNewChange(value: String) = mutable.update { it.copy(new = value, error = null) }

    fun onConfirmChange(value: String) = mutable.update { it.copy(confirm = value, error = null) }

    fun submit() {
        val form = mutable.value
        if (form.loading) return
        val invalid = when {
            form.new != form.confirm -> ChangePasswordError.MISMATCH
            form.new.length !in PASSWORD_LENGTH -> ChangePasswordError.LENGTH
            else -> null
        }
        if (invalid != null) {
            mutable.update { it.copy(error = invalid) }
            return
        }
        mutable.update { it.copy(current = "", new = "", confirm = "", loading = true, error = null) }
        viewModelScope.launch {
            val outcome = account.changePassword(form.current, form.new)
            mutable.update { it.copy(loading = false, error = outcome.toError()) }
            if (outcome == PasswordChangeOutcome.Success) auth.signOut()
        }
    }

    private fun PasswordChangeOutcome.toError(): ChangePasswordError? = when (this) {
        PasswordChangeOutcome.Success -> null
        PasswordChangeOutcome.CurrentPasswordInvalid -> ChangePasswordError.CURRENT_INVALID
        PasswordChangeOutcome.PasswordRejected -> ChangePasswordError.REJECTED
        PasswordChangeOutcome.Conflict -> ChangePasswordError.CONFLICT
        PasswordChangeOutcome.TooManyAttempts -> ChangePasswordError.TOO_MANY_ATTEMPTS
        PasswordChangeOutcome.Failed -> ChangePasswordError.UNAVAILABLE
    }

    private companion object {
        val PASSWORD_LENGTH = 8..128
    }
}
