package com.stratai.gym.saas.core.auth

import com.stratai.gym.saas.core.analytics.Analytics
import com.stratai.gym.saas.core.network.api.model.Role
import com.stratai.gym.saas.core.network.session.BlockReason
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.SessionState
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Marks the coroutine scope that lives as long as the process. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ProcessScope

/** The screen the app must show for the current session. */
sealed interface AppSession {
    data object Starting : AppSession

    data object SignedOut : AppSession

    data class Ready(val profile: Profile) : AppSession

    /** Admins and the superadmin use the web panel. */
    data class WebOnly(val role: Role) : AppSession

    data class Blocked(val reason: BlockReason) : AppSession

    data object PasswordChange : AppSession

    /** The SDK or `/me` could not be reached; the user can retry. */
    data object LoadFailed : AppSession
}

/** Progress of a "check again" request from a blocked member. */
enum class RecheckState { IDLE, CHECKING, STILL_BLOCKED }

/**
 * Turns the identity SDK state plus the blocking signals published by the API layer into one [AppSession].
 * Started once from `Application.onCreate`, before any API call, so a blocking response is never missed.
 */
@Singleton
class SessionManager @Inject constructor(
    private val auth: AuthFacade,
    private val account: AccountApi,
    private val events: SessionEvents,
    private val analytics: Analytics,
    @ProcessScope private val scope: CoroutineScope,
) {
    private val current = MutableStateFlow<AppSession>(AppSession.Starting)
    private val reload = MutableStateFlow(0)
    @Volatile private var started = false
    @Volatile private var authFailed = false

    private val recheckProgress = MutableStateFlow(RecheckState.IDLE)

    val state: StateFlow<AppSession> = current.asStateFlow()

    /** Lets the blocked screen show that a check is running and that it came back still blocked. */
    val recheckState: StateFlow<RecheckState> = recheckProgress.asStateFlow()

    fun start() {
        if (started) return
        started = true
        scope.launch {
            combine(auth.state.distinctUntilChanged(), events.state, reload) { authState, sessionState, _ -> authState to sessionState }
                .collectLatest { (authState, sessionState) ->
                    val resolved = resolve(authState, sessionState)
                    current.value = resolved
                    finishRecheck(resolved)
                }
        }
    }

    suspend fun signOut() = auth.signOut()

    /** Retries after [AppSession.LoadFailed]. */
    fun retry() {
        if (authFailed) auth.reinitialize()
        reload.update { it + 1 }
    }

    /**
     * Lets a blocked member (e.g. awaiting approval) try again: clears the stored block and reads `/me` once more.
     * If the account is still blocked the API answers 403 again and the same screen returns.
     */
    fun recheck() {
        // One check at a time: repeated taps must not repeat the /me call.
        if (!recheckProgress.compareAndSet(RecheckState.IDLE, RecheckState.CHECKING) &&
            !recheckProgress.compareAndSet(RecheckState.STILL_BLOCKED, RecheckState.CHECKING)
        ) {
            return
        }
        // Clearing a stored block already re-runs the load; only an unblocked session needs the explicit reload.
        if (events.state.value == SessionState.Active) reload.update { it + 1 } else events.reset()
    }

    /** Reads `/me` again, e.g. after the member chose another program. A failed read keeps what the session already knows. */
    fun refreshProfile() = reload.update { it + 1 }

    private fun finishRecheck(resolved: AppSession) {
        if (recheckProgress.value != RecheckState.CHECKING) return
        recheckProgress.value = if (resolved is AppSession.Blocked) RecheckState.STILL_BLOCKED else RecheckState.IDLE
    }

    private suspend fun resolve(authState: AuthState, sessionState: SessionState): AppSession {
        authFailed = authState == AuthState.FAILED
        return route(authState, sessionState)
    }

    private suspend fun route(authState: AuthState, sessionState: SessionState): AppSession = when (authState) {
        AuthState.INITIALIZING -> AppSession.Starting
        AuthState.FAILED -> AppSession.LoadFailed
        AuthState.SIGNED_OUT -> {
            forgetUser()
            AppSession.SignedOut
        }
        AuthState.SIGNED_IN -> when (sessionState) {
            is SessionState.Blocked -> AppSession.Blocked(sessionState.reason)
            SessionState.PasswordChangeRequired -> AppSession.PasswordChange
            SessionState.Unauthenticated -> {
                auth.signOut()
                AppSession.SignedOut
            }
            SessionState.Active -> load()
        }
    }

    private suspend fun load(): AppSession {
        // A failed refresh must not kick out a user who is already using the app: only the first load fails visibly.
        val profile = account.me() ?: return afterFailedRead()
        return when {
            profile.mustChangePassword -> AppSession.PasswordChange
            !profile.usesMobileApp -> AppSession.WebOnly(profile.role)
            else -> {
                analytics.identify(profile.userId, profile.gymId)
                AppSession.Ready(profile)
            }
        }
    }

    /** A failed read may have been a 403 the API layer just published: show that block instead of flashing an error. */
    private suspend fun afterFailedRead(): AppSession {
        val blocking = events.state.value
        if (blocking != SessionState.Active) return route(AuthState.SIGNED_IN, blocking)
        return current.value as? AppSession.Ready ?: AppSession.LoadFailed
    }

    private fun forgetUser() {
        // Idempotent and unconditional: a PostHog identity persisted by a previous process must not survive a cold start.
        analytics.reset()
        if (events.state.value != SessionState.Active) events.reset()
    }
}
