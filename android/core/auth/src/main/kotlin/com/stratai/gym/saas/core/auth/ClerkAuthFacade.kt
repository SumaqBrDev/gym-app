package com.stratai.gym.saas.core.auth

import com.clerk.api.Clerk
import com.clerk.api.network.serialization.ClerkResult
import com.clerk.api.session.Session
import com.clerk.api.signin.SignIn
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/** [AuthFacade] backed by the Clerk Android SDK (`Clerk.initialize` runs in `GymApplication`). */
@Singleton
class ClerkAuthFacade @Inject constructor() : AuthFacade {
    private val localSignOut = LocalSignOut()
    private val localSignOutChanges = MutableStateFlow(0)

    override val state: Flow<AuthState> =
        combine(Clerk.isInitialized, Clerk.initializationError, Clerk.sessionFlow, localSignOutChanges) { ready, error, session, _ ->
            val sdk = when {
                ready -> if (session?.status == Session.SessionStatus.ACTIVE) AuthState.SIGNED_IN else AuthState.SIGNED_OUT
                error != null -> AuthState.FAILED
                else -> AuthState.INITIALIZING
            }
            localSignOut.project(sdk)
        }.distinctUntilChanged()

    override suspend fun signIn(identifier: String, password: String): SignInOutcome {
        val result = Clerk.auth.signInWithPassword {
            this.identifier = identifier
            this.password = password
        }
        return when (result) {
            is ClerkResult.Success -> {
                localSignOut.clear()
                localSignOutChanges.update { it + 1 }
                afterSignIn(result.value)
            }
            is ClerkResult.Failure ->
                SignInFailures.classify(result.code, result.error?.errors.orEmpty().mapNotNull { it.code })
        }
    }

    /** Anything but a complete sign-in with an active session (second factor, client trust, session tasks) is refused. */
    private suspend fun afterSignIn(signIn: SignIn): SignInOutcome {
        val pendingTasks = Clerk.session?.status == Session.SessionStatus.PENDING
        if (signIn.status == SignIn.Status.COMPLETE && !pendingTasks) return SignInOutcome.Success
        signOut()
        return SignInOutcome.ContactAdministrator
    }

    override suspend fun token(): String? {
        if (localSignOut.isSignedOutLocally) return null
        return when (val result = Clerk.auth.getToken()) {
            is ClerkResult.Success -> result.value
            // Only a definite "no session" answer is a sign-out; a rate limit or timeout must never end the session.
            is ClerkResult.Failure ->
                if (TokenFailures.sessionGone(result.code)) null else throw IOException("Session token unavailable")
        }
    }

    /**
     * Clerk 1.5.1 signOut() calls the server first and, when that fails, leaves the client state (and so the session)
     * untouched while still returning normally. On a failure the session is masked locally so the app routes to sign-in.
     */
    override suspend fun signOut() {
        if (Clerk.auth.signOut() is ClerkResult.Failure) {
            localSignOut.markFailed()
            localSignOutChanges.update { it + 1 }
        }
    }

    override fun reinitialize() {
        Clerk.reinitialize()
    }
}
