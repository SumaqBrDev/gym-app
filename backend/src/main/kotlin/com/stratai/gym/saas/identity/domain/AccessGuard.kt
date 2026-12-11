package com.stratai.gym.saas.identity.domain

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** What the request gate needs to know about a gym; [timezone] decides what "today" means for it. */
data class GymAccess(val active: Boolean, val validUntil: LocalDate, val timezone: ZoneId)

/** The caller as read from the local database: role, gym, status and the dates that gate writes. */
data class PrincipalSnapshot(
    val userId: UserId,
    val gymId: GymId?,
    val role: Role,
    val status: UserStatus,
    val mustChangePassword: Boolean,
    val gym: GymAccess?,
    val membershipValidUntil: LocalDate?,
)

/** Properties of the request that matter to the gate. */
data class RequestKind(val readOnly: Boolean, val allowedWhilePasswordChangePending: Boolean)

/** Why a request is refused; each name is the stable `code` of the problem response. */
enum class AccessDenial {
    FORBIDDEN, USER_DISABLED, GYM_INACTIVE, GYM_EXPIRED, ACCOUNT_PENDING_APPROVAL, ACCOUNT_REJECTED, PASSWORD_CHANGE_REQUIRED, MEMBERSHIP_EXPIRED,
}

/** The per-request gate. Dates are judged on the gym's calendar, never the server's. */
class AccessGuard(private val clock: Clock) {

    /** The first reason to refuse [request] from [principal], or null when it may proceed. */
    fun check(principal: PrincipalSnapshot, request: RequestKind): AccessDenial? {
        when (principal.status) {
            UserStatus.ACTIVE -> Unit
            UserStatus.DISABLED -> return AccessDenial.USER_DISABLED
            UserStatus.PENDING, UserStatus.FAILED -> return AccessDenial.FORBIDDEN
            // Judged after the gym checks below: a blocked gym refuses its pending and rejected members first.
            UserStatus.AWAITING_APPROVAL, UserStatus.REJECTED -> Unit
        }
        val gym = principal.gym
        val today = gym?.let { LocalDate.now(clock.withZone(it.timezone)) }
        if (gym != null) {
            if (!gym.active) return AccessDenial.GYM_INACTIVE
            if (today!! > gym.validUntil) return AccessDenial.GYM_EXPIRED
        }
        if (principal.status == UserStatus.AWAITING_APPROVAL) return AccessDenial.ACCOUNT_PENDING_APPROVAL
        if (principal.status == UserStatus.REJECTED) return AccessDenial.ACCOUNT_REJECTED
        if (principal.mustChangePassword && !request.allowedWhilePasswordChangePending) {
            return AccessDenial.PASSWORD_CHANGE_REQUIRED
        }
        val membershipEnd = principal.membershipValidUntil
        if (principal.role == Role.MEMBER && !request.readOnly && today != null && membershipEnd != null && today > membershipEnd) {
            return AccessDenial.MEMBERSHIP_EXPIRED
        }
        return null
    }
}
