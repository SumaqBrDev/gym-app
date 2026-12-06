package com.stratai.gym.saas.identity.adapter.`in`.security

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Clerk settings, bound from `CLERK_FRONTEND_API` (the issuer and base of the JWKS URL) and
 * `CLERK_ALLOWED_PARTIES` (comma-separated origins allowed in the `azp` claim). Both are mandatory:
 * a missing value stops the application at startup instead of silently accepting tokens.
 */
@ConfigurationProperties("clerk")
data class ClerkProperties(
    val frontendApi: String,
    val allowedParties: List<String>,
) {
    /** Expected `iss` claim: the frontend API without a trailing slash, exactly as Clerk issues it. */
    val issuer: String = frontendApi.trim().trimEnd('/')

    /** Where Clerk publishes the keys that sign session tokens. */
    val jwksUri: String = "$issuer/.well-known/jwks.json"

    /** The allowlist with blanks removed, so an empty entry can never match anything. */
    val parties: Set<String> = allowedParties.map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    init {
        require(issuer.isNotEmpty()) { "CLERK_FRONTEND_API (clerk.frontend-api) must not be blank" }
        // Boot leaves an unresolved `${VAR}` placeholder as literal text, so a missing variable is caught here.
        require(isAbsoluteHttpUri(issuer)) {
            "CLERK_FRONTEND_API (clerk.frontend-api) must be an absolute http(s) URL, e.g. https://example.clerk.accounts.dev"
        }
        require(parties.isNotEmpty()) { "CLERK_ALLOWED_PARTIES (clerk.allowed-parties) must list at least one origin" }
        require(parties.none { it.contains("\${") }) { "CLERK_ALLOWED_PARTIES (clerk.allowed-parties) is not resolved" }
    }

    private fun isAbsoluteHttpUri(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme in setOf("http", "https") && !uri.host.isNullOrEmpty()
    }.getOrDefault(false)
}
