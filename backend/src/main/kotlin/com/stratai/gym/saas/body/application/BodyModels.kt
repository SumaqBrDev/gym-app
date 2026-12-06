package com.stratai.gym.saas.body.application

import com.stratai.gym.saas.shared.UserId
import java.math.BigDecimal

/** Why a body operation was refused. [message] is written for the caller and never contains request data. */
sealed class BodyException(message: String) : RuntimeException(message) {
    /** The caller's role may not do this. */
    class NotAllowed : BodyException("The caller's role may not do this")

    /** No such member for this caller; also what another gym's member, and a member the caller may not see, look like. */
    class NotFound : BodyException("Not found")

    class Invalid(message: String) : BodyException(message)
}

/** What is recorded about a member's body; every value is null until the member sets it. */
data class MemberBody(val heightCm: BigDecimal?, val startWeightKg: BigDecimal?, val currentWeightKg: BigDecimal?, val targetWeightKg: BigDecimal?)

/** The values a member sets; a null one is left as it is (nothing can be cleared). */
data class BodyChange(val heightCm: BigDecimal?, val startWeightKg: BigDecimal?, val currentWeightKg: BigDecimal?, val targetWeightKg: BigDecimal?)

/** Outbound port to the body columns of `member_profile`. Every method joins the caller's transaction. */
interface MemberBodyRepository {
    /** The body of [memberId], or null when the caller's tenant has no profile for them. */
    fun find(memberId: UserId): MemberBody?

    /** Applies [change] to the body of [memberId] and returns the result, or null when there is no such profile. */
    fun update(memberId: UserId, change: BodyChange): MemberBody?
}
