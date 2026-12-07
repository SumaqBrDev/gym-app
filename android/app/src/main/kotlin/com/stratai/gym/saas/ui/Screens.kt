package com.stratai.gym.saas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.stratai.gym.saas.core.auth.AppSession
import com.stratai.gym.saas.core.auth.Profile
import com.stratai.gym.saas.core.i18n.R
import com.stratai.gym.saas.core.network.api.model.Role
import com.stratai.gym.saas.core.network.session.BlockReason

/** Chooses the screen for the current session; the session manager owns every routing decision. */
@Composable
fun AppRoot(session: AppSession, onSignOut: () -> Unit, onRetry: () -> Unit) {
    ForgetMemberOnSignOut((session as? AppSession.Ready)?.profile?.takeIf { it.role == Role.MEMBER }?.userId)
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (session) {
            AppSession.Starting -> Centered { CircularProgressIndicator() }
            AppSession.SignedOut -> SignInScreen()
            AppSession.PasswordChange -> ChangePasswordScreen()
            AppSession.LoadFailed -> MessageScreen(R.string.load_failed_title, R.string.load_failed_body, R.string.retry, onRetry)
            is AppSession.WebOnly -> MessageScreen(R.string.web_only_title, R.string.web_only_body, R.string.sign_out, onSignOut)
            is AppSession.Blocked -> MessageScreen(R.string.blocked_title, session.reason.message(), R.string.sign_out, onSignOut)
            is AppSession.Ready ->
                if (session.profile.role == Role.MEMBER) {
                    MemberScope(session.profile.userId) { MemberScaffold(session.profile, onSignOut) }
                } else {
                    PlaceholderHome(session.profile, onSignOut)
                }
        }
    }
}

private fun BlockReason.message(): Int = when (this) {
    BlockReason.GYM_INACTIVE -> R.string.blocked_gym_inactive
    BlockReason.GYM_EXPIRED -> R.string.blocked_gym_expired
    BlockReason.USER_DISABLED -> R.string.blocked_user_disabled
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

@Composable
fun SignInScreen(viewModel: SignInViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val noAutofix = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.sign_in_title), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = state.gymCode, onValueChange = viewModel::onGymCodeChange, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.sign_in_gym_code)) }, keyboardOptions = noAutofix.copy(imeAction = ImeAction.Next),
        )
        OutlinedTextField(
            value = state.username, onValueChange = viewModel::onUsernameChange, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.sign_in_username)) }, keyboardOptions = noAutofix.copy(imeAction = ImeAction.Next),
        )
        PasswordField(state.password, viewModel::onPasswordChange, R.string.sign_in_password, ImeAction.Done, viewModel::submit)
        state.error?.let { ErrorText(stringResource(it.message())) }
        SubmitButton(R.string.sign_in_submit, state.loading, viewModel::submit)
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
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.change_password_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.change_password_hint), style = MaterialTheme.typography.bodyMedium)
        PasswordField(state.current, viewModel::onCurrentChange, R.string.change_password_current, ImeAction.Next)
        PasswordField(state.new, viewModel::onNewChange, R.string.change_password_new, ImeAction.Next, newPassword = true)
        PasswordField(state.confirm, viewModel::onConfirmChange, R.string.change_password_confirm, ImeAction.Done, viewModel::submit, newPassword = true)
        state.error?.let { ErrorText(stringResource(it.message())) }
        SubmitButton(R.string.change_password_submit, state.loading, viewModel::submit)
    }
}

private fun ChangePasswordError.message(): Int = when (this) {
    ChangePasswordError.MISMATCH -> R.string.change_password_error_mismatch
    ChangePasswordError.LENGTH -> R.string.change_password_error_length
    ChangePasswordError.CURRENT_INVALID -> R.string.change_password_error_current_invalid
    ChangePasswordError.REJECTED -> R.string.change_password_error_rejected
    ChangePasswordError.CONFLICT -> R.string.change_password_error_conflict
    ChangePasswordError.UNAVAILABLE -> R.string.change_password_error_unavailable
}

/** Error text announced by screen readers as soon as it appears, without stealing focus. */
@Composable
private fun ErrorText(text: String) {
    Text(
        text, color = MaterialTheme.colorScheme.error,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Disabled with a progress indicator while a request is in flight, so a second tap cannot resubmit. */
@Composable
private fun SubmitButton(label: Int, loading: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.size(8.dp))
        }
        Text(stringResource(label))
    }
}

@Composable
private fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    imeAction: ImeAction,
    onDone: () -> Unit = {},
    newPassword: Boolean = false,
) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        modifier = Modifier.fillMaxWidth().semantics { contentType = if (newPassword) ContentType.NewPassword else ContentType.Password },
        label = { Text(stringResource(label)) },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = {
            val toggle = stringResource(if (visible) R.string.password_hide else R.string.password_show)
            TextButton(onClick = { visible = !visible }, modifier = Modifier.semantics { contentDescription = toggle }) { Text(toggle) }
        },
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

/** Trainers have no screens yet: the branding and a signed-in notice until their feature lands. */
@Composable
fun PlaceholderHome(profile: Profile, onSignOut: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BrandBar(profile, onSignOut)
        Centered { Text(stringResource(R.string.home_placeholder)) }
    }
}
