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
    fun `a throttled refetch does not stop tokens of a known key from validating`() {
        clerkApi.stubFor(get(jwksUrl).willReturn(okJson(TestJwts.jwks())))
        val decoder = decoder()
        repeat(3) {
            assertFailsWith<BadJwtException> {
                decoder.decode(TestJwts.token(clerkApi.baseUrl(), signWith = randomKey(UUID.randomUUID().toString())))
            }
        }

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
}
