package com.stratai.gym.saas.ui

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.designsystem.GymButton
import com.stratai.gym.saas.core.designsystem.GymTextField
import com.stratai.gym.saas.core.i18n.R

/** Self-registration form, laid out like the sign-in screen. [onBack] returns to sign-in. */
@Composable
fun RegisterScreen(onBack: () -> Unit, viewModel: RegisterViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val error = state.error
    val errorText = error?.let { stringResource(it.message(state.retryAfterMinutes), *listOfNotNull(state.retryAfterMinutes).toTypedArray()) }
    fun fieldError(vararg on: RegisterError) = if (error in on) errorText else null
    val noAutofix = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
    AuthColumn {
        Text(stringResource(R.string.register_title), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.register_hint), style = MaterialTheme.typography.bodyMedium)
        GymTextField(
            value = state.gymCode, onValueChange = viewModel::onGymCodeChange, label = stringResource(R.string.sign_in_gym_code),
            enabled = !state.loading, isError = fieldError(RegisterError.GYM_UNAVAILABLE) != null, errorMessage = fieldError(RegisterError.GYM_UNAVAILABLE),
            keyboardOptions = noAutofix.copy(imeAction = ImeAction.Next),
        )
        val usernameError = fieldError(RegisterError.USERNAME_FORMAT, RegisterError.USERNAME_TAKEN, RegisterError.USERNAME_REJECTED)
        GymTextField(
            value = state.username, onValueChange = viewModel::onUsernameChange, label = stringResource(R.string.sign_in_username),
            enabled = !state.loading, isError = usernameError != null, errorMessage = usernameError,
            keyboardOptions = noAutofix.copy(imeAction = ImeAction.Next),
        )
        val nameError = fieldError(RegisterError.DISPLAY_NAME_INVALID)
        GymTextField(
            value = state.displayName, onValueChange = viewModel::onDisplayNameChange, label = stringResource(R.string.register_display_name),
            enabled = !state.loading, isError = nameError != null, errorMessage = nameError,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
        )
        PasswordField(
            state.password, viewModel::onPasswordChange, R.string.sign_in_password, ImeAction.Done, viewModel::submit,
            enabled = !state.loading, errorText = fieldError(RegisterError.PASSWORD_LENGTH, RegisterError.PASSWORD_REJECTED), newPassword = true,
        )
        errorText?.let { ErrorText(it) }
        GymButton(
            text = stringResource(R.string.register_submit), onClick = viewModel::submit, loading = state.loading,
            loadingText = stringResource(R.string.register_submitting),
        )
        TextButton(onClick = onBack, enabled = !state.loading) { Text(stringResource(R.string.register_back_to_sign_in)) }
    }
}

private fun RegisterError.message(retryAfterMinutes: Int?): Int = when (this) {
    RegisterError.MISSING_FIELDS -> R.string.register_error_missing_fields
    RegisterError.USERNAME_FORMAT -> R.string.register_error_username_format
    RegisterError.DISPLAY_NAME_INVALID -> R.string.register_error_display_name
    RegisterError.PASSWORD_LENGTH -> R.string.register_error_password_length
    RegisterError.GYM_UNAVAILABLE -> R.string.register_error_gym_unavailable
    RegisterError.USERNAME_TAKEN -> R.string.register_error_username_taken
    RegisterError.QUEUE_FULL -> R.string.register_error_queue_full
    RegisterError.INVALID -> R.string.register_error_invalid
    RegisterError.PASSWORD_REJECTED -> R.string.register_error_password_rejected
    RegisterError.USERNAME_REJECTED -> R.string.register_error_username_rejected
    RegisterError.RATE_LIMITED -> if (retryAfterMinutes == null) R.string.register_error_rate_limited else R.string.register_error_rate_limited_wait
    RegisterError.CHANGED_TRY_AGAIN -> R.string.register_error_changed
    RegisterError.UNAVAILABLE -> R.string.register_error_unavailable
    RegisterError.SIGN_IN_FAILED -> R.string.register_error_sign_in_failed
}
