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

    /** The provider refuses the username itself (character set or length); retrying with the same one cannot succeed. Nothing was created at the provider. */
    data object UsernameRejected : CreateUserResult
}

/** Outcome of setting a user's password in the identity provider; transport failures are exceptions instead. */
sealed interface UpdatePasswordResult {
    data object Updated : UpdatePasswordResult

    /** The provider refused the password (breached, too weak or too short). */
    data object Rejected : UpdatePasswordResult
}

/** Outcome of banning a user in the identity provider; transport failures are exceptions instead. */
enum class BanResult {
    /** The user is banned (or no longer exists there): the provider revoked its sessions and refuses further sign-ins. */
    Banned,

    /** The provider's plan does not offer banning; the local DISABLED status is then the only enforcement. */
    NotAvailable,
}

/** A user as the provider holds it: its own id and the external id (our local user id) it was tagged with, if any. */
data class ProviderUser(val providerUserId: String, val externalId: String?)

/**
 * The provider could not be asked or did not give a usable answer (timeout, 5xx, rejected
 * credentials, unexpected response). The call may or may not have taken effect on the provider.
 * Messages never contain credentials.
 */
open class IdentityProviderUnavailableException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * The provider is reachable but configured in a way this platform cannot work with (for example it requires an email
 * the platform never sends). It is our configuration, not the caller's fault, so callers treat it like any
 * unavailability (a 5xx); the message names the fix and holds no credentials.
 */
class IdentityProviderMisconfiguredException(message: String) : IdentityProviderUnavailableException(message)

/**
 * Outbound port to the system that authenticates users (Clerk). Our own database stays the source
 * of truth; users are correlated through `externalId`, the local user id.
 */
interface IdentityProvider {
    /** Creates a user whose login is [username] with [password], tagged with [externalId]. */
    fun createUser(username: String, password: String, externalId: UserId): CreateUserResult

    /**
     * The provider id of the user tagged with [externalId], or null when there is none. The provider's filter is not
     * trusted: only a user whose own external id equals [externalId] counts.
     */
    fun findByExternalId(externalId: UserId): String?

    /** The user holding exactly [username] (the provider's filter is not trusted), or null when there is none. */
    fun findByUsername(username: String): ProviderUser?

    /** Deletes the user; deleting one that no longer exists succeeds. */
    fun deleteUser(providerUserId: String)

    /**
     * Bans the user: its sessions are revoked and it cannot sign in again. Idempotent; banning one that no longer exists
     * is [BanResult.Banned]. A plan without the feature is [BanResult.NotAvailable]; anything else that fails is an
     * [IdentityProviderUnavailableException].
     */
    fun banUser(providerUserId: String): BanResult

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
