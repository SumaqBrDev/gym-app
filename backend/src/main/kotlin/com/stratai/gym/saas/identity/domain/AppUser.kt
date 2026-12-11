package com.stratai.gym.saas.identity.domain

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Lifecycle of a local account; only ACTIVE users may use the API. AWAITING_APPROVAL and REJECTED belong to self-registered accounts. */
enum class UserStatus { PENDING, ACTIVE, DISABLED, FAILED, AWAITING_APPROVAL, REJECTED }

/** How an account came to exist: created by a gym admin, or self-registered by the member (which needs approval). */
enum class UserOrigin { ADMIN, SELF }

/**
 * A local user. The local database, never a token claim, decides [role] and [gymId];
 * [gymId] is null only for the SUPERADMIN.
 */
data class AppUser(
    val id: UserId,
    val gymId: GymId?,
    val clerkUserId: String?,
    val username: String,
    val displayName: String,
    val role: Role,
    val status: UserStatus,
    val mustChangePassword: Boolean,
    /** Bumped by every state change; provisioning uses it as a fence token against stale requests. */
    val version: Long = 0,
    val origin: UserOrigin = UserOrigin.ADMIN,
    /** When a gym admin approved a self-registered account; always null for an admin-created one. */
    val approvedAt: Instant? = null,
)

/** A TRAINER or MEMBER as a gym admin manages it: the account plus what only members have (assigned trainer, membership end). */
data class UserDetail(val user: AppUser, val trainerId: UserId?, val membershipValidUntil: LocalDate?, val activeProgramId: UUID? = null, val activeProgramSince: LocalDate? = null)
