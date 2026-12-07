package com.stratai.gym.saas.core.data

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Remembers which members the server last refused with `403 MEMBERSHIP_EXPIRED`, so every screen shows the renewal
 * banner without waiting for its own refused write. The API has no membership flag on `/me` or `/today`, so the
 * server stays the judge: the flag never blocks a tap, it is cleared by the next successful `today` read or write,
 * and set again by the next refusal. Keyed by member, so another member on the same device never inherits it.
 */
@Singleton
class MembershipStatus @Inject constructor() {
    private val expired = MutableStateFlow<Set<String>>(emptySet())

    fun isExpired(memberId: String): Flow<Boolean> = expired.map { memberId in it }

    fun markExpired(memberId: String) = expired.update { it + memberId }

    /** The server accepted a request from this member, so the membership is active. */
    fun markActive(memberId: String) = expired.update { it - memberId }
}
