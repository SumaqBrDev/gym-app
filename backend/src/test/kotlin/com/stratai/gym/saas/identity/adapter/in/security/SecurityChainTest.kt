package com.stratai.gym.saas.identity.adapter.`in`.security

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.jwk.KeyUse
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.github.tomakehurst.wiremock.client.WireMock.get as stubGet
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Instant
import java.util.UUID
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.access.AccessDeniedException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.test.web.servlet.MockMvc
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.containsStringIgnoringCase
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** Filter chain behaviour (identity-access: Token verification) through the real servlet stack. */
@Import(TestcontainersConfiguration::class, SecurityChainTest.DeniedEndpoint::class)
@AutoConfigureMockMvc
@SpringBootTest
class SecurityChainTest @Autowired constructor(
    private val mvc: MockMvc,
    private val clerk: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    /** Test-only endpoint that refuses every caller, to drive the 403 path of the chain. */
    @RestController
    class DeniedEndpoint {
        @GetMapping("/test-only/denied")
        fun denied(): String = throw AccessDeniedException("denied for the test")
    }

    private val jwks = urlEqualTo("/.well-known/jwks.json")

    /** A valid token of a superadmin the local database knows: authenticated callers must also be mapped. */
    private fun mappedToken(): String {
        val subject = "user_chain_" + UUID.randomUUID().toString().replace("-", "").take(8)
        TenantContextHolder.with(TenantContext(gymId = null, userId = null, role = Role.SYSTEM)) {
            tx.execute {
                jdbc.update(
                    "insert into app_user (clerk_user_id, username, display_name, role, status) values (?, ?, 'Root', 'SUPERADMIN', 'ACTIVE')",
                    subject,
                    subject.removePrefix("user_chain_") + "root",
                )
            }
        }
        return TestJwts.token(clerk.baseUrl(), subject = subject)
    }

    private fun bearer(token: String) = "Bearer $token"

    @Test
    fun `an authenticated caller that is refused gets a 403 FORBIDDEN problem`() {
        mvc.perform(get("/test-only/denied").header(HttpHeaders.AUTHORIZATION, bearer(mappedToken())))
            .andExpect(status().isForbidden)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("FORBIDDEN"))
            .andExpect(jsonPath("$.status").value(403))
            .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
    }

    @Test
    fun `the same refusal without a token is a 401 not a 403`() {
        mvc.perform(get("/test-only/denied"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
    }

    private fun preflight(origin: String, method: String = "GET", headers: String = "authorization") =
        options("/anything")
            .header(HttpHeaders.ORIGIN, origin)
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method)
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, headers)

    @Test
    fun `a preflight from an allowed origin succeeds without authentication`() {
        mvc.perform(preflight(TestJwts.ALLOWED_PARTY))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, TestJwts.ALLOWED_PARTY))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, containsString("PATCH")))
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsStringIgnoringCase("Authorization")))
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
    }

    @Test
    fun `every configured party is an allowed origin`() {
        mvc.perform(preflight(TestJwts.OTHER_ALLOWED_PARTY))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, TestJwts.OTHER_ALLOWED_PARTY))
    }

    @Test
    fun `a preflight from an origin outside the allowlist is rejected`() {
        mvc.perform(preflight("https://evil.example.com"))
            .andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
    }

    @Test
    fun `a preflight from the null origin is rejected`() {
        mvc.perform(preflight("null"))
            .andExpect(status().isForbidden)
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
    }

    @Test
    fun `a preflight asking for a method or header that is not allowed is rejected`() {
        mvc.perform(preflight(TestJwts.ALLOWED_PARTY, method = "TRACE")).andExpect(status().isForbidden)
        mvc.perform(preflight(TestJwts.ALLOWED_PARTY, headers = "x-custom-header")).andExpect(status().isForbidden)
    }

    @Test
    fun `an actual request from a disallowed origin is rejected even with a valid token`() {
        mvc.perform(
            get("/anything")
                .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                .header(HttpHeaders.AUTHORIZATION, bearer(mappedToken())),
        ).andExpect(status().isForbidden)
    }

    @Test
    fun `a request without a bearer token is a 401 problem with the UNAUTHENTICATED code`() {
        mvc.perform(get("/anything"))
            .andExpect(status().isUnauthorized)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(header().exists(HttpHeaders.WWW_AUTHENTICATE))
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
            .andExpect(jsonPath("$.status").value(401))
    }

    @Test
    fun `the challenge is a plain Bearer without error details`() {
        val expired = TestJwts.token(clerk.baseUrl(), expiresAt = Instant.now().minusSeconds(600))

        mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(expired)))
            .andExpect(status().isUnauthorized)
            .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
            .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        mvc.perform(get("/anything"))
            .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
    }

    @Test
    fun `an expired token is a 401 problem`() {
        val expired = TestJwts.token(clerk.baseUrl(), expiresAt = Instant.now().minusSeconds(600))

        mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(expired)))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
    }

    @Test
    fun `a token with a modified signature is a 401 problem`() {
        val token = TestJwts.token(clerk.baseUrl())
        val tampered = token.dropLast(6) + if (token.takeLast(6) == "AAAAAA") "BBBBBB" else "AAAAAA"

        mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(tampered)))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
    }

    @Test
    fun `a token without an expiry is a 401 problem`() {
        val eternal = TestJwts.token(clerk.baseUrl(), expiresAt = null)

        mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(eternal)))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
    }

    @Test
    fun `a malformed bearer value is a 401 problem`() {
        mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
    }

    /**
     * Runs [block] with the fake Clerk answering 503. A valid token is verified first so the guard
     * holds a last good key set: the other tests of this shared context keep validating known keys
     * (served stale) during the minute Clerk is left alone after the failure.
     */
    private fun withClerkDown(block: () -> Unit) {
        mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(mappedToken())))
            .andExpect(status().isNotFound)
        clerk.stubFor(stubGet(jwks).willReturn(aResponse().withStatus(503)))
        try {
            block()
        } finally {
            clerk.stubFor(stubGet(jwks).willReturn(okJson(TestJwts.jwks())))
        }
    }

    private fun unpublishedKeyToken() = TestJwts.token(
        clerk.baseUrl(),
        signWith = RSAKeyGenerator(2048).keyID("not-published").keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).generate(),
    )

    @Test
    fun `when the key source fails the response is a 503 SERVICE_UNAVAILABLE problem with Retry-After, not a 401`() {
        withClerkDown {
            // The first unknown key id reaches the failing Clerk, the second is throttled: both are the key source's fault.
            repeat(2) {
                mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(unpublishedKeyToken())))
                    .andExpect(status().isServiceUnavailable)
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                    .andExpect(jsonPath("$.status").value(503))
                    .andExpect(header().string(HttpHeaders.RETRY_AFTER, "5"))
                    .andExpect(header().doesNotExist(HttpHeaders.WWW_AUTHENTICATE))
            }
        }
    }

    @Test
    fun `genuinely bad tokens stay 401 while the key source is down`() {
        withClerkDown {
            val expired = TestJwts.token(clerk.baseUrl(), expiresAt = Instant.now().minusSeconds(600))
            listOf(expired, "not-a-jwt").forEach {
                mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(it)))
                    .andExpect(status().isUnauthorized)
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                    .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
            }
        }
    }

    @Test
    fun `a valid token of a known key is still accepted while the key source is down`() {
        withClerkDown {
            mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(mappedToken())))
                .andExpect(status().isNotFound)
        }
    }

    @Test
    fun `a valid token passes the filter chain and reaches routing`() {
        mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(mappedToken())))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `no session is created and no csrf token is demanded for writes`() {
        val token = bearer(mappedToken())

        mvc.perform(post("/anything").header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isNotFound)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
    }
}
