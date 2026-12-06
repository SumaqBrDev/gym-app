package com.stratai.gym.saas.identity.adapter.`in`.security

import com.stratai.gym.saas.identity.application.PrincipalDirectory
import com.stratai.gym.saas.identity.application.PrincipalLoader
import com.stratai.gym.saas.identity.domain.AccessGuard
import com.stratai.gym.saas.identity.domain.PrincipalSnapshot
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken

/** The filter fails closed when the principal cannot be resolved. */
class PrincipalResolutionFilterTest {
    private val guard = AccessGuard(Clock.systemUTC())

    @AfterTest
    fun clearSecurityContext() = SecurityContextHolder.clearContext()

    private fun authenticate(subject: String = "sub") {
        val jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject(subject).issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60)).build()
        SecurityContextHolder.getContext().authentication = JwtAuthenticationToken(jwt)
    }

    private fun filter(loader: PrincipalLoader) = PrincipalResolutionFilter(PrincipalDirectory(loader), guard)

    @Test
    fun `a failing principal loader is a 503 SERVICE_UNAVAILABLE with Retry-After, never a pass-through or a 500`() {
        authenticate()
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()

        filter { throw DataAccessResourceFailureException("database down") }
            .doFilter(MockHttpServletRequest("GET", "/me"), response, chain)

        assertEquals(503, response.status)
        assertEquals("5", response.getHeader("Retry-After"))
        assertEquals(
            """{"type":"about:blank","title":"Service Unavailable","status":503,"code":"SERVICE_UNAVAILABLE"}""",
            response.contentAsString,
        )
        assertNull(chain.request, "the request must not reach the application")
        assertNull(TenantContextHolder.get())
    }

    @Test
    fun `any runtime failure of the loader fails closed the same way`() {
        authenticate()
        val response = MockHttpServletResponse()

        filter { error("bad gym timezone") }.doFilter(MockHttpServletRequest("GET", "/me"), response, MockFilterChain())

        assertEquals(503, response.status)
        assertFalse(response.contentAsString.contains("timezone"), "the cause is never echoed")
    }

    private val passwordChangePending = PrincipalSnapshot(
        UserId(UUID.randomUUID()), null, Role.SUPERADMIN, UserStatus.ACTIVE, true, null, null,
    )

    private fun passwordChangeStatus(method: String, uri: String, contextPath: String, servletPath: String): Int {
        authenticate()
        val request = MockHttpServletRequest(method, uri).apply {
            this.contextPath = contextPath
            this.servletPath = servletPath
        }
        val response = MockHttpServletResponse()
        filter { passwordChangePending }.doFilter(request, response, MockFilterChain())
        return response.status
    }

    @Test
    fun `the password change allowlist matches the servlet path, not the raw request URI`() {
        assertEquals(200, passwordChangeStatus("GET", "/api/me", contextPath = "/api", servletPath = "/me"))
        assertEquals(200, passwordChangeStatus("GET", "/me;jsessionid=1", contextPath = "", servletPath = "/me"))
        assertEquals(200, passwordChangeStatus("POST", "/api/me/password", contextPath = "/api", servletPath = "/me/password"))
        assertEquals(403, passwordChangeStatus("GET", "/api/members", contextPath = "/api", servletPath = "/members"))
    }
}
