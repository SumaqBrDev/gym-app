package com.stratai.gym.saas.core.network.session

/** Why an authenticated user is blocked from using the app. */
enum class BlockReason { GYM_INACTIVE, GYM_EXPIRED, USER_DISABLED, ACCOUNT_PENDING_APPROVAL, ACCOUNT_REJECTED }

/** A change in the user's session state detected from an API response; the app routes each to a screen. */
sealed interface SessionEvent {
    /** The token was rejected (401): show sign-in. */
    data object Unauthenticated : SessionEvent

    /** The gym or the account is blocked (403): show the blocked screen for [reason]. */
    data class Blocked(val reason: BlockReason) : SessionEvent

    /** The user must set a new password before anything else (403): show change-password. */
    data object PasswordChangeRequired : SessionEvent

    /** The member's membership expired; reads still work but writes are refused (403): show a renewal banner. */
    data object MembershipExpired : SessionEvent
}

/**
 * The last blocking state seen on the session, kept so a screen that subscribes after the response arrived does
 * not miss it. [MembershipExpired][SessionEvent.MembershipExpired] is a banner, not a block, so it has no state.
 */
sealed interface SessionState {
    /** No blocking response has been seen since the last [SessionEvents.reset]. */
    data object Active : SessionState

    data object Unauthenticated : SessionState

    data class Blocked(val reason: BlockReason) : SessionState

    data object PasswordChangeRequired : SessionState
}
