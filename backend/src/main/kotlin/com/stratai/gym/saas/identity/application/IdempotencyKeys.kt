package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId

/** A key a gym already used: the request it carried and the user it produced. */
data class IdempotencyRecord(val fingerprint: String, val userId: UserId)

/** Outbound port for `Idempotency-Key` bookkeeping. Implementations run inside the caller's transaction. */
interface IdempotencyKeys {
    /**
     * Claims [key] for [gymId] pointing at [userId], which must be inserted in the same transaction.
     * Returns null when the claim succeeded, or the earlier record when the gym already used the key.
     */
    fun claim(gymId: GymId, key: String, fingerprint: String, userId: UserId): IdempotencyRecord?
}
