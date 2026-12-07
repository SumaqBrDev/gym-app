package com.stratai.gym.saas.core.data

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Remembers which members are expired, so every screen shows the renewal banner without waiting for its own refused
 * write. It is seeded from `/me` when the session loads and set by a refused write (`403 MEMBERSHIP_EXPIRED`). The
 * server stays the judge: the flag never blocks a tap. It is cleared only by a successful write or a `/me` that says
 * active; a successful read proves nothing, because the server answers GETs for expired members too. Keyed by member,
 * so another member on the same device never inherits it.
 */
@Singleton
class MembershipStatus @Inject constructor() {
    private val expired = MutableStateFlow<Set<String>>(emptySet())

    fun isExpired(memberId: String): Flow<Boolean> = expired.map { memberId in it }

    fun markExpired(memberId: String) = expired.update { it + memberId }

    /** The server accepted a request from this member, so the membership is active. */
    fun markActive(memberId: String) = expired.update { it - memberId }
}
