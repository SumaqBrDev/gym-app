package com.stratai.gym.saas.identity.adapter.`in`.web

import com.stratai.gym.saas.shared.BodyLimitedRequest
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Caps the body of the account endpoints at [MAX_BODY_BYTES]. Their bodies are a few short fields, so anything
 * larger is abuse; reading past the cap fails like an unreadable body (400 `VALIDATION_FAILED`) instead of
 * buffering an arbitrary payload. It runs after the security chain, so only authenticated callers reach it, except
 * for the public `/registrations`, whose chain lets everyone in: there the cap is what bounds an anonymous body.
 */
@Component
class AccountBodyLimitFilter : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = BodyLimitedRequest.matchedPath(request)
        return request.method != "POST" || !(path == "/users" || path == "/me/password" || path == "/registrations" || RESET_PATH.matches(path) || ADMINS_PATH.matches(path))
    }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        chain.doFilter(BodyLimitedRequest(request, MAX_BODY_BYTES), response)
    }

    private companion object {
        const val MAX_BODY_BYTES = 4096
        val RESET_PATH = Regex("(/platform)?/users/[^/]+/password-reset")
        val ADMINS_PATH = Regex("/platform/gyms/[^/]+/admins")
    }
}
