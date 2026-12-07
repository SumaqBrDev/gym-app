package com.stratai.gym.saas.identity.adapter.`in`.security

import com.stratai.gym.saas.identity.application.PrincipalDirectory
import com.stratai.gym.saas.identity.domain.AccessDenial
import com.stratai.gym.saas.identity.domain.AccessGuard
import com.stratai.gym.saas.identity.domain.RequestKind
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Runs right after bearer authentication: maps the verified `sub` to the local user and gym,
 * refuses blocked callers (design D6/D7), then binds the request's tenant context (gym and role
 * from the local database, never from the client) for everything downstream. The binding is
 * restored in `finally`; the transaction manager turns it into the database setting.
 * Requests without a verified JWT pass through untouched for the authorization filter to refuse.
 *
 * Only the initial dispatch is filtered (the [OncePerRequestFilter] default): the tenant context is a
 * thread-local that does not follow an async handler onto another thread, so re-running this filter for
 * the async or error dispatch would bind a context nothing downstream could rely on. Async controllers
 * (Callable, DeferredResult, coroutines) are unsupported until the context is propagated explicitly.
 */
class PrincipalResolutionFilter(
    private val directory: PrincipalDirectory,
    private val guard: AccessGuard,
) : OncePerRequestFilter() {

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val token = SecurityContextHolder.getContext().authentication as? JwtAuthenticationToken
        if (token == null) {
            chain.doFilter(request, response)
            return
        }
        val principal = try {
            token.token.subject?.let(directory::resolve)
        } catch (failure: RuntimeException) {
            // Database down, pool exhausted, unusable gym timezone...: the caller cannot be judged, so fail closed.
            logger.warn("Principal resolution failed: ${failure.javaClass.name}")
            ProblemResponses.serviceUnavailable(response)
            return
        }
        val denial = if (principal == null) AccessDenial.FORBIDDEN else guard.check(principal, request.kind())
        if (principal == null || denial != null) {
            ProblemResponses.denied(response, denial ?: AccessDenial.FORBIDDEN)
            return
        }
        TenantContextHolder.with(TenantContext(principal.gymId, principal.userId, principal.role)) {
            chain.doFilter(request, response)
        }
    }

    private fun HttpServletRequest.kind() = RequestKind(
        readOnly = method == "GET" || method == "HEAD",
        allowedWhilePasswordChangePending = (method to (servletPath + (pathInfo ?: ""))) in PASSWORD_CHANGE_ALLOWLIST,
    )

    private companion object {
        /**
         * Read-own-profile and the password change itself; everything else waits for the change. Matched on
         * servlet path plus path info, so a context path or path parameters cannot hide or fake a match.
         */
        val PASSWORD_CHANGE_ALLOWLIST = setOf("GET" to "/me", "POST" to "/me/password")
    }
}
