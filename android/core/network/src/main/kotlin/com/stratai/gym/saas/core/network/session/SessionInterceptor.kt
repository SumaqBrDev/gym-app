package com.stratai.gym.saas.core.network.session

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Attaches the session token to each request and turns session-level failures into [SessionEvent]s.
 *
 * It never logs, and it only peeks a bounded prefix of a 403 problem body, so the caller still receives the
 * complete, untouched response.
 */
class SessionInterceptor(
    private val tokenProvider: TokenProvider,
    private val sessionEvents: SessionEvents,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val token = currentToken()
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

    private fun currentToken(): String? = try {
        runBlocking { tokenProvider.token() }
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
            "PASSWORD_CHANGE_REQUIRED" -> SessionEvent.PasswordChangeRequired
            "MEMBERSHIP_EXPIRED" -> SessionEvent.MembershipExpired
            else -> null
        }
    }

    private companion object {
        const val MAX_PROBLEM_BYTES = 64L * 1024
    }
}
