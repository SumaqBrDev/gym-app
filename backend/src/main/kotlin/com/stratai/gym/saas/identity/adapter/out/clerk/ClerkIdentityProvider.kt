package com.stratai.gym.saas.identity.adapter.out.clerk

import com.stratai.gym.saas.identity.application.CreateUserResult
import com.stratai.gym.saas.identity.application.IdentityProvider
import com.stratai.gym.saas.identity.application.IdentityProviderUnavailableException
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
        return parse(response.body, "find user").firstOrNull()?.stringField("id")
    }

    override fun deleteUser(providerUserId: String) {
        val response = call("delete user") {
            client.delete().uri("/v1/users/{id}", providerUserId)
                .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
        }
        if (!response.status.is2xxSuccessful && response.status.value() != NOT_FOUND) unexpected("delete user", response.status)
    }

    override fun updatePassword(providerUserId: String, password: String): UpdatePasswordResult {
        val body = json.writeValueAsString(mapOf("password" to password, "skip_password_checks" to false))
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

    override fun revokeSessions(providerUserId: String) {
        val list = call("list sessions") {
            client.get().uri("/v1/sessions?user_id={id}&status=active&limit={limit}", providerUserId, SESSION_PAGE_SIZE)
                .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
        }
        if (!list.status.is2xxSuccessful) unexpected("list sessions", list.status)
        // Clerk answers with a bare array or, on newer API versions, a page with the items under `data`.
        val root = parse(list.body, "list sessions")
        val sessions = (if (root.isArray) root else root.path("data")).toList().mapNotNull { it.stringField("id") }
        sessions.forEach { sessionId ->
            val response = call("revoke session") {
                client.post().uri("/v1/sessions/{id}/revoke", sessionId)
                    .exchange { _, res -> Response(res.statusCode, res.body.readAllBytes().decodeToString()) }
            }
            // A session that vanished meanwhile is as good as revoked.
            if (!response.status.is2xxSuccessful && response.status.value() != NOT_FOUND) unexpected("revoke session", response.status)
        }
    }

    /** Clerk reports 422 with a list of field errors; only the known causes are actionable. */
    private fun classifyRejection(body: String): CreateUserResult {
        val errors = fieldErrors(body, "create user")
        return when {
            "form_identifier_exists" in errors.codes -> CreateUserResult.UsernameTaken
            "password" in errors.params -> CreateUserResult.PasswordRejected
            else -> throw IdentityProviderUnavailableException("Clerk rejected create user with an unrecognised 422")
        }
    }

    private class FieldErrors(val codes: List<String>, val params: List<String>)

    private fun fieldErrors(body: String, operation: String): FieldErrors {
        // toList() first: JsonNode declares its own `map`, which would shadow the Kotlin one.
        val errors = parse(body, operation).path("errors").toList()
        return FieldErrors(
            codes = errors.map { it.stringField("code").orEmpty() },
            params = errors.map { it.path("meta").stringField("param_name").orEmpty() },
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
        /** A user holds a handful of sessions; Clerk's default page is 10, so ask for more to make one call enough. */
        const val SESSION_PAGE_SIZE = 100
    }
}
