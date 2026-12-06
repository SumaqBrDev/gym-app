package com.stratai.gym.saas.identity.adapter.`in`.security

import com.stratai.gym.saas.identity.domain.AccessDenial
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.access.AccessDeniedHandler

/**
 * Security failures as RFC 9457 `application/problem+json` with the stable `code` of the contract.
 * Bodies are fixed strings: nothing from the request or the exception is echoed back.
 */
object ProblemResponses {

    private fun write(response: HttpServletResponse, status: HttpStatus, title: String, code: String) {
        response.status = status.value()
        response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
        response.characterEncoding = Charsets.UTF_8.name()
        response.writer.write("""{"type":"about:blank","title":"$title","status":${status.value()},"code":"$code"}""")
    }

    /**
     * 401 UNAUTHENTICATED with a bare `WWW-Authenticate: Bearer` challenge. The resource server's
     * default would add `error_description`, which leaks why the token was refused (for example
     * which claim failed), so only the scheme is advertised. When the failure is that the signing
     * keys are unavailable ([SigningKeysUnavailableException]) it is a 503 SERVICE_UNAVAILABLE with
     * `Retry-After` instead.
     */
    val unauthenticated = AuthenticationEntryPoint { _, response, failure ->
        if (failure.causedBy<SigningKeysUnavailableException>()) {
            // Not the caller's fault: the keys to verify the token could not be obtained. No challenge, retry later.
            serviceUnavailable(response)
        } else {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE)
            write(response, HttpStatus.UNAUTHORIZED, "Unauthorized", "UNAUTHENTICATED")
        }
    }

    /** 503 SERVICE_UNAVAILABLE with `Retry-After`: a dependency the request needs is down, not the caller's fault. */
    fun serviceUnavailable(response: HttpServletResponse) {
        response.setHeader(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
        write(response, HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable", "SERVICE_UNAVAILABLE")
    }

    private const val BEARER_CHALLENGE = "Bearer"

    /** The smallest refetch interval production accepts, so a client retrying after this waits for a fresh window at worst once. */
    private const val RETRY_AFTER_SECONDS = "5"

    private inline fun <reified T : Throwable> Throwable?.causedBy(): Boolean =
        generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { it is T }

    private const val MAX_CAUSE_DEPTH = 10

    /** 403 with the stable code of [denial]: a blocked gym, user, password change or membership, or plain FORBIDDEN. */
    fun denied(response: HttpServletResponse, denial: AccessDenial) {
        val title = if (denial == AccessDenial.FORBIDDEN) "Forbidden" else "Access blocked"
        write(response, HttpStatus.FORBIDDEN, title, denial.name)
    }

    /** 403 FORBIDDEN for an authenticated caller that may not do this. */
    val forbidden = AccessDeniedHandler { _, response, _ ->
        write(response, HttpStatus.FORBIDDEN, "Forbidden", "FORBIDDEN")
    }
}
