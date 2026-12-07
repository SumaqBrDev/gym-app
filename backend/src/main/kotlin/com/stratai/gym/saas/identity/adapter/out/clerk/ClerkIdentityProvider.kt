package com.stratai.gym.saas.identity.adapter.out.clerk

import com.stratai.gym.saas.identity.application.BanResult
import com.stratai.gym.saas.identity.application.CreateUserResult
import com.stratai.gym.saas.identity.application.IdentityProvider
import com.stratai.gym.saas.identity.application.IdentityProviderMisconfiguredException
import com.stratai.gym.saas.identity.application.IdentityProviderUnavailableException
import com.stratai.gym.saas.identity.application.ProviderUser
import com.stratai.gym.saas.identity.application.UpdatePasswordResult
import com.stratai.gym.saas.shared.UserId
import java.net.http.HttpClient
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * [IdentityProvider] backed by the Clerk Backend API (`/v1/users`), authenticated with the secret key.
 *
 * Failure messages carry the operation and HTTP status only: never the secret key, a password or a
 * response body, so nothing sensitive can reach a log through an exception.
 */
class ClerkIdentityProvider(properties: ClerkApiProperties) : IdentityProvider {

    private val json = JsonMapper.builder().build()

    private val client: RestClient = RestClient.builder()
        .baseUrl(properties.baseUrl)
        .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer ${properties.secretKey}")
        .requestFactory(
            JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(properties.connectTimeout).build())
                .apply { setReadTimeout(properties.readTimeout) },
        )
        .build()

    override fun createUser(username: String, password: String, externalId: UserId): CreateUserResult {
        val body = json.writeValueAsString(
            mapOf("username" to username, "password" to password, "external_id" to externalId.toString()),
        )
        val response = call("create user") {
            client.post().uri("/v1/users").contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
        }
        return when {
            response.status.is2xxSuccessful -> CreateUserResult.Created(parse(response.body, "create user").stringField("id") ?: unusable("create user"))
            response.status.value() == UNPROCESSABLE -> classifyRejection(response.body)
            else -> unexpected("create user", response.status)
        }
    }

    override fun findByExternalId(externalId: UserId): String? {
        val response = call("find user") {
            client.get().uri("/v1/users?external_id={id}", externalId.toString())
                .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
        }
        if (!response.status.is2xxSuccessful) unexpected("find user", response.status)
        // Clerk ignores a filter it does not understand and answers with unrelated users, so the answer is checked.
        return parse(response.body, "find user").toList()
            .firstOrNull { it.stringField("external_id") == externalId.toString() }?.stringField("id")
    }

    override fun findByUsername(username: String): ProviderUser? {
        val response = call("find user") {
            client.get().uri("/v1/users?username={username}", username)
                .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
        }
        if (!response.status.is2xxSuccessful) unexpected("find user", response.status)
        return parse(response.body, "find user").toList()
            .firstOrNull { it.stringField("username") == username }
            ?.let { user -> user.stringField("id")?.let { ProviderUser(it, user.stringField("external_id")) } }
    }

    override fun deleteUser(providerUserId: String) {
        val response = call("delete user") {
            client.delete().uri("/v1/users/{id}", providerUserId)
                .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
        }
        if (!response.status.is2xxSuccessful && response.status.value() != NOT_FOUND) unexpected("delete user", response.status)
    }

    override fun banUser(providerUserId: String): BanResult {
        val response = call("ban user") {
            client.post().uri("/v1/users/{id}/ban", providerUserId)
                .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
        }
        return when {
            response.status.is2xxSuccessful || response.status.value() == NOT_FOUND -> BanResult.Banned
            // Clerk answers 402 when the instance's plan does not include banning.
            response.status.value() == PAYMENT_REQUIRED -> BanResult.NotAvailable
            else -> unexpected("ban user", response.status)
        }
    }

    override fun verifyPassword(providerUserId: String, password: String): Boolean {
        val body = json.writeValueAsString(mapOf("password" to password))
        val response = call("verify password") {
            client.post().uri("/v1/users/{id}/verify_password", providerUserId).contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
        }
        return when {
            response.status.is2xxSuccessful ->
                parse(response.body, "verify password").path("verified").takeIf { it.isBoolean }?.asBoolean() ?: unusable("verify password")
            // Clerk answers a wrong password with a client error; every other status is an operational failure.
            response.status.value() == BAD_REQUEST || response.status.value() == UNPROCESSABLE -> false
            else -> unexpected("verify password", response.status)
        }
    }

    override fun updatePassword(providerUserId: String, password: String): UpdatePasswordResult {
        val body = json.writeValueAsString(mapOf("password" to password, "skip_password_checks" to false, "sign_out_of_other_sessions" to true))
        val response = call("update password") {
            client.patch().uri("/v1/users/{id}", providerUserId).contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
        }
        return when {
            response.status.is2xxSuccessful -> UpdatePasswordResult.Updated
            response.status.value() == UNPROCESSABLE && fieldErrors(response.body, "update password").params.contains("password") ->
                UpdatePasswordResult.Rejected
            else -> unexpected("update password", response.status)
        }
    }

    /** Clerk reports 422 with a list of field errors; only the known causes are actionable. */
    private fun classifyRejection(body: String): CreateUserResult {
        val errors = fieldErrors(body, "create user")
        return when {
            "form_identifier_exists" in errors.codes -> CreateUserResult.UsernameTaken
            "password" in errors.params -> CreateUserResult.PasswordRejected
            "form_data_missing" in errors.codes -> throw IdentityProviderMisconfiguredException(
                "Clerk instance requires fields the platform does not send: ${errors.missing.joinToString()}. " +
                    "Configure Clerk: username sign-in on, email/phone not required",
            )
            // form_username_invalid_character (a dot, for one), form_username_invalid_length, ...
            errors.codes.any { it.startsWith("form_username_") } -> CreateUserResult.UsernameRejected
            else -> throw IdentityProviderUnavailableException("Clerk rejected create user with an unrecognised 422")
        }
    }

    private class FieldErrors(val codes: List<String>, val params: List<String>, val missing: List<String> = emptyList())

    private fun fieldErrors(body: String, operation: String): FieldErrors {
        // toList() first: JsonNode declares its own `map`, which would shadow the Kotlin one.
        val errors = parse(body, operation).path("errors").toList()
        return FieldErrors(
            codes = errors.map { it.stringField("code").orEmpty() },
            params = errors.map { it.path("meta").stringField("param_name").orEmpty() },
            // form_data_missing lists the fields the instance requires in meta.param_names.
            missing = errors.flatMap { error -> error.path("meta").path("param_names").toList().mapNotNull { name -> name.takeIf { it.isString }?.asString() } },
        )
    }

    private fun parse(body: String, operation: String): JsonNode =
        runCatching { json.readTree(body) }.getOrElse { unusable(operation) }

    private fun JsonNode.stringField(name: String): String? = path(name).takeIf { it.isString }?.asString()

    private fun <T> call(operation: String, block: () -> T): T =
        try {
            block()
        } catch (e: RestClientException) {
            // Only the exception class is kept as the cause detail: its message may include the URL or body.
            throw IdentityProviderUnavailableException("Clerk $operation failed: ${e.javaClass.simpleName}")
        }

    private fun unexpected(operation: String, status: HttpStatusCode): Nothing =
        throw IdentityProviderUnavailableException("Clerk $operation returned HTTP ${status.value()}")

    private fun unusable(operation: String): Nothing =
        throw IdentityProviderUnavailableException("Clerk $operation returned an unusable response")

    private class Response(val status: HttpStatusCode, val body: String)

    private companion object {
        const val UNPROCESSABLE = 422
        const val NOT_FOUND = 404
        const val BAD_REQUEST = 400
        const val PAYMENT_REQUIRED = 402
    }
}
