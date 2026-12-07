package com.stratai.gym.saas.shared

import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import java.io.IOException

/**
 * A request whose body fails to read once it passes [maxBytes], like an unreadable body (400 `VALIDATION_FAILED`),
 * instead of being buffered whole. Filters of endpoints whose bodies are small wrap their requests with it.
 */
class BodyLimitedRequest(request: HttpServletRequest, private val maxBytes: Int) : HttpServletRequestWrapper(request) {

    override fun getInputStream(): ServletInputStream = LimitedStream(super.getInputStream(), maxBytes)

    /** The path the dispatcher matches: the raw URI still carries path parameters (`/users;x=1`) that routing drops. */
    companion object {
        fun matchedPath(request: HttpServletRequest): String = request.servletPath + (request.pathInfo ?: "")
    }

    private class LimitedStream(private val delegate: ServletInputStream, private val maxBytes: Int) : ServletInputStream() {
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
            if (count > maxBytes) throw IOException("The request body exceeds $maxBytes bytes")
        }

        override fun isFinished() = delegate.isFinished

        override fun isReady() = delegate.isReady

        override fun setReadListener(listener: ReadListener?) = delegate.setReadListener(listener)
    }
}
