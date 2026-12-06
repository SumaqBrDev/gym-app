package com.stratai.gym.saas.identity.adapter.`in`.security

import com.nimbusds.jose.KeySourceException
import com.nimbusds.jose.jwk.source.CachingJWKSetSource
import com.nimbusds.jose.jwk.source.JWKSetBasedJWKSource
import com.nimbusds.jose.jwk.source.JWKSetSource
import com.nimbusds.jose.jwk.source.RefreshAheadCachingJWKSetSource
import com.nimbusds.jose.jwk.source.URLBasedJWKSetSource
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jose.util.DefaultResourceRetriever
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier
import java.net.URI
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.slf4j.LoggerFactory
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder

/** Builds the decoder that verifies Clerk session tokens (called by [SecurityConfig]). */
object ClerkJwtDecoder {

    private val requiredClaims = setOf("exp", "iat")
    private val refreshThreads = ThreadFactory { task ->
        Thread(task, "clerk-jwks-refresh-" + threadCounter.incrementAndGet()).apply { isDaemon = true }
    }
    private val threadCounter = AtomicInteger()
    private const val JWKS_SIZE_LIMIT_BYTES = 50 * 1024
    private const val MAX_REFRESH_AHEAD_MILLIS = 30_000L

    /** How long the last good key set may keep serving known keys while Clerk cannot be reached. */
    private val STALE_KEYS_TOLERANCE: Duration = Duration.ofHours(1)

    /**
     * Verifies the RS256 signature against the Clerk JWKS, then `exp`/`nbf`, `iss`, the `azp`
     * allowlist, the presence of `sub`, `exp` and `iat`, and that the session is not pending. The
     * algorithm is pinned so a symmetric token cannot be validated against a public key.
     */
    fun create(clerk: ClerkProperties): JwtDecoder {
        val keys = jwkSource(clerk)
        val nimbus = NimbusJwtDecoder.withJwkSource(keys)
            .jwsAlgorithm(SignatureAlgorithm.RS256)
            // Required at the Nimbus layer: Spring's Jwt invents `iat` from `exp` when it is absent,
            // so a validator on the decoded Jwt could never tell that the claim was missing.
            .jwtProcessorCustomizer { it.jwtClaimsSetVerifier = DefaultJWTClaimsVerifier<SecurityContext>(null, requiredClaims) }
            .build()
            .apply {
                setJwtValidator(
                    DelegatingOAuth2TokenValidator(
                        JwtValidators.createDefaultWithIssuer(clerk.issuer),
                        AuthorizedPartyValidator(clerk.parties),
                        SubjectValidator(),
                        SessionStatusValidator(),
                    ),
                )
            }
        // The returned decoder is AutoCloseable: Spring closes it with the context, which stops the key refresh threads.
        return SigningKeysUnavailableTranslator(nimbus, keys)
    }

    /**
     * The key set is fetched with bounded connect/read timeouts and cached for the configured TTL;
     * the cache is refreshed in the background shortly before it expires, so a request does not wait
     * for the TTL refresh. A token naming an unknown `kid` forces a refetch, but at most once per
     * minimum interval, and the last good set is served if a TTL refresh fails (see
     * [GuardedJwkSetSource], which also explains why Nimbus' own rate limiter is not used).
     */
    private fun jwkSource(clerk: ClerkProperties): JWKSetBasedJWKSource<SecurityContext> {
        val jwks = clerk.jwks
        val retriever = DefaultResourceRetriever(
            jwks.connectTimeout.toMillis().toInt(),
            jwks.readTimeout.toMillis().toInt(),
            JWKS_SIZE_LIMIT_BYTES,
        )
        val refreshTimeout = jwks.connectTimeout.plus(jwks.readTimeout).toMillis()
        val fetch = URLBasedJWKSetSource<SecurityContext>(URI(clerk.jwksUri).toURL(), retriever)
        val ttl = jwks.cacheTtl.toMillis()
        val refreshAheadMillis = minOf(MAX_REFRESH_AHEAD_MILLIS, (ttl - refreshTimeout) / 2)
        val cache: JWKSetSource<SecurityContext> =
            if (refreshAheadMillis > 0) {
                // Named daemon threads, shut down when the source is closed (the default overload
                // would leave its two executors running after the application context is gone).
                RefreshAheadCachingJWKSetSource(
                    fetch,
                    ttl,
                    refreshTimeout,
                    refreshAheadMillis,
                    Executors.newSingleThreadExecutor(refreshThreads),
                    true,
                    null,
                    Executors.newSingleThreadScheduledExecutor(refreshThreads),
                    true,
                )
            } else {
                CachingJWKSetSource(fetch, ttl, refreshTimeout, null)
            }
        return JWKSetBasedJWKSource(GuardedJwkSetSource(cache, jwks.minRefetchInterval, STALE_KEYS_TOLERANCE))
    }
}

/**
 * The signing keys could not be obtained (Clerk is unreachable, slow, returned garbage, or the refetch
 * is throttled), so nothing can be said about the token. [ProblemResponses] answers it with a 503 and
 * `Retry-After`, not a 401: the caller did nothing wrong and should retry.
 *
 * It extends [BadJwtException] on purpose. Spring Security turns a plain `JwtException` into an
 * `AuthenticationServiceException`, which the bearer token filter rethrows past the entry point as a
 * 500; a `BadJwtException` becomes an `InvalidBearerTokenException` that reaches the entry point with
 * this exception in its cause chain.
 */
internal class SigningKeysUnavailableException(message: String, cause: Throwable) : BadJwtException(message, cause)

/**
 * Separates "the token is bad" (a [BadJwtException], 401) from "the keys could not be obtained"
 * (a [SigningKeysUnavailableException], 503). The failure is logged as a warning at most once per
 * [WARN_INTERVAL_NANOS]; the rest go to debug, so an outage cannot flood the log (the request path
 * is unauthenticated, so anyone can trigger it).
 */
internal class SigningKeysUnavailableTranslator(
    private val delegate: JwtDecoder,
    private val resources: AutoCloseable = AutoCloseable {},
    private val nanoTime: () -> Long = System::nanoTime,
) : JwtDecoder, AutoCloseable {

    private val lastWarnedAt = AtomicReference<Long?>(null)

    /** Releases what the decoder holds (the key refresh executors); called by Spring on context shutdown. */
    override fun close() = resources.close()

    override fun decode(token: String): Jwt =
        try {
            delegate.decode(token)
        } catch (invalid: BadJwtException) {
            throw invalid
        } catch (unverifiable: JwtException) {
            if (unverifiable.causedByKeySource()) {
                logFailure(unverifiable)
                throw SigningKeysUnavailableException("The signing keys are unavailable", unverifiable)
            }
            throw BadJwtException("The token could not be verified", unverifiable)
        }

    private fun Throwable.causedByKeySource(): Boolean =
        generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { it is KeySourceException }

    private fun logFailure(failure: JwtException) {
        val now = nanoTime()
        val previous = lastWarnedAt.get()
        val warn = (previous == null || now - previous >= WARN_INTERVAL_NANOS) && lastWarnedAt.compareAndSet(previous, now)
        if (warn) {
            logger.warn("The Clerk signing keys are unavailable ({}); further failures are logged at debug", failure.javaClass.simpleName)
        } else {
            logger.debug("The Clerk signing keys are unavailable", failure)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(SigningKeysUnavailableTranslator::class.java)
        val WARN_INTERVAL_NANOS = Duration.ofMinutes(1).toNanos()
        const val MAX_CAUSE_DEPTH = 10
    }
}
