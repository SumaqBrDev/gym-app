package com.stratai.gym.saas.ui

import com.stratai.gym.saas.core.auth.AppSession
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.network.api.model.Role

/**
 * Tells [MembershipStatus] what `/me` says about the member who just signed in, so the renewal banner shows up front
 * instead of after a refused write. A server that does not report the membership leaves what the app already learned,
 * and the refusal of a write stays the fallback that sets the flag.
 */
fun MembershipStatus.seedFrom(session: AppSession) {
    val profile = (session as? AppSession.Ready)?.profile?.takeIf { it.role == Role.MEMBER } ?: return
    val membership = profile.membership ?: return
    if (membership.expired) markExpired(profile.userId) else markActive(profile.userId)
}
