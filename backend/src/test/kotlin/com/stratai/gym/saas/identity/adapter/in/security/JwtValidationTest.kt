package com.stratai.gym.saas.identity.adapter.`in`.security

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException

/** Token verification (identity-access): signature via JWKS, expiry, issuer and authorised party. */
@Import(TestcontainersConfiguration::class)
@SpringBootTest
class JwtValidationTest @Autowired constructor(
    private val decoder: JwtDecoder,
    private val clerk: WireMockServer,
) {
    private val issuer get() = clerk.baseUrl()

    @Test
    fun `a locally signed token from the configured issuer and an allowed party is accepted`() {
        val jwt = decoder.decode(TestJwts.token(issuer, subject = "user_abc"))

        assertEquals("user_abc", jwt.subject)
        assertEquals(TestJwts.ALLOWED_PARTY, jwt.getClaimAsString("azp"))
    }

    @Test
    fun `every configured party is allowed`() {
        decoder.decode(TestJwts.token(issuer, azp = TestJwts.OTHER_ALLOWED_PARTY))
    }

    @Test
    fun `a token without an authorised party claim is accepted because Clerk omits it for some tokens`() {
        assertNull(decoder.decode(TestJwts.token(issuer, azp = null)).getClaimAsString("azp"))
    }

    @Test
    fun `an expired token is rejected`() {
        assertFailsWith<JwtException> {
            decoder.decode(TestJwts.token(issuer, expiresAt = Instant.now().minusSeconds(600)))
        }
    }

    @Test
    fun `a token that is not valid yet is rejected`() {
        assertFailsWith<JwtException> {
            decoder.decode(TestJwts.token(issuer, notBefore = Instant.now().plusSeconds(600)))
        }
    }

    @Test
    fun `a token from another issuer is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.token("https://evil.example.com")) }
    }

    @Test
    fun `a token from a party outside the allowlist is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.token(issuer, azp = "https://evil.example.com")) }
    }

    @Test
    fun `a token signed with a different key under the trusted key id is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.token(issuer, signWith = TestJwts.untrusted)) }
    }

    @Test
    fun `a token whose signature was modified is rejected`() {
        val token = TestJwts.token(issuer)
        val tampered = token.dropLast(6) + if (token.takeLast(6) == "AAAAAA") "BBBBBB" else "AAAAAA"

        assertFailsWith<JwtException> { decoder.decode(tampered) }
    }

    @Test
    fun `a symmetric token is rejected because the algorithm is pinned to RS256`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.hmacToken(issuer)) }
    }

    @Test
    fun `a token without a subject is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.token(issuer, subject = null)) }
    }

    @Test
    fun `a token without an expiry is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.token(issuer, expiresAt = null)) }
    }

    @Test
    fun `a token without an issued-at time is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.token(issuer, issuedAt = null)) }
    }

    @Test
    fun `a session that is still pending is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.token(issuer, status = "pending")) }
    }

    @Test
    fun `an active session is accepted`() {
        decoder.decode(TestJwts.token(issuer, status = "active"))
    }

    @Test
    fun `an unsigned token with valid claims is rejected`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.unsignedToken(issuer)) }
    }

    @Test
    fun `an issuer that differs only by a trailing slash is rejected because the match is exact`() {
        assertFailsWith<JwtException> { decoder.decode(TestJwts.token("$issuer/")) }
    }
}
