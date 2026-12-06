package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.shared.UserId

/** Outcome of creating a user in the identity provider; transport failures are exceptions instead. */
sealed interface CreateUserResult {
    /** The provider created the user and assigned [providerUserId]. */
    data class Created(val providerUserId: String) : CreateUserResult

    /** The provider refused the password (breached, too weak or too short); a new one may be tried. */
    data object PasswordRejected : CreateUserResult

    /** The provider already holds a user with this username. */
    data object UsernameTaken : CreateUserResult
}

/** Outcome of setting a user's password in the identity provider; transport failures are exceptions instead. */
sealed interface UpdatePasswordResult {
    data object Updated : UpdatePasswordResult

    /** The provider refused the password (breached, too weak or too short). */
    data object Rejected : UpdatePasswordResult
}

/**
 * The provider could not be asked or did not give a usable answer (timeout, 5xx, rejected
 * credentials, unexpected response). The call may or may not have taken effect on the provider.
 * Messages never contain credentials.
 */
class IdentityProviderUnavailableException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Outbound port to the system that authenticates users (Clerk). Our own database stays the source
 * of truth; users are correlated through `externalId`, the local user id.
 */
interface IdentityProvider {
    /** Creates a user whose login is [username] with [password], tagged with [externalId]. */
    fun createUser(username: String, password: String, externalId: UserId): CreateUserResult

    /** The provider id of the user tagged with [externalId], or null when there is none. */
    fun findByExternalId(externalId: UserId): String?

    /** Deletes the user; deleting one that no longer exists succeeds. */
    fun deleteUser(providerUserId: String)

    /**
     * Whether [password] is the user's current password. A wrong password is a normal answer (false), not a failure.
     * Anything else the provider cannot answer is an [IdentityProviderUnavailableException].
     */
    fun verifyPassword(providerUserId: String, password: String): Boolean

    /**
     * Replaces the user's password and, in the same call, signs the user out of every active session, so the previous
     * password and any session opened with it stop working. The provider's own checks (length, breach list) stay on,
     * hence [UpdatePasswordResult.Rejected].
     */
    fun updatePassword(providerUserId: String, password: String): UpdatePasswordResult

}
