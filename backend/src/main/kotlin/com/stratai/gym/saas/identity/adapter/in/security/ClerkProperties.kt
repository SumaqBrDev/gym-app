package com.stratai.gym.saas.identity.adapter.`in`.security

import java.time.Duration
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Clerk settings, bound from `CLERK_FRONTEND_API` (the issuer and base of the JWKS URL) and
 * `CLERK_ALLOWED_PARTIES` (comma-separated origins allowed in the `azp` claim). Both are mandatory:
 * a missing value stops the application at startup instead of silently accepting tokens. The issuer
 * must be https; `clerk.allow-insecure-issuer` (default false) exists so tests can use a local fake.
 */
@ConfigurationProperties("clerk")
data class ClerkProperties(
    val frontendApi: String,
    val allowedParties: List<String>,
    val jwks: Jwks = Jwks(),
    val allowInsecureIssuer: Boolean = false,
) {
    /**
     * How the Clerk key set is fetched. Timeouts keep a slow Clerk from holding request threads,
     * the TTL bounds how long a key stays cached and the refetch interval caps how often tokens
     * with an unknown `kid` may make the application call Clerk again (`clerk.jwks.*`).
     *
     * Bounds that hold everywhere: timeouts in (0, 10s], TTL in (0, 1h], interval not negative. The
     * lower bounds of the TTL (30s) and of the interval (5s) are enforced by [ClerkProperties],
     * which knows whether test mode (`clerk.allow-insecure-issuer`) is on.
     */
    data class Jwks(
        val connectTimeout: Duration = Duration.ofSeconds(2),
        val readTimeout: Duration = Duration.ofSeconds(2),
        val cacheTtl: Duration = Duration.ofMinutes(5),
        val minRefetchInterval: Duration = Duration.ofSeconds(30),
    ) {
        init {
            require(connectTimeout.isPositive() && connectTimeout <= MAX_TIMEOUT) {
                "clerk.jwks.connect-timeout must be positive and at most $MAX_TIMEOUT"
            }
            require(readTimeout.isPositive() && readTimeout <= MAX_TIMEOUT) {
                "clerk.jwks.read-timeout must be positive and at most $MAX_TIMEOUT"
            }
            require(cacheTtl.isPositive() && cacheTtl <= MAX_CACHE_TTL) {
                "clerk.jwks.cache-ttl must be positive and at most $MAX_CACHE_TTL"
            }
            require(!minRefetchInterval.isNegative) { "clerk.jwks.min-refetch-interval must not be negative" }
        }
    }

    /** Expected `iss` claim: the frontend API without a trailing slash, exactly as Clerk issues it. */
    val issuer: String = frontendApi.trim().trimEnd('/')

    /** Where Clerk publishes the keys that sign session tokens. */
    val jwksUri: String = "$issuer/.well-known/jwks.json"

    /** The allowlist with blanks removed, so an empty entry can never match anything. */
    val parties: Set<String> = allowedParties.map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    init {
        require(issuer.isNotEmpty()) { "CLERK_FRONTEND_API (clerk.frontend-api) must not be blank" }
        // Boot leaves an unresolved `${VAR}` placeholder as literal text, so a missing variable is caught here.
        require(isAbsoluteHttpUri(issuer)) {
            "CLERK_FRONTEND_API (clerk.frontend-api) must be an absolute http(s) URL, e.g. https://example.clerk.accounts.dev"
        }
        // The JWKS is fetched from this URL: over plain http a network attacker could substitute the signing keys.
        require(allowInsecureIssuer || issuer.startsWith("https://", ignoreCase = true)) {
            "CLERK_FRONTEND_API (clerk.frontend-api) must use https (clerk.allow-insecure-issuer exists for tests only)"
        }
        if (allowInsecureIssuer) {
            logger.warn(
                "clerk.allow-insecure-issuer is enabled: http issuers, http origins and short JWKS cache/throttle " +
                    "settings are accepted. This is for tests only and must never be set in production.",
            )
        }
        // Short TTLs and throttles only make sense for tests of key rotation; they are a DoS lever in production.
        require(allowInsecureIssuer || jwks.minRefetchInterval >= MIN_REFETCH_INTERVAL) {
            "clerk.jwks.min-refetch-interval must be at least $MIN_REFETCH_INTERVAL (clerk.allow-insecure-issuer exists for tests only)"
        }
        require(allowInsecureIssuer || jwks.cacheTtl >= MIN_CACHE_TTL) {
            "clerk.jwks.cache-ttl must be at least $MIN_CACHE_TTL (clerk.allow-insecure-issuer exists for tests only)"
        }
        require(parties.isNotEmpty()) { "CLERK_ALLOWED_PARTIES (clerk.allowed-parties) must list at least one origin" }
        require(parties.none { it.contains("\${") }) { "CLERK_ALLOWED_PARTIES (clerk.allowed-parties) is not resolved" }
        parties.forEach { party ->
            require(isOrigin(party)) {
                "CLERK_ALLOWED_PARTIES (clerk.allowed-parties) entry '$party' must be an origin: scheme://host[:port] " +
                    "with no path, query, fragment or user info (wildcards and 'null' are not origins)"
            }
            require(allowInsecureIssuer || party.startsWith("https://", ignoreCase = true) || isLoopbackHttp(party)) {
                "CLERK_ALLOWED_PARTIES (clerk.allowed-parties) entry '$party' must use https " +
                    "(only http://localhost and http://127.0.0.1 are exempt; clerk.allow-insecure-issuer exists for tests only)"
            }
        }
    }

    /**
     * True for exactly `http(s)://host[:port]`. An origin has no path (not even a trailing slash),
     * query, fragment or user info, and `*` or `null` are never origins: an entry that is not
     * an origin would never match a browser's `Origin` header or, worse, would match too much.
     */
    private fun isOrigin(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme?.lowercase() in setOf("http", "https") &&
            !uri.host.isNullOrEmpty() &&
            uri.rawPath.isNullOrEmpty() &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            uri.rawUserInfo == null
    }.getOrDefault(false)

    /**
     * `http://localhost[:port]` and `http://127.0.0.1[:port]` only, for local development: a loopback
     * origin cannot be reached by anyone else, so plain http leaks nothing. The host must match
     * exactly, so `localhost.evil.com` or `127.0.0.2` stay https-only.
     */
    private fun isLoopbackHttp(origin: String): Boolean = runCatching {
        val uri = java.net.URI(origin)
        uri.scheme.equals("http", ignoreCase = true) && uri.host?.lowercase() in LOOPBACK_HOSTS
    }.getOrDefault(false)

    private fun isAbsoluteHttpUri(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme in setOf("http", "https") && !uri.host.isNullOrEmpty()
    }.getOrDefault(false)

    private companion object {
        val logger: Logger = LoggerFactory.getLogger(ClerkProperties::class.java)
        val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1")
        val MAX_TIMEOUT: Duration = Duration.ofSeconds(10)
        val MIN_CACHE_TTL: Duration = Duration.ofSeconds(30)
        val MAX_CACHE_TTL: Duration = Duration.ofHours(1)
        val MIN_REFETCH_INTERVAL: Duration = Duration.ofSeconds(5)
    }
}
