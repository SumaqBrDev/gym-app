package com.stratai.gym.saas.core.auth

import com.clerk.api.Clerk
import com.clerk.api.network.serialization.ClerkResult
import com.clerk.api.session.Session
import com.clerk.api.signin.SignIn
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** [AuthFacade] backed by the Clerk Android SDK (`Clerk.initialize` runs in `GymApplication`). */
@Singleton
class ClerkAuthFacade @Inject constructor() : AuthFacade {
    override val state: Flow<AuthState> =
        combine(Clerk.isInitialized, Clerk.initializationError, Clerk.sessionFlow) { ready, error, session ->
            when {
                ready -> if (session?.status == Session.SessionStatus.ACTIVE) AuthState.SIGNED_IN else AuthState.SIGNED_OUT
                error != null -> AuthState.FAILED
                else -> AuthState.INITIALIZING
            }
        }

    override suspend fun signIn(identifier: String, password: String): SignInOutcome {
        val result = Clerk.auth.signInWithPassword {
            this.identifier = identifier
            this.password = password
        }
        return when (result) {
            is ClerkResult.Success -> afterSignIn(result.value)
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

    override suspend fun token(): String? = when (val result = Clerk.auth.getToken()) {
        is ClerkResult.Success -> result.value
        // A 4xx means the session itself is no longer valid; anything else is transient and must not look like a sign-out.
        is ClerkResult.Failure -> if (result.code in 400..499) null else throw IOException("Session token unavailable")
    }

    override suspend fun signOut() {
        Clerk.auth.signOut()
    }

    override fun reinitialize() {
        Clerk.reinitialize()
    }
}
