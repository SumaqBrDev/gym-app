package com.stratai.gym.saas.identity.adapter.out.clerk

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.containing
import com.github.tomakehurst.wiremock.client.WireMock.delete
import com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.patch
import com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import com.stratai.gym.saas.identity.application.BanResult
import com.stratai.gym.saas.identity.application.CreateUserResult
import com.stratai.gym.saas.identity.application.IdentityProviderMisconfiguredException
import com.stratai.gym.saas.identity.application.IdentityProviderUnavailableException
import com.stratai.gym.saas.identity.application.ProviderUser
import com.stratai.gym.saas.identity.application.UpdatePasswordResult
import com.stratai.gym.saas.shared.UserId
import java.time.Duration
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Clerk Backend API client, against a WireMock Clerk (account-provisioning: Generated password, Atomic provisioning). */
class ClerkIdentityProviderTest {
    private val server = WireMockServer(options().dynamicPort()).apply { start() }
    private val externalId = UserId(UUID.randomUUID())
    private val provider = ClerkIdentityProvider(
        ClerkApiProperties(
            url = server.baseUrl(),
            secretKey = SECRET,
            connectTimeout = Duration.ofMillis(500),
            readTimeout = Duration.ofMillis(500),
        ),
    )

    @AfterTest
    fun stop() = server.stop()

    private fun create(password: String = PASSWORD) = provider.createUser("fitcentral_ana", password, externalId)

    private fun clerkError(status: Int, code: String, param: String) = aResponse().withStatus(status)
        .withHeader("Content-Type", "application/json")
        .withBody("""{"errors":[{"code":"$code","message":"m","long_message":"l","meta":{"param_name":"$param"}}]}""")

    @Test
    fun `createUser posts the composed username, password and external id with the secret key`() {
        server.stubFor(post(urlEqualTo("/v1/users")).willReturn(okJson("""{"id":"user_123","object":"user"}""")))

        val result = create()

        assertEquals(CreateUserResult.Created("user_123"), result)
        server.verify(
            postRequestedFor(urlEqualTo("/v1/users"))
                .withHeader("Authorization", equalTo("Bearer $SECRET"))
                .withRequestBody(
                    equalToJson(
                        """{"username":"fitcentral_ana","password":"$PASSWORD","external_id":"$externalId"}""",
                    ),
                ),
        )
    }

    @Test
    fun `a breached or weak password is reported as rejected so the caller can regenerate`() {
        server.stubFor(post(urlEqualTo("/v1/users")).willReturn(clerkError(422, "form_password_pwned", "password")))
        assertEquals(CreateUserResult.PasswordRejected, create())

        server.stubFor(post(urlEqualTo("/v1/users")).willReturn(clerkError(422, "form_password_length_too_short", "password")))
        assertEquals(CreateUserResult.PasswordRejected, create())
    }

    @Test
    fun `a username Clerk refuses by its character set or length is reported as rejected`() {
        listOf("form_username_invalid_character", "form_username_invalid_length", "form_username_needs_non_number_char").forEach { code ->
            server.stubFor(post(urlEqualTo("/v1/users")).willReturn(clerkError(422, code, "username")))

            assertEquals(CreateUserResult.UsernameRejected, create(), code)
        }
    }

    @Test
    fun `a Clerk instance that requires fields we never send is a named misconfiguration, not an unrecognised 422`() {
        val body = """{"errors":[{"message":"data missing","long_message":"data doesn't match user requirements set for this instance","code":"form_data_missing","meta":{"param_names":["email_address"]}}]}"""
        server.stubFor(post(urlEqualTo("/v1/users")).willReturn(aResponse().withStatus(422).withHeader("Content-Type", "application/json").withBody(body)))

        val failure = assertFailsWith<IdentityProviderMisconfiguredException> { create() }

        assertEquals(
            "Clerk instance requires fields the platform does not send: email_address. " +
                "Configure Clerk: username sign-in on, email/phone not required",
            failure.message,
        )
        assertFalse(failure.message.orEmpty().contains(PASSWORD) || failure.message.orEmpty().contains(SECRET))
    }

    @Test
    fun `an existing username is reported as taken`() {
        server.stubFor(post(urlEqualTo("/v1/users")).willReturn(clerkError(422, "form_identifier_exists", "username")))

        assertEquals(CreateUserResult.UsernameTaken, create())
    }

    @Test
    fun `server errors, unexpected statuses and timeouts are unavailable and never echo secrets`() {
        server.stubFor(post(urlEqualTo("/v1/users")).willReturn(aResponse().withStatus(503).withBody("password=$PASSWORD")))
        val serverError = assertFailsWith<IdentityProviderUnavailableException> { create() }

        server.stubFor(post(urlEqualTo("/v1/users")).willReturn(clerkError(422, "form_param_format_invalid", "username")))
        val unexpected = assertFailsWith<IdentityProviderUnavailableException> { create() }

        server.stubFor(post(urlEqualTo("/v1/users")).willReturn(okJson("{}").withFixedDelay(2_000)))
        val timeout = assertFailsWith<IdentityProviderUnavailableException> { create() }

        listOf(serverError, unexpected, timeout).forEach { failure ->
            val text = generateSequence<Throwable>(failure) { it.cause }.joinToString { it.message.orEmpty() }
            assertFalse(text.contains(SECRET) || text.contains(PASSWORD), "failure leaked a credential: $text")
        }
    }

    @Test
    fun `findByExternalId returns the Clerk id or null`() {
        server.stubFor(
            get(urlPathEqualTo("/v1/users")).withQueryParam("external_id", equalTo(externalId.toString()))
                .willReturn(okJson("""[{"id":"user_abc","external_id":"$externalId"}]""")),
        )
        assertEquals("user_abc", provider.findByExternalId(externalId))

        server.stubFor(get(urlPathEqualTo("/v1/users")).willReturn(okJson("[]")))
        assertNull(provider.findByExternalId(externalId))

        server.stubFor(get(urlPathEqualTo("/v1/users")).willReturn(aResponse().withStatus(500)))
        assertFailsWith<IdentityProviderUnavailableException> { provider.findByExternalId(externalId) }
    }

    @Test
    fun `findByExternalId ignores a user whose external id is not the requested one`() {
        server.stubFor(
            get(urlPathEqualTo("/v1/users")).willReturn(
                okJson("""[{"id":"user_other","external_id":"${UUID.randomUUID()}"},{"id":"user_untagged"}]"""),
            ),
        )
        assertNull(provider.findByExternalId(externalId))

        server.stubFor(
            get(urlPathEqualTo("/v1/users")).willReturn(
                okJson("""[{"id":"user_other","external_id":"${UUID.randomUUID()}"},{"id":"user_mine","external_id":"$externalId"}]"""),
            ),
        )
        assertEquals("user_mine", provider.findByExternalId(externalId))
    }

    @Test
    fun `findByUsername returns the user holding exactly that username with its external id`() {
        server.stubFor(
            get(urlPathEqualTo("/v1/users")).withQueryParam("username", equalTo("platform_root"))
                .willReturn(okJson("""[{"id":"user_abc","username":"platform_root","external_id":"$externalId"}]""")),
        )
        assertEquals(ProviderUser("user_abc", externalId.toString()), provider.findByUsername("platform_root"))

        server.stubFor(get(urlPathEqualTo("/v1/users")).willReturn(okJson("""[{"id":"user_abc","username":"platform_root"}]""")))
        assertEquals(ProviderUser("user_abc", null), provider.findByUsername("platform_root"))

        server.stubFor(get(urlPathEqualTo("/v1/users")).willReturn(okJson("""[{"id":"user_x","username":"platform_other"}]""")))
        assertNull(provider.findByUsername("platform_root"))

        server.stubFor(get(urlPathEqualTo("/v1/users")).willReturn(okJson("[]")))
        assertNull(provider.findByUsername("platform_root"))

        server.stubFor(get(urlPathEqualTo("/v1/users")).willReturn(aResponse().withStatus(500)))
        assertFailsWith<IdentityProviderUnavailableException> { provider.findByUsername("platform_root") }
    }

    @Test
    fun `deleteUser removes the Clerk user, treats not found as done and fails on server errors`() {
        server.stubFor(delete(urlEqualTo("/v1/users/user_abc")).willReturn(okJson("""{"deleted":true}""")))
        provider.deleteUser("user_abc")
        server.verify(deleteRequestedFor(urlEqualTo("/v1/users/user_abc")).withHeader("Authorization", containing("Bearer")))

        server.stubFor(delete(urlEqualTo("/v1/users/user_gone")).willReturn(aResponse().withStatus(404)))
        provider.deleteUser("user_gone")

        server.stubFor(delete(urlEqualTo("/v1/users/user_err")).willReturn(aResponse().withStatus(502)))
        assertFailsWith<IdentityProviderUnavailableException> { provider.deleteUser("user_err") }
        assertTrue(server.findAll(deleteRequestedFor(urlEqualTo("/v1/users/user_err"))).size == 1)
    }

    @Test
    fun `banUser bans the Clerk user, which revokes its sessions, and treats not found as done`() {
        server.stubFor(post(urlEqualTo("/v1/users/user_abc/ban")).willReturn(okJson("""{"id":"user_abc","banned":true}""")))
        assertEquals(BanResult.Banned, provider.banUser("user_abc"))
        server.verify(postRequestedFor(urlEqualTo("/v1/users/user_abc/ban")).withHeader("Authorization", equalTo("Bearer $SECRET")))

        server.stubFor(post(urlEqualTo("/v1/users/user_gone/ban")).willReturn(aResponse().withStatus(404)))
        assertEquals(BanResult.Banned, provider.banUser("user_gone"))
    }

    @Test
    fun `banUser reports a plan without the ban feature as unavailable, not as a failure`() {
        server.stubFor(post(urlEqualTo("/v1/users/user_abc/ban")).willReturn(aResponse().withStatus(402).withBody("""{"errors":[{"code":"feature_not_enabled"}]}""")))

        assertEquals(BanResult.NotAvailable, provider.banUser("user_abc"))
    }

    @Test
    fun `banUser fails on server errors, unusable credentials and an unreachable provider`() {
        listOf(500, 502, 401, 403, 429).forEach { status ->
            server.stubFor(post(urlEqualTo("/v1/users/user_err/ban")).willReturn(aResponse().withStatus(status)))

            assertFailsWith<IdentityProviderUnavailableException>("HTTP $status") { provider.banUser("user_err") }
        }
        server.stop()
        assertFailsWith<IdentityProviderUnavailableException> { provider.banUser("user_err") }
    }

    @Test
    fun `updatePassword patches the password with Clerk's checks on and signs the user out of every session in the same call`() {
        server.stubFor(patch(urlEqualTo("/v1/users/user_abc")).willReturn(okJson("""{"id":"user_abc"}""")))

        assertEquals(UpdatePasswordResult.Updated, provider.updatePassword("user_abc", PASSWORD))

        server.verify(
            patchRequestedFor(urlEqualTo("/v1/users/user_abc"))
                .withHeader("Authorization", equalTo("Bearer $SECRET"))
                .withRequestBody(equalToJson("""{"password":"$PASSWORD","skip_password_checks":false,"sign_out_of_other_sessions":true}""")),
        )
    }

    @Test
    fun `a breached, weak or short new password is reported as rejected`() {
        listOf("form_password_pwned", "form_password_length_too_short", "form_password_not_strong_enough").forEach { code ->
            server.stubFor(patch(urlEqualTo("/v1/users/user_abc")).willReturn(clerkError(422, code, "password")))

            assertEquals(UpdatePasswordResult.Rejected, provider.updatePassword("user_abc", PASSWORD), code)
        }
    }

    @Test
    fun `an unrecognised rejection, a missing user and server errors fail updatePassword without echoing secrets`() {
        val failures = listOf(
            clerkError(422, "form_param_format_invalid", "username"),
            aResponse().withStatus(404).withBody("password=$PASSWORD"),
            aResponse().withStatus(503).withBody("password=$PASSWORD"),
        ).map { response ->
            server.stubFor(patch(urlEqualTo("/v1/users/user_abc")).willReturn(response))
            assertFailsWith<IdentityProviderUnavailableException> { provider.updatePassword("user_abc", PASSWORD) }
        }

        failures.forEach { failure ->
            val text = generateSequence<Throwable>(failure) { it.cause }.joinToString { it.message.orEmpty() }
            assertFalse(text.contains(SECRET) || text.contains(PASSWORD), "failure leaked a credential: $text")
        }
    }

    @Test
    fun `verifyPassword posts the password to verify_password and reads the verdict`() {
        server.stubFor(post(urlEqualTo("/v1/users/user_abc/verify_password")).willReturn(okJson("""{"verified":true}""")))
        assertTrue(provider.verifyPassword("user_abc", PASSWORD))
        server.verify(
            postRequestedFor(urlEqualTo("/v1/users/user_abc/verify_password"))
                .withHeader("Authorization", equalTo("Bearer $SECRET"))
                .withRequestBody(equalToJson("""{"password":"$PASSWORD"}""")),
        )

        server.stubFor(post(urlEqualTo("/v1/users/user_abc/verify_password")).willReturn(okJson("""{"verified":false}""")))
        assertFalse(provider.verifyPassword("user_abc", PASSWORD))
    }

    @Test
    fun `a 4xx password mismatch from verify_password means the password does not match`() {
        listOf(400, 422).forEach { status ->
            server.stubFor(post(urlEqualTo("/v1/users/user_abc/verify_password")).willReturn(clerkError(status, "incorrect_password", "password")))
            assertFalse(provider.verifyPassword("user_abc", PASSWORD), "HTTP $status")
        }
    }

    @Test
    fun `verifyPassword fails on operational errors and unusable answers without echoing secrets`() {
        val failures = listOf(
            aResponse().withStatus(401).withBody("password=$PASSWORD"),
            aResponse().withStatus(404).withBody("password=$PASSWORD"),
            aResponse().withStatus(503).withBody("password=$PASSWORD"),
            aResponse().withStatus(200).withBody("{}"),
            aResponse().withStatus(200).withBody("not json"),
        ).map { response ->
            server.stubFor(post(urlEqualTo("/v1/users/user_abc/verify_password")).willReturn(response))
            assertFailsWith<IdentityProviderUnavailableException> { provider.verifyPassword("user_abc", PASSWORD) }
        }

        failures.forEach { failure ->
            val text = generateSequence<Throwable>(failure) { it.cause }.joinToString { it.message.orEmpty() }
            assertFalse(text.contains(SECRET) || text.contains(PASSWORD), "failure leaked a credential: $text")
        }
    }

    private companion object {
        const val SECRET = "sk_test_super_secret_value"
        const val PASSWORD = "Zq9!hunter2-Pwd#7x"
    }
}
