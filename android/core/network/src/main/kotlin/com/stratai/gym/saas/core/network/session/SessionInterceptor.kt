package com.stratai.gym.saas.core.network.session

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Attaches the session token to each request and turns session-level failures into [SessionEvent]s.
 *
 * It never logs, and it only peeks a bounded prefix of a 403 problem body, so the caller still receives the
 * complete, untouched response.
 *
 * The token is read with [runBlocking] because OkHttp interceptors are synchronous. OkHttp calls this on its own
 * dispatcher threads, never on the main thread, but [TokenProvider] implementations must still not block and must
 * run their work on `Dispatchers.IO` or `Dispatchers.Default`. A provider that takes longer than [tokenTimeoutMillis]
 * fails the call with an [IOException] instead of hanging it.
 */
class SessionInterceptor(
    private val tokenProvider: TokenProvider,
    private val sessionEvents: SessionEvents,
    private val tokenTimeoutMillis: Long = DEFAULT_TOKEN_TIMEOUT_MILLIS,
    /** Encoded path of the API base URL, without a trailing slash (empty when the API is served from the root). */
    basePath: String = "",
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val token = if (isPublicRegistration(chain.request())) null else currentToken()
        val request = if (token == null) {
            chain.request()
        } else {
            chain.request().newBuilder().header("Authorization", "Bearer $token").build()
        }
        val response = chain.proceed(request)
        when (response.code) {
            401 -> sessionEvents.publish(SessionEvent.Unauthenticated)
            403 -> eventForForbidden(response)?.let(sessionEvents::publish)
        }
        return response
    }

    private val registrationPath = basePath.trimEnd('/') + "/registrations"

    /** The registration call is public: it must work signed out, and no token may travel with it. Exact path only. */
    private fun isPublicRegistration(request: Request): Boolean =
        request.method == "POST" && request.url.encodedPath.trimEnd('/') == registrationPath

    private fun currentToken(): String? = try {
        runBlocking { withTimeout(tokenTimeoutMillis) { tokenProvider.token() } }
    } catch (e: TimeoutCancellationException) {
        throw IOException("The session token timed out after ${tokenTimeoutMillis}ms", e)
    } catch (e: CancellationException) {
        throw IOException("The session token request was cancelled", e)
    } catch (e: IOException) {
        throw e
    } catch (e: RuntimeException) {
        // OkHttp only handles IOException from an interceptor; anything else would crash the calling thread.
        throw IOException("The session token is unavailable", e)
    }

    private fun eventForForbidden(response: Response): SessionEvent? {
        val contentType = response.body.contentType() ?: return null
        if (contentType.subtype != "problem+json") return null
        val problem = ApiProblem.parse(response.peekBody(MAX_PROBLEM_BYTES).string()) ?: return null
        return when (problem.code) {
            "GYM_INACTIVE" -> SessionEvent.Blocked(BlockReason.GYM_INACTIVE)
            "GYM_EXPIRED" -> SessionEvent.Blocked(BlockReason.GYM_EXPIRED)
            "USER_DISABLED" -> SessionEvent.Blocked(BlockReason.USER_DISABLED)
            "ACCOUNT_PENDING_APPROVAL" -> SessionEvent.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL)
            "ACCOUNT_REJECTED" -> SessionEvent.Blocked(BlockReason.ACCOUNT_REJECTED)
            "PASSWORD_CHANGE_REQUIRED" -> SessionEvent.PasswordChangeRequired
            "MEMBERSHIP_EXPIRED" -> SessionEvent.MembershipExpired
            else -> null
        }
    }

    private companion object {
        const val MAX_PROBLEM_BYTES = 64L * 1024
        const val DEFAULT_TOKEN_TIMEOUT_MILLIS = 10_000L
    }
}
