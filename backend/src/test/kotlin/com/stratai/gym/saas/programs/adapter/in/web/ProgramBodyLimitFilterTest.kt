package com.stratai.gym.saas.programs.adapter.`in`.web

import jakarta.servlet.FilterChain
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

/** A program body is a few kilobytes at most; the cap follows the path the dispatcher matches, not the raw URI. */
class ProgramBodyLimitFilterTest {
    private val filter = ProgramBodyLimitFilter()

    private fun request(method: String, servletPath: String, bytes: Int, requestUri: String = servletPath) =
        MockHttpServletRequest(method, requestUri).apply {
            this.servletPath = servletPath
            setContent(ByteArray(bytes) { 'a'.code.toByte() })
        }

    /** Runs the filter and reads the whole body in the chain, as a message converter would. */
    private fun bytesReadThrough(request: MockHttpServletRequest): Int {
        var read = 0
        filter.doFilter(request, MockHttpServletResponse(), FilterChain { req, _ -> read = req.inputStream.readAllBytes().size })
        return read
    }

    @Test
    fun `creating and replacing a program is capped at 64 KB, also when the URI carries a path parameter`() {
        assertFailsWith<IOException> { bytesReadThrough(request("POST", "/members/3f2c/programs", OVER)) }
        assertFailsWith<IOException> { bytesReadThrough(request("PUT", "/members/3f2c/programs/9a1b", OVER)) }
        assertFailsWith<IOException> { bytesReadThrough(request("PUT", "/members/3f2c/programs/9a1b", OVER, requestUri = "/members/3f2c/programs/9a1b;x=1")) }
    }

    @Test
    fun `a body within the cap and other paths or methods are not touched`() {
        assertEquals(UNDER, bytesReadThrough(request("POST", "/members/3f2c/programs", UNDER)))
        assertEquals(OVER, bytesReadThrough(request("GET", "/members/3f2c/programs", OVER)))
        assertEquals(OVER, bytesReadThrough(request("POST", "/members/3f2c/membership", OVER)))
        assertEquals(OVER, bytesReadThrough(request("PUT", "/members/3f2c/programs/9a1b/extra", OVER)))
    }

    private companion object {
        const val UNDER = 60 * 1024
        const val OVER = 65 * 1024
    }
}
