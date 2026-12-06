package com.stratai.gym.saas.identity.adapter.`in`.security

import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jwt.Jwt

private const val INVALID_TOKEN = "invalid_token"

/**
 * Checks the authorised party (`azp`), the origin that requested the token. Clerk omits the claim
 * for some token types, so an absent claim passes (design D5); a present one must be allowlisted.
 */
class AuthorizedPartyValidator(private val allowedParties: Set<String>) : OAuth2TokenValidator<Jwt> {
    override fun validate(token: Jwt): OAuth2TokenValidatorResult {
        val party = token.getClaimAsString("azp") ?: return OAuth2TokenValidatorResult.success()
        return if (party in allowedParties) {
            OAuth2TokenValidatorResult.success()
        } else {
            OAuth2TokenValidatorResult.failure(OAuth2Error(INVALID_TOKEN, "The azp claim is not an allowed party", null))
        }
    }
}

/** A token without a subject cannot be mapped to a local user, so it is invalid. */
class SubjectValidator : OAuth2TokenValidator<Jwt> {
    override fun validate(token: Jwt): OAuth2TokenValidatorResult =
        if (token.subject.isNullOrBlank()) {
            OAuth2TokenValidatorResult.failure(OAuth2Error(INVALID_TOKEN, "The sub claim is missing", null))
        } else {
            OAuth2TokenValidatorResult.success()
        }
}

/** Clerk marks a session that has not completed its sign-in tasks as `pending`; it must not reach the API. */
class SessionStatusValidator : OAuth2TokenValidator<Jwt> {
    override fun validate(token: Jwt): OAuth2TokenValidatorResult =
        if (token.getClaimAsString("sts") == PENDING_SESSION) {
            OAuth2TokenValidatorResult.failure(OAuth2Error(INVALID_TOKEN, "The session is pending", null))
        } else {
            OAuth2TokenValidatorResult.success()
        }

    private companion object {
        const val PENDING_SESSION = "pending"
    }
}
