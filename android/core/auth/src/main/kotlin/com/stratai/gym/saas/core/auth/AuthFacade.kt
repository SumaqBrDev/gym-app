package com.stratai.gym.saas.core.auth

import kotlinx.coroutines.flow.Flow

/** What the identity SDK reports about the local session. */
enum class AuthState { INITIALIZING, SIGNED_OUT, SIGNED_IN, FAILED }

/** The result of a password sign-in, already reduced to what the UI must tell the user. */
sealed interface SignInOutcome {
    data object Success : SignInOutcome

    /** Wrong password, unknown user or malformed identifier: deliberately not distinguished. */
    data object InvalidCredentials : SignInOutcome

    data object TooManyRequests : SignInOutcome

    /** The account needs a step the app cannot offer (second factor, client trust, session tasks): ask the admin. */
    data object ContactAdministrator : SignInOutcome

    /** No answer from the identity provider, or a server error. */
    data object Unavailable : SignInOutcome
}

/**
 * The only door to the Clerk SDK, so view models and the session logic are testable on the JVM without it.
 * Implementations never log passwords or tokens.
 */
interface AuthFacade {
    val state: Flow<AuthState>

    suspend fun signIn(identifier: String, password: String): SignInOutcome

    /** The session token, null when nobody is signed in. Throws [java.io.IOException] when it cannot be fetched now. */
    suspend fun token(): String?

    /** Ends the session; never throws. If the SDK call fails the session is still treated as signed out locally. */
    suspend fun signOut()

    /** Retries the SDK initialization after [AuthState.FAILED]. */
    fun reinitialize()
}

/** Maps a failed Clerk call to a [SignInOutcome] from primitives, so the rules are testable without the SDK. */
object SignInFailures {
    fun classify(httpCode: Int?, errorCodes: List<String>): SignInOutcome = when {
        httpCode == 429 || "too_many_requests" in errorCodes -> SignInOutcome.TooManyRequests
        httpCode != null && httpCode in 400..499 -> SignInOutcome.InvalidCredentials
        else -> SignInOutcome.Unavailable
    }
}

/** Builds the Clerk identifier from the two fields the user types. */
object LoginIdentifier {
    /** `{gymCode}_{username}` trimmed and lowercased, or null when a part is blank. */
    fun compose(gymCode: String, username: String): String? {
        val gym = gymCode.trim().lowercase(java.util.Locale.ROOT)
        val user = username.trim().lowercase(java.util.Locale.ROOT)
        return if (gym.isEmpty() || user.isEmpty()) null else "${gym}_$user"
    }
}

/** Decides whether a failed token fetch means the Clerk session is gone or only that the answer is not available now. */
object TokenFailures {
    /** 401, 403 and 404 are a real "no session"; timeouts (408), rate limits (429) and server errors are transient. */
    fun sessionGone(httpCode: Int?): Boolean = httpCode == 401 || httpCode == 403 || httpCode == 404
}

/**
 * Local sign-out for when the SDK sign-out call fails (for example offline): Clerk 1.5.1 keeps the session in its client
 * state in that case, so the app masks it instead of leaving the UI signed in. Cleared by the next successful sign-in.
 */
class LocalSignOut {
    private val active = java.util.concurrent.atomic.AtomicBoolean(false)

    val isSignedOutLocally: Boolean get() = active.get()

    fun markFailed() = active.set(true)

    fun clear() = active.set(false)

    /** Only a signed-in report is masked; initialization states pass through. */
    fun project(state: AuthState): AuthState =
        if (state == AuthState.SIGNED_IN && active.get()) AuthState.SIGNED_OUT else state
}
