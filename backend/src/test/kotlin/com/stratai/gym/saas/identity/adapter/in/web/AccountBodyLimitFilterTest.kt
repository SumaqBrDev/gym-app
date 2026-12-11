package com.stratai.gym.saas.identity.adapter.`in`.web

import jakarta.servlet.FilterChain
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

/** The cap follows the path the dispatcher matches (servlet path and path info), not the raw request URI. */
class AccountBodyLimitFilterTest {
    private val filter = AccountBodyLimitFilter()

    private fun post(servletPath: String, requestUri: String = servletPath, contextPath: String = "", pathInfo: String? = null) =
        MockHttpServletRequest("POST", requestUri).apply {
            this.contextPath = contextPath
            this.servletPath = servletPath
            this.pathInfo = pathInfo
            setContent(ByteArray(BODY_BYTES) { 'a'.code.toByte() })
        }

    /** Runs the filter and reads the whole body in the chain, as a message converter would. */
    private fun bytesReadThrough(request: MockHttpServletRequest): Int {
        var read = 0
        filter.doFilter(request, MockHttpServletResponse(), FilterChain { req, _ -> read = req.inputStream.readAllBytes().size })
        return read
    }

    @Test
    fun `a path parameter in the URI does not take an account path out of the cap`() {
        listOf("/users", "/me/password", "/registrations", "/platform/gyms/3f2c/admins", "/users/3f2c/password-reset", "/platform/users/3f2c/password-reset").forEach { path ->
            assertFailsWith<IOException>(path) { bytesReadThrough(post(servletPath = path, requestUri = "$path;jsessionid=1")) }
        }
    }

    @Test
    fun `the path is the servlet path plus the path info, below the context path`() {
        assertFailsWith<IOException> { bytesReadThrough(post(servletPath = "/platform", pathInfo = "/gyms/3f2c/admins", requestUri = "/api/platform/gyms/3f2c/admins;x=1", contextPath = "/api")) }
    }

    @Test
    fun `other paths and methods are not capped`() {
        assertEquals(BODY_BYTES, bytesReadThrough(post(servletPath = "/platform/gyms")))
        assertEquals(BODY_BYTES, bytesReadThrough(post(servletPath = "/users/3f2c")))
    }

    private companion object {
        const val BODY_BYTES = 5000
    }
}
