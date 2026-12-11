package com.stratai.gym.saas.ui

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.designsystem.GymButton
import com.stratai.gym.saas.core.designsystem.GymTextField
import com.stratai.gym.saas.core.i18n.R

/**
 * Self-registration form, laid out like the sign-in screen. [onBack] returns to sign-in; the form is cleared first.
 *
 * The message is shown once, in the live-region text below the fields. A field with a problem only gets the error
 * border, so a screen reader does not announce the same sentence twice.
 */
@Composable
fun RegisterScreen(onBack: () -> Unit, viewModel: RegisterViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val error = state.error
    val errorText = error?.text(state.retryAfterMinutes)
    val noAutofix = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
    AuthColumn {
        Text(stringResource(R.string.register_title), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.register_hint), style = MaterialTheme.typography.bodyMedium)
        GymTextField(
            value = state.gymCode, onValueChange = viewModel::onGymCodeChange, label = stringResource(R.string.sign_in_gym_code),
            enabled = !state.loading, isError = error == RegisterError.GYM_UNAVAILABLE,
            keyboardOptions = noAutofix.copy(imeAction = ImeAction.Next),
        )
        GymTextField(
            value = state.username, onValueChange = viewModel::onUsernameChange, label = stringResource(R.string.sign_in_username),
            enabled = !state.loading, isError = error in USERNAME_ERRORS,
            fieldModifier = Modifier.semantics { contentType = ContentType.Username },
            keyboardOptions = noAutofix.copy(imeAction = ImeAction.Next),
        )
        GymTextField(
            value = state.displayName, onValueChange = viewModel::onDisplayNameChange, label = stringResource(R.string.register_display_name),
            enabled = !state.loading, isError = error == RegisterError.DISPLAY_NAME_INVALID,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
        )
        PasswordField(
            state.password, viewModel::onPasswordChange, R.string.sign_in_password, ImeAction.Done, viewModel::submit,
            enabled = !state.loading && !state.registered, newPassword = true, invalid = error in PASSWORD_ERRORS,
        )
        errorText?.let { ErrorText(it) }
        GymButton(
            text = stringResource(R.string.register_submit), onClick = viewModel::submit, loading = state.loading,
            loadingText = stringResource(R.string.register_submitting),
        )
        TextButton(
            onClick = {
                viewModel.reset()
                onBack()
            },
            enabled = !state.loading,
        ) { Text(stringResource(R.string.register_back_to_sign_in)) }
    }
}

private val USERNAME_ERRORS = setOf(RegisterError.USERNAME_FORMAT, RegisterError.USERNAME_TAKEN, RegisterError.USERNAME_REJECTED)
private val PASSWORD_ERRORS = setOf(RegisterError.PASSWORD_LENGTH, RegisterError.PASSWORD_REJECTED)

@Composable
private fun RegisterError.text(waitMinutes: Int?): String = when {
    this == RegisterError.RATE_LIMITED && waitMinutes != null -> pluralStringResource(R.plurals.register_error_rate_limited_wait, waitMinutes, waitMinutes)
    this == RegisterError.SERVICE_UNAVAILABLE && waitMinutes != null -> pluralStringResource(R.plurals.register_error_service_unavailable_wait, waitMinutes, waitMinutes)
    else -> stringResource(message())
}

private fun RegisterError.message(): Int = when (this) {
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
    RegisterError.RATE_LIMITED -> R.string.register_error_rate_limited
    RegisterError.CHANGED_TRY_AGAIN -> R.string.register_error_changed
    RegisterError.UNAVAILABLE -> R.string.register_error_unavailable
    RegisterError.SERVICE_UNAVAILABLE -> R.string.register_error_service_unavailable
    RegisterError.SIGN_IN_FAILED -> R.string.register_error_sign_in_failed
}
