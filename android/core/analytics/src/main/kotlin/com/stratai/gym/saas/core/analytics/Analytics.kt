package com.stratai.gym.saas.core.analytics

import com.posthog.PostHog

/**
 * Product analytics behind a narrow interface. Only opaque identifiers are accepted: never pass a username, display
 * name, email or any other personal data.
 */
interface Analytics {
    /** Associates events with the local user id and, when known, the gym group. */
    fun identify(userId: String, gymId: String?)

    /** Forgets the identity; call on sign-out so the next user is not linked to the previous one. */
    fun reset()
}

/** Used when no PostHog key is configured: every call is ignored. */
object NoOpAnalytics : Analytics {
    override fun identify(userId: String, gymId: String?) = Unit

    override fun reset() = Unit
}

/** PostHog-backed implementation; the SDK must already be set up (see [AnalyticsModule]). */
class PostHogAnalytics : Analytics {
    override fun identify(userId: String, gymId: String?) {
        PostHog.identify(userId)
        if (gymId != null) PostHog.group("gym", gymId)
    }

    override fun reset() {
        PostHog.reset()
    }
}
