package com.stratai.gym.saas.tenancy.application

import com.stratai.gym.saas.shared.GymId
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A gym is expiring soon when it is ACTIVE and its validity ends within this many days, today included (assumption A1). */
const val EXPIRING_SOON_DAYS = 15

/**
 * Gym counts, each evaluated in the gym's own timezone. [active] is ACTIVE and not expired, so [expiringSoon] is a
 * subset of it; [expired] is ACTIVE with a validity in the past; [inactive] is INACTIVE whatever its validity.
 */
data class GymCounts(val total: Int, val active: Int, val inactive: Int, val expired: Int, val expiringSoon: Int)

/** Accounts by role across the platform. Only usable (ACTIVE) accounts count; the superadmin is not a gym user. */
data class UserCounts(val gymAdmins: Int, val trainers: Int, val members: Int)

/** The MEMBER accounts of one gym; a count, never a member. */
data class GymMemberCount(val gymId: GymId, val code: String, val name: String, val members: Int)

/** An ACTIVE gym whose validity ends within [EXPIRING_SOON_DAYS]; [adminUsernames] are the gym's GYM_ADMIN logins. */
data class ExpiringGym(
    val gymId: GymId,
    val code: String,
    val name: String,
    val logoMediaId: UUID?,
    val validUntil: LocalDate,
    val daysLeft: Int,
    val adminUsernames: List<String>,
)

/** What the superadmin's dashboard shows (superadmin-dashboard). Aggregate and administrative data only, no member data. */
data class PlatformDashboard(
    val gyms: GymCounts,
    val users: UserCounts,
    val membersByGym: List<GymMemberCount>,
    val expiringSoon: List<ExpiringGym>,
)

/** Outbound port of the dashboard's read model. Joins the caller's transaction and is read-only. */
interface PlatformDashboardReader {
    /** The dashboard as it is at [at]; each gym's "today" is the date of [at] in the gym's timezone. */
    fun read(at: Instant): PlatformDashboard
}
