package com.stratai.gym.saas.identity.adapter.`in`.security

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import java.time.Instant
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** Filter chain behaviour (identity-access: Token verification) through the real servlet stack. */
@Import(TestcontainersConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class SecurityChainTest @Autowired constructor(
    private val mvc: MockMvc,
    private val clerk: WireMockServer,
) {
    private fun bearer(token: String) = "Bearer $token"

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

    @Test
    fun `a valid token passes the filter chain and reaches routing`() {
        mvc.perform(get("/anything").header(HttpHeaders.AUTHORIZATION, bearer(TestJwts.token(clerk.baseUrl()))))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `no session is created and no csrf token is demanded for writes`() {
        val token = bearer(TestJwts.token(clerk.baseUrl()))

        mvc.perform(post("/anything").header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isNotFound)
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
    }
}
