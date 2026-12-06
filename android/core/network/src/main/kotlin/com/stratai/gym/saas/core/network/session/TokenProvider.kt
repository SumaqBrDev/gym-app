package com.stratai.gym.saas.core.network.session

/**
 * Supplies the session token attached to every API call. The Clerk-backed implementation lives in `:core:auth`.
 *
 * Returns null when nobody is signed in. Implementations should not throw; a failure is surfaced to the caller
 * as an [java.io.IOException] and the token itself is never logged.
 *
 * The call is awaited synchronously from an OkHttp thread with a timeout (see [SessionInterceptor]). It must not
 * block the main thread and must do its work on `Dispatchers.IO` or `Dispatchers.Default`.
 */
fun interface TokenProvider {
    suspend fun token(): String?
}
