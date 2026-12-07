package com.stratai.gym.saas.programs.adapter.`in`.web

import com.stratai.gym.saas.shared.BodyLimitedRequest
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Caps the body of `POST /members/{id}/programs` and `PUT /members/{id}/programs/{programId}` at [MAX_BODY_BYTES]. A
 * program of the largest size the rules allow (7 days of 30 exercises) is a fraction of that, so anything larger is
 * abuse; reading past the cap fails like an unreadable body (400 `VALIDATION_FAILED`). It runs after the security chain.
 */
@Component
class ProgramBodyLimitFilter : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        !(request.method == "POST" || request.method == "PUT") || !PROGRAM_WRITE_PATH.matches(BodyLimitedRequest.matchedPath(request))

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        chain.doFilter(BodyLimitedRequest(request, MAX_BODY_BYTES), response)
    }

    private companion object {
        const val MAX_BODY_BYTES = 64 * 1024
        val PROGRAM_WRITE_PATH = Regex("/members/[^/]+/programs(/[^/]+)?")
    }
}
