package com.stratai.gym.saas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.stratai.gym.saas.core.auth.AppSession
import com.stratai.gym.saas.core.auth.Profile
import com.stratai.gym.saas.core.auth.RecheckState
import com.stratai.gym.saas.core.designsystem.GymButton
import com.stratai.gym.saas.core.designsystem.GymTextField
import com.stratai.gym.saas.core.i18n.R
import com.stratai.gym.saas.core.network.api.model.Role
import com.stratai.gym.saas.core.network.session.BlockReason

/** Chooses the screen for the current session; the session manager owns every routing decision. */
@Composable
fun AppRoot(session: AppSession, recheckState: RecheckState, onSignOut: () -> Unit, onRetry: () -> Unit, onRecheck: () -> Unit) {
    ForgetMemberOnSignOut((session as? AppSession.Ready)?.profile?.userId)
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (session) {
            AppSession.Starting -> Centered { CircularProgressIndicator() }
            AppSession.SignedOut -> SignedOutFlow()
            AppSession.PasswordChange -> ChangePasswordScreen()
            AppSession.LoadFailed -> MessageScreen(R.string.load_failed_title, R.string.load_failed_body, R.string.retry, onRetry)
            is AppSession.WebOnly -> MessageScreen(R.string.web_only_title, R.string.web_only_body, R.string.sign_out, onSignOut)
            is AppSession.Blocked -> BlockedScreen(session.reason, recheckState, onSignOut, onRecheck)
            // Member and trainer sessions both keep their view models in a store of their own user id.
            is AppSession.Ready ->
                MemberScope(session.profile.userId) {
                    if (session.profile.role == Role.TRAINER) TrainerScaffold(session.profile, onSignOut) else MemberScaffold(session.profile, onSignOut)
                }
        }
    }
}

/** A blocked account: self-registered members get their own pending and declined screens, the rest share one. */
@Composable
internal fun BlockedScreen(reason: BlockReason, recheckState: RecheckState, onSignOut: () -> Unit, onRecheck: () -> Unit) {
    when (reason) {
        BlockReason.ACCOUNT_PENDING_APPROVAL -> {
            val checking = recheckState == RecheckState.CHECKING
            AuthColumn {
                ScreenTitle(R.string.pending_title)
                Text(stringResource(R.string.pending_body), style = MaterialTheme.typography.bodyLarge)
                if (recheckState == RecheckState.STILL_BLOCKED) {
                    Text(
                        stringResource(R.string.pending_still_waiting), style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                GymButton(
                    text = stringResource(R.string.pending_check_again), onClick = onRecheck,
                    loading = checking, loadingText = stringResource(R.string.pending_checking),
                )
                TextButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sign_out)) }
            }
        }
        BlockReason.ACCOUNT_REJECTED ->
            AuthColumn {
                ScreenTitle(R.string.rejected_title)
                Text(stringResource(R.string.rejected_body), style = MaterialTheme.typography.bodyLarge)
                GymButton(text = stringResource(R.string.sign_out), onClick = onSignOut)
            }
        BlockReason.GYM_INACTIVE -> MessageScreen(R.string.blocked_title, R.string.blocked_gym_inactive, R.string.sign_out, onSignOut)
        BlockReason.GYM_EXPIRED -> MessageScreen(R.string.blocked_title, R.string.blocked_gym_expired, R.string.sign_out, onSignOut)
        BlockReason.USER_DISABLED -> MessageScreen(R.string.blocked_title, R.string.blocked_user_disabled, R.string.sign_out, onSignOut)
    }
}

@Composable
private fun ScreenTitle(title: Int) {
    Text(
        stringResource(title), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { heading() },
    )
}

/** Shown by a debug build that was built without a Clerk key. */
@Composable
fun ConfigErrorScreen() {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        MessageScreen(R.string.config_error_title, R.string.config_error_body, null) {}
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) { content() }
}

@Composable
private fun MessageScreen(title: Int, body: Int, action: Int?, onAction: () -> Unit) {
    Centered {
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.size(12.dp))
        Text(stringResource(body), style = MaterialTheme.typography.bodyLarge)
        if (action != null) {
            Spacer(Modifier.size(24.dp))
            Button(onClick = onAction) { Text(stringResource(action)) }
        }
    }
}

/** Sign-in, with a way to the registration form; back returns from the form to sign-in. */
@Composable
private fun SignedOutFlow() {
    var registering by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = registering) { registering = false }
    if (registering) RegisterScreen(onBack = { registering = false }) else SignInScreen(onCreateAccount = { registering = true })
}

@Composable
fun SignInScreen(onCreateAccount: () -> Unit = {}, viewModel: SignInViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val noAutofix = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
    val errorText = state.error?.let { stringResource(it.message()) }
    AuthColumn {
        Text(stringResource(R.string.sign_in_title), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        GymTextField(
            value = state.gymCode, onValueChange = viewModel::onGymCodeChange, label = stringResource(R.string.sign_in_gym_code),
            enabled = !state.loading, isError = errorText != null, errorMessage = errorText,
            keyboardOptions = noAutofix.copy(imeAction = ImeAction.Next),
        )
        GymTextField(
            value = state.username, onValueChange = viewModel::onUsernameChange, label = stringResource(R.string.sign_in_username),
            enabled = !state.loading, isError = errorText != null, errorMessage = errorText,
            keyboardOptions = noAutofix.copy(imeAction = ImeAction.Next),
        )
        PasswordField(state.password, viewModel::onPasswordChange, R.string.sign_in_password, ImeAction.Done, viewModel::submit, enabled = !state.loading, errorText = errorText)
        errorText?.let { ErrorText(it) }
        GymButton(
            text = stringResource(R.string.sign_in_submit), onClick = viewModel::submit, loading = state.loading,
            loadingText = stringResource(R.string.sign_in_submitting),
        )
        TextButton(onClick = onCreateAccount, enabled = !state.loading) { Text(stringResource(R.string.sign_in_create_account)) }
    }
}

/** Centered, scrollable form column capped at 448dp with 16dp spacing, shared by the auth screens. */
@Composable
internal fun AuthColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 448.dp).fillMaxWidth(), Arrangement.spacedBy(16.dp), content = content)
    }
}

private fun SignInError.message(): Int = when (this) {
    SignInError.MISSING_FIELDS -> R.string.sign_in_error_missing_fields
    SignInError.INVALID -> R.string.sign_in_error_invalid
    SignInError.TOO_MANY_REQUESTS -> R.string.sign_in_error_too_many
    SignInError.CONTACT_ADMINISTRATOR -> R.string.sign_in_error_contact_admin
    SignInError.UNAVAILABLE -> R.string.sign_in_error_unavailable
}

@Composable
fun ChangePasswordScreen(viewModel: ChangePasswordViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val errorText = state.error?.let { stringResource(it.message()) }
    AuthColumn {
        Text(stringResource(R.string.change_password_title), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.change_password_hint), style = MaterialTheme.typography.bodyMedium)
        PasswordField(state.current, viewModel::onCurrentChange, R.string.change_password_current, ImeAction.Next, enabled = !state.loading, errorText = errorText)
        PasswordField(state.new, viewModel::onNewChange, R.string.change_password_new, ImeAction.Next, enabled = !state.loading, errorText = errorText, newPassword = true)
        PasswordField(state.confirm, viewModel::onConfirmChange, R.string.change_password_confirm, ImeAction.Done, viewModel::submit, enabled = !state.loading, errorText = errorText, newPassword = true)
        errorText?.let { ErrorText(it) }
        GymButton(text = stringResource(R.string.change_password_submit), onClick = viewModel::submit, loading = state.loading)
    }
}

private fun ChangePasswordError.message(): Int = when (this) {
    ChangePasswordError.MISMATCH -> R.string.change_password_error_mismatch
    ChangePasswordError.LENGTH -> R.string.change_password_error_length
    ChangePasswordError.CURRENT_INVALID -> R.string.change_password_error_current_invalid
    ChangePasswordError.REJECTED -> R.string.change_password_error_rejected
    ChangePasswordError.CONFLICT -> R.string.change_password_error_conflict
    ChangePasswordError.TOO_MANY_ATTEMPTS -> R.string.change_password_error_too_many_attempts
    ChangePasswordError.UNAVAILABLE -> R.string.change_password_error_unavailable
}

/** Error text announced by screen readers as soon as it appears, without stealing focus. */
@Composable
internal fun ErrorText(text: String) {
    Text(
        text, color = MaterialTheme.colorScheme.error,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
internal fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    imeAction: ImeAction,
    onDone: () -> Unit = {},
    enabled: Boolean = true,
    errorText: String? = null,
    newPassword: Boolean = false,
    /** Marks the field invalid (border only) when the message is shown elsewhere, so it is not announced twice. */
    invalid: Boolean = false,
) {
    GymTextField(
        value = value, onValueChange = onChange, label = stringResource(label),
        enabled = enabled, isError = invalid || errorText != null, errorMessage = errorText,
        fieldModifier = Modifier.semantics { contentType = if (newPassword) ContentType.NewPassword else ContentType.Password },
        isPassword = true,
        showPasswordLabel = stringResource(R.string.password_show),
        hidePasswordLabel = stringResource(R.string.password_hide),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )
}

/** Gym logo, gym name and sign-out, shared by every signed-in screen. */
@Composable
fun BrandBar(profile: Profile, onSignOut: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        profile.logoUrl?.let { url ->
            val key = logoCacheKey(profile)
            val request = ImageRequest.Builder(LocalPlatformContext.current).data(url).memoryCacheKey(key).diskCacheKey(key).build()
            AsyncImage(model = request, contentDescription = stringResource(R.string.gym_logo_description), modifier = Modifier.size(40.dp))
            Spacer(Modifier.size(12.dp))
        }
        Text(profile.gymName.orEmpty(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        TextButton(onClick = onSignOut) { Text(stringResource(R.string.sign_out)) }
    }
}
