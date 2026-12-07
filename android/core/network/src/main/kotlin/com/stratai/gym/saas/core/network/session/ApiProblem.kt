package com.stratai.gym.saas.core.network.session

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** RFC 9457 problem details as returned by the API (`application/problem+json`). */
@Serializable
data class ApiProblem(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
    val instance: String? = null,
    /** Stable machine-readable code; kept as a string so a code added by the backend never breaks parsing. */
    val code: String,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Parses a problem body, or returns null when it is not a problem (malformed, or without a `code`). */
        fun parse(body: String): ApiProblem? = try {
            json.decodeFromString<ApiProblem>(body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
