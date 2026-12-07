package com.stratai.gym.saas.identity.application

/** Why a password operation failed; each case maps to its own API error in the adapter. Messages never contain passwords. */
sealed class PasswordException(message: String) : RuntimeException(message) {
    /** No such user in the caller's gym (another gym's user is indistinguishable from a missing one). */
    class UserNotFound : PasswordException("User not found")

    /** The caller may not manage this user's password. */
    class NotAllowed : PasswordException("Not allowed to manage this user's password")

    /** The user has no usable account yet (never provisioned, failed or disabled), so there is no password to replace. */
    class AccountNotActive : PasswordException("The user's account is not active")

    /** The new password does not meet the identity provider's rules (too short, too weak, breached). */
    class PasswordRejected(message: String) : PasswordException(message)

    /** The caller's current password, sent to authorize the change, does not match. */
    class CurrentPasswordInvalid : PasswordException("The current password is incorrect")

    /** An administrator reset the password while the change ran: the flag stays set and the user must change it again. */
    class ChangeSuperseded : PasswordException("The password was reset by an administrator meanwhile; change it again")

    /** The caller used up the password change attempts of the current window; retry after [retryAfterSeconds]. */
    class TooManyAttempts(val retryAfterSeconds: Long) : PasswordException("Too many password change attempts; try again later")

    /** The identity provider or the local write failed; the request may be retried. */
    class Unavailable(message: String) : PasswordException(message)
}
