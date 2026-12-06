package com.stratai.gym.saas.identity.adapter.`in`.web

import jakarta.servlet.FilterChain
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import java.io.IOException
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Caps the body of the account endpoints at [MAX_BODY_BYTES]. Their bodies are a few short fields, so anything
 * larger is abuse; reading past the cap fails like an unreadable body (400 `VALIDATION_FAILED`) instead of
 * buffering an arbitrary payload. It runs after the security chain, so only authenticated callers reach it.
 */
@Component
class AccountBodyLimitFilter : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        // The path the dispatcher matches: the raw URI still carries path parameters (`/users;x=1`) that routing drops.
        val path = request.servletPath + (request.pathInfo ?: "")
        return request.method != "POST" || !(path == "/users" || path == "/me/password" || RESET_PATH.matches(path) || ADMINS_PATH.matches(path))
    }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        chain.doFilter(LimitedRequest(request), response)
    }

    private class LimitedRequest(request: HttpServletRequest) : HttpServletRequestWrapper(request) {
        override fun getInputStream(): ServletInputStream = LimitedStream(super.getInputStream())
    }

    private class LimitedStream(private val delegate: ServletInputStream) : ServletInputStream() {
        private var count = 0

        override fun read(): Int {
            val byte = delegate.read()
            if (byte >= 0) count(1)
            return byte
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = delegate.read(buffer, offset, length)
            if (read > 0) count(read)
            return read
        }

        private fun count(bytes: Int) {
            count += bytes
            if (count > MAX_BODY_BYTES) throw IOException("The request body exceeds $MAX_BODY_BYTES bytes")
        }

        override fun isFinished() = delegate.isFinished

        override fun isReady() = delegate.isReady

        override fun setReadListener(listener: ReadListener?) = delegate.setReadListener(listener)
    }

    private companion object {
        const val MAX_BODY_BYTES = 4096
        val RESET_PATH = Regex("(/platform)?/users/[^/]+/password-reset")
        val ADMINS_PATH = Regex("/platform/gyms/[^/]+/admins")
    }
}
