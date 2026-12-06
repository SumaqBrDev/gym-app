package com.stratai.gym.saas.identity.adapter.`in`.security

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
     * which claim failed), so only the scheme is advertised.
     */
    val unauthenticated = AuthenticationEntryPoint { _, response, _ ->
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE)
        write(response, HttpStatus.UNAUTHORIZED, "Unauthorized", "UNAUTHENTICATED")
    }

    private const val BEARER_CHALLENGE = "Bearer"

    /** 403 FORBIDDEN for an authenticated caller that may not do this. */
    val forbidden = AccessDeniedHandler { _, response, _ ->
        write(response, HttpStatus.FORBIDDEN, "Forbidden", "FORBIDDEN")
    }
}
