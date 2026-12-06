package com.stratai.gym.saas.identity.adapter.`in`.security

import com.nimbusds.jose.jwk.source.JWKSource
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
        val nimbus = NimbusJwtDecoder.withJwkSource(jwkSource(clerk))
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
        return UnavailableKeysAsInvalidToken(nimbus)
    }

    /**
     * The key set is fetched with bounded connect/read timeouts and cached for the configured TTL;
     * the cache is refreshed in the background shortly before it expires, so a request does not wait
     * for the TTL refresh. A token naming an unknown `kid` forces a refetch, but at most once per
     * minimum interval, and the last good set is served if a TTL refresh fails (see
     * [GuardedJwkSetSource], which also explains why Nimbus' own rate limiter is not used).
     */
    private fun jwkSource(clerk: ClerkProperties): JWKSource<SecurityContext> {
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
                RefreshAheadCachingJWKSetSource(fetch, ttl, refreshTimeout, refreshAheadMillis, false, null)
            } else {
                CachingJWKSetSource(fetch, ttl, refreshTimeout, null)
            }
        return JWKSetBasedJWKSource(GuardedJwkSetSource(cache, jwks.minRefetchInterval, STALE_KEYS_TOLERANCE))
    }
}

/**
 * A key set that cannot be fetched or a refetch that is throttled means the token cannot be verified,
 * so the caller is unauthenticated (401) rather than the request failing with a 500.
 */
private class UnavailableKeysAsInvalidToken(private val delegate: JwtDecoder) : JwtDecoder {
    override fun decode(token: String): Jwt =
        try {
            delegate.decode(token)
        } catch (invalid: BadJwtException) {
            throw invalid
        } catch (unverifiable: JwtException) {
            logger.warn("A token could not be verified: {}", unverifiable.javaClass.simpleName)
            throw BadJwtException("The token could not be verified", unverifiable)
        }

    private companion object {
        val logger = LoggerFactory.getLogger(UnavailableKeysAsInvalidToken::class.java)
    }
}
