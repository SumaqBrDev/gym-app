package com.stratai.gym.saas.identity.adapter.`in`.security

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.jwk.KeyUse
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.stratai.gym.saas.TestJwts
import java.time.Duration
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.BadJwtException

/**
 * The JWKS fetch must never hang a request or be driven by attacker-chosen `kid` values: bounded
 * timeouts, a cache with a TTL and a throttle on refetches for unknown key ids. No Spring context:
 * each test owns its fake Clerk frontend API.
 */
class JwksResilienceTest {

    private lateinit var clerkApi: WireMockServer
    private val jwksUrl = urlEqualTo("/.well-known/jwks.json")

    @BeforeEach
    fun startClerk() {
        clerkApi = WireMockServer(options().dynamicPort()).apply { start() }
    }

    @AfterEach
    fun stopClerk() {
        clerkApi.stop()
    }

    private fun decoder(jwks: ClerkProperties.Jwks = ClerkProperties.Jwks()) =
        ClerkJwtDecoder.create(
            ClerkProperties(clerkApi.baseUrl(), listOf(TestJwts.ALLOWED_PARTY), jwks, allowInsecureIssuer = true),
        )

    private fun jwksFetches() = clerkApi.findAll(getRequestedFor(jwksUrl)).size

    @Test
    fun `a slow JWKS endpoint fails fast as an invalid token instead of hanging`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks()).withFixedDelay(5_000)))
        val decoder = decoder(ClerkProperties.Jwks(connectTimeout = Duration.ofMillis(300), readTimeout = Duration.ofMillis(300)))

        val started = System.nanoTime()
        assertFailsWith<BadJwtException> { decoder.decode(TestJwts.token(clerkApi.baseUrl())) }
        val elapsed = Duration.ofNanos(System.nanoTime() - started)

        assertTrue(elapsed < Duration.ofSeconds(3), "expected a fast failure but took $elapsed")
    }

    @Test
    fun `a failing JWKS endpoint is an invalid token`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(aResponse().withStatus(503)))

        assertFailsWith<BadJwtException> { decoder().decode(TestJwts.token(clerkApi.baseUrl())) }
    }

    @Test
    fun `the key set is cached so repeated valid tokens fetch it once`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks())))
        val decoder = decoder()

        repeat(5) { decoder.decode(TestJwts.token(clerkApi.baseUrl())) }

        assertEquals(1, jwksFetches())
    }

    @Test
    fun `tokens with random key ids do not trigger one fetch each`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks())))
        val decoder = decoder()

        repeat(10) {
            val forged = TestJwts.token(clerkApi.baseUrl(), signWith = randomKey(UUID.randomUUID().toString()))
            assertFailsWith<BadJwtException> { decoder.decode(forged) }
        }

        assertTrue(jwksFetches() <= 2, "expected the refetches to be throttled but saw ${jwksFetches()} fetches")
    }

    @Test
    fun `tokens of a known key keep validating while forged key ids are being throttled`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks())))
        val decoder = decoder()
        repeat(3) { assertFailsWith<BadJwtException> { decoder.decode(forgedToken()) } }

        decoder.decode(TestJwts.token(clerkApi.baseUrl()))

        assertTrue(jwksFetches() <= 2, "the forged key ids must have been throttled but saw ${jwksFetches()} fetches")
    }

    /**
     * Key rotation must not be starvable by forged key ids. The throttle opens one window per
     * interval and any refetch refreshes the shared cache, so a newly published key becomes usable
     * in at most one interval (plus the fetch time) even while a flood of random `kid`s keeps
     * spending every window.
     */
    @Test
    fun `a newly published key validates within one throttle interval despite a forged key id flood`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks())))
        val interval = Duration.ofSeconds(1)
        val decoder = decoder(ClerkProperties.Jwks(minRefetchInterval = interval))
        decoder.decode(TestJwts.token(clerkApi.baseUrl()))
        repeat(10) { assertFailsWith<BadJwtException> { decoder.decode(forgedToken()) } }
        val rotated = randomKey("rotated-key")
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks(rotated))))
        val rotatedToken = TestJwts.token(clerkApi.baseUrl(), signWith = rotated)

        val published = System.nanoTime()
        val bound = interval.plusSeconds(2)
        var validated = false
        while (!validated && Duration.ofNanos(System.nanoTime() - published) < bound) {
            runCatching { decoder.decode(forgedToken()) }
            validated = runCatching { decoder.decode(rotatedToken) }.isSuccess
            if (!validated) Thread.sleep(100)
        }

        assertTrue(validated, "the rotated key was still refused after $bound")
    }

    @Test
    fun `known keys keep validating when the cache expires while Clerk is down and the throttle is spent`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks())))
        val decoder = decoder(shortLived)
        decoder.decode(TestJwts.token(clerkApi.baseUrl()))
        assertFailsWith<BadJwtException> { decoder.decode(forgedToken()) }
        clerkApi.stubFor(get(jwksUrl).willReturn(aResponse().withStatus(503)))

        Thread.sleep(shortLived.cacheTtl.toMillis() + 500)

        decoder.decode(TestJwts.token(clerkApi.baseUrl()))
        decoder.decode(TestJwts.token(clerkApi.baseUrl()))
    }

    @Test
    fun `an unknown key id is refused while Clerk is down even though known keys are served from the stale set`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks())))
        val decoder = decoder(shortLived)
        decoder.decode(TestJwts.token(clerkApi.baseUrl()))
        clerkApi.stubFor(get(jwksUrl).willReturn(aResponse().withStatus(503)))
        Thread.sleep(shortLived.cacheTtl.toMillis() + 500)

        assertFailsWith<BadJwtException> { decoder.decode(forgedToken()) }
        decoder.decode(TestJwts.token(clerkApi.baseUrl()))
    }

    @Test
    fun `a key published after startup validates once the key set is refetched`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks())))
        val decoder = decoder(ClerkProperties.Jwks(minRefetchInterval = Duration.ZERO))
        decoder.decode(TestJwts.token(clerkApi.baseUrl()))
        val rotated = randomKey("rotated-key")
        val rotatedToken = TestJwts.token(clerkApi.baseUrl(), signWith = rotated)
        assertFailsWith<BadJwtException> { decoder.decode(rotatedToken) }

        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks(rotated))))

        decoder.decode(rotatedToken)
        decoder.decode(TestJwts.token(clerkApi.baseUrl()))
    }

    private fun randomKey(keyId: String) =
        RSAKeyGenerator(2048).keyID(keyId).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).generate()

    private val forgingKey = randomKey("forging-key")

    /** A token signed with a key nobody published, under a fresh random `kid` (the key is reused: generating RSA keys is slow). */
    private fun forgedToken() = TestJwts.token(
        clerkApi.baseUrl(),
        signWith = RSAKey.Builder(forgingKey).keyID(UUID.randomUUID().toString()).build(),
    )

    /** A cache that expires within a second, so TTL expiry can be exercised; the throttle is long. */
    private val shortLived = ClerkProperties.Jwks(
        connectTimeout = Duration.ofMillis(300),
        readTimeout = Duration.ofMillis(300),
        cacheTtl = Duration.ofSeconds(1),
        minRefetchInterval = Duration.ofSeconds(30),
    )
}
