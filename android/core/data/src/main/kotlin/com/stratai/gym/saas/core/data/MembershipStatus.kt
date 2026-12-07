package com.stratai.gym.saas.core.data

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Remembers that a member's membership expired, so every screen goes read-only without waiting for its own refused
 * write. The API has no membership flag on `/me` or `/today`: the signal is a `403 MEMBERSHIP_EXPIRED` answer.
 * Keyed by member, so another member signing in on the same device never inherits it.
 */
@Singleton
class MembershipStatus @Inject constructor() {
    private val expired = MutableStateFlow<String?>(null)

    fun isExpired(memberId: String): Flow<Boolean> = expired.map { it == memberId }

    fun markExpired(memberId: String) {
        expired.value = memberId
    }

    /** A write succeeded, so the membership was renewed. */
    fun markActive(memberId: String) {
        expired.compareAndSet(memberId, null)
    }
}
