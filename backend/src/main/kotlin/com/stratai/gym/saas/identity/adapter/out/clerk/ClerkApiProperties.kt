package com.stratai.gym.saas.identity.adapter.out.clerk

import java.net.URI
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Clerk Backend API settings, bound from `CLERK_API_URL` (default `https://api.clerk.com`) and
 * `CLERK_SECRET_KEY`. The secret key has no default: a missing value stops the application at
 * startup. It is sent as a bearer token, so the URL must be https (plain http only for loopback
 * hosts, which tests use). Timeouts are bounded so a slow Clerk cannot hold request threads.
 */
@ConfigurationProperties("clerk.api")
class ClerkApiProperties(
    val url: String = DEFAULT_URL,
    val secretKey: String,
    val connectTimeout: Duration = Duration.ofSeconds(2),
    val readTimeout: Duration = Duration.ofSeconds(5),
) {
    init {
        require(secretKey.isNotBlank() && !secretKey.contains("\${")) {
            "CLERK_SECRET_KEY (clerk.api.secret-key) must be set"
        }
        require(isAllowedUrl(url)) {
            "CLERK_API_URL (clerk.api.url) must be an absolute https URL (http only for localhost or 127.0.0.1)"
        }
        require(connectTimeout.isPositive() && connectTimeout <= MAX_TIMEOUT) {
            "clerk.api.connect-timeout must be positive and at most $MAX_TIMEOUT"
        }
        require(readTimeout.isPositive() && readTimeout <= MAX_TIMEOUT) {
            "clerk.api.read-timeout must be positive and at most $MAX_TIMEOUT"
        }
    }

    /** Base URL without a trailing slash. */
    val baseUrl: String = url.trim().trimEnd('/')

    override fun toString(): String = "ClerkApiProperties(url=$url, secretKey=<redacted>)"

    private fun isAllowedUrl(value: String): Boolean = runCatching {
        val uri = URI(value.trim())
        val host = uri.host?.lowercase()
        when (uri.scheme?.lowercase()) {
            "https" -> !host.isNullOrEmpty()
            "http" -> host in LOOPBACK_HOSTS
            else -> false
        }
    }.getOrDefault(false)

    private companion object {
        const val DEFAULT_URL = "https://api.clerk.com"
        val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1")
        val MAX_TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}
