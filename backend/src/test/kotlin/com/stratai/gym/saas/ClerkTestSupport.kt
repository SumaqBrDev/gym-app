package com.stratai.gym.saas

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWK
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.KeyUse
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.PlainJWT
import com.nimbusds.jwt.SignedJWT
import java.time.Instant
import java.util.Date
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.test.context.DynamicPropertyRegistrar

/** Locally signed Clerk-like session tokens. The matching public key is what the fake JWKS endpoint serves. */
object TestJwts {
    const val ALLOWED_PARTY = "http://localhost:5173"
    const val OTHER_ALLOWED_PARTY = "http://localhost:8081"
    const val KEY_ID = "test-key-1"
    const val DEFAULT_SUBJECT = "user_default"

    private val trusted: RSAKey = newKey(KEY_ID)

    /** A key the JWKS endpoint does not serve, for forged signatures. */
    val untrusted: RSAKey = newKey(KEY_ID)

    private fun newKey(keyId: String): RSAKey =
        RSAKeyGenerator(2048).keyID(keyId).keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).generate()

    /** The JWKS document published by the fake Clerk frontend API. */
    fun jwks(vararg extra: RSAKey): String =
        JWKSet(listOf<JWK>(trusted.toPublicJWK()) + extra.map { it.toPublicJWK() }).toString()

    /** Signs a token; a null [subject], [azp], [expiresAt], [issuedAt] or [status] omits the claim. */
    fun token(
        issuer: String,
        subject: String? = DEFAULT_SUBJECT,
        azp: String? = ALLOWED_PARTY,
        expiresAt: Instant? = Instant.now().plusSeconds(60),
        issuedAt: Instant? = Instant.now(),
        notBefore: Instant? = null,
        status: String? = null,
        signWith: RSAKey = trusted,
    ): String {
        val claims = JWTClaimsSet.Builder().issuer(issuer)
        expiresAt?.let { claims.expirationTime(Date.from(it)) }
        issuedAt?.let { claims.issueTime(Date.from(it)) }
        subject?.let(claims::subject)
        azp?.let { claims.claim("azp", it) }
        status?.let { claims.claim("sts", it) }
        notBefore?.let { claims.notBeforeTime(Date.from(it)) }
        val header = JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signWith.keyID).type(JOSEObjectType.JWT).build()
        return SignedJWT(header, claims.build()).apply { sign(RSASSASigner(signWith)) }.serialize()
    }

    /** An unsigned token (`alg=none`) with otherwise valid claims. */
    fun unsignedToken(issuer: String): String =
        PlainJWT(
            JWTClaimsSet.Builder().issuer(issuer).subject(DEFAULT_SUBJECT).claim("azp", ALLOWED_PARTY)
                .issueTime(Date.from(Instant.now())).expirationTime(Date.from(Instant.now().plusSeconds(60))).build(),
        ).serialize()

    /** A symmetric (HS256) token naming the trusted key id, to prove the algorithm is pinned to RS256. */
    fun hmacToken(issuer: String): String {
        val claims = JWTClaimsSet.Builder().issuer(issuer).subject(DEFAULT_SUBJECT)
            .issueTime(Date.from(Instant.now())).expirationTime(Date.from(Instant.now().plusSeconds(60)))
            .claim("azp", ALLOWED_PARTY).build()
        val header = JWSHeader.Builder(JWSAlgorithm.HS256).keyID(KEY_ID).build()
        return SignedJWT(header, claims).apply { sign(MACSigner(ByteArray(32) { it.toByte() })) }.serialize()
    }
}

/** Fake Clerk frontend API: WireMock serving the JWKS, wired into the application properties. */
@TestConfiguration(proxyBeanMethods = false)
class ClerkTestConfiguration {

    @Bean(destroyMethod = "stop")
    fun clerkFrontendApi(): WireMockServer = WireMockServer(options().dynamicPort()).apply {
        start()
        stubFor(get(urlEqualTo("/.well-known/jwks.json")).willReturn(okJson(TestJwts.jwks())))
    }

    @Bean
    fun clerkProperties(server: WireMockServer): DynamicPropertyRegistrar =
        DynamicPropertyRegistrar { registry ->
            registry.add("clerk.frontend-api") { server.baseUrl() }
            // WireMock serves plain http; production requires https.
            registry.add("clerk.allow-insecure-issuer") { "true" }
            registry.add("clerk.allowed-parties") { "${TestJwts.ALLOWED_PARTY}, ${TestJwts.OTHER_ALLOWED_PARTY}" }
            // The Backend API client is never called by tests that use this configuration; the key is a dummy.
            registry.add("clerk.api.secret-key") { "sk_test_dummy" }
        }
}
