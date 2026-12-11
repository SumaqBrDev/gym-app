package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserDetail
import com.stratai.gym.saas.identity.domain.UserOrigin
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

/** Key of the transaction-scoped advisory lock that serialises the superadmin bootstrap across processes. */
internal const val SUPERADMIN_BOOTSTRAP_LOCK = 7_243_918_501L

/** A username is already used by another user of the same gym (compared case-insensitively). */
class DuplicateUsernameException : RuntimeException("Username already exists in this gym")

/** What a gym admin's user list asks for: only TRAINER and MEMBER rows are ever listed; [text] matches username or display name. */
data class UserFilter(val role: Role?, val status: UserStatus?, val text: String?, val limit: Int, val offset: Int)

/** Outbound port for local users. Implementations run inside the caller's transaction. */
interface AppUserRepository {
    /** The user [id] of any role with their member data (null for a non-member); row level security scopes it to the caller's gym. */
    fun findDetail(id: UserId): UserDetail?

    /** The ACTIVE members of [gymId] assigned to [trainerId], ordered by display name, then username, then id, at most [limit]. */
    fun findActiveMembersOfTrainer(gymId: GymId, trainerId: UserId, limit: Int): List<UserDetail>

    /** The TRAINERs and MEMBERs of [gymId] matching [filter], ordered by username, one page. */
    fun search(gymId: GymId, filter: UserFilter): List<UserDetail>

    /** How many TRAINERs and MEMBERs of [gymId] match [filter], ignoring its page. */
    fun count(gymId: GymId, filter: UserFilter): Long

    /**
     * Replaces the display name of the user [id] of [gymId] and returns the stored row, or null when there is no such
     * user in that gym (nothing changes then). The version is NOT advanced: a rename is not a state change, so it must
     * not fence out a user's own password change that is in flight.
     */
    fun updateDisplayName(id: UserId, gymId: GymId, displayName: String): UserDetail?

    /**
     * Resolves the user mapped to a verified Clerk `sub`. Row level security applies, so callers
     * resolving an identity before the tenant is known must run as the `SYSTEM` role.
     */
    fun findByClerkUserId(clerkUserId: String): AppUser?

    fun findById(id: UserId): AppUser?

    /** Every GYM_ADMIN of [gymId], whatever their status, ordered by username. Row level security applies. */
    fun findGymAdmins(gymId: GymId): List<AppUser>

    /**
     * Inserts a user of [origin] in PENDING, plus the member profile for a MEMBER ([membershipValidUntil] is required then).
     * An ADMIN-created user must change the generated password; a SELF-registered one keeps its own. Throws [DuplicateUsernameException] when the
     * gym already has the username.
     */
    fun insertPending(
        id: UserId,
        gymId: GymId,
        role: Role,
        username: String,
        displayName: String,
        membershipValidUntil: LocalDate?,
        origin: UserOrigin,
    )

    /**
     * Inserts the platform SUPERADMIN (no gym) in PENDING with `must_change_password` set. Throws
     * [DuplicateUsernameException] when a superadmin already has the username.
     */
    fun insertPendingSuperadmin(id: UserId, username: String, displayName: String)

    /** The status of every SUPERADMIN row. Only the SYSTEM role is guaranteed to see them. */
    fun superadminStatuses(): List<UserStatus>

    /** PENDING or FAILED SUPERADMIN rows untouched for [staleAfter], oldest first. Only the SYSTEM role is guaranteed to see them. */
    fun findStaleSuperadmins(staleAfter: Duration): List<AppUser>

    /**
     * Takes [SUPERADMIN_BOOTSTRAP_LOCK] until the transaction ends, so concurrent bootstraps queue up and the one that
     * runs second sees the row the first inserted.
     */
    fun lockSuperadminBootstrap()

    /** Like [findById] but locks the row until the transaction ends, so concurrent resumes of one user queue up. */
    fun findByIdForUpdate(id: UserId): AppUser?

    /**
     * Moves a FAILED user, or a PENDING one untouched for [staleAfter], back to PENDING and touches it.
     * Returns false (changing nothing) when the user is in any other state, which means another request
     * owns it. Call it after [findByIdForUpdate] so the decision is made on the locked row.
     */
    fun resume(id: UserId, staleAfter: Duration): Boolean

    /**
     * Links the Clerk user and settles the user by origin: an ADMIN-created user becomes ACTIVE and must change the generated
     * password; a SELF-registered one becomes AWAITING_APPROVAL (never ACTIVE: only an approval does that) and keeps its own password.
     * The reconciler shares this statement, so a crashed self-registration is settled the same way.
     * Only a PENDING user without a Clerk id whose version is still [fence] qualifies: returns false
     * (changing nothing) when another request took the user over, got there first or the user is gone.
     */
    fun activate(id: UserId, clerkUserId: String, fence: Long): Boolean

    /**
     * Sets the forced-password-change flag and ALWAYS advances the user's version, even when the flag was already set:
     * the version is the fence of [clearPasswordChange], so every reset invalidates the own changes that read the user before it.
     */
    fun requirePasswordChange(id: UserId)

    /**
     * Clears the forced-password-change flag when the user's version is still [fence] (the version read before the
     * password was changed); returns false (changing nothing) when the user was modified meanwhile, e.g. reset by an admin.
     */
    fun clearPasswordChange(id: UserId, fence: Long): Boolean

    /**
     * Ids of PENDING or FAILED users untouched for [staleAfter], oldest first, at most [limit]. Row level security
     * applies: only the SYSTEM role sees users of every gym. SUPERADMIN rows are never listed: the bootstrap command owns them.
     */
    fun findStaleIds(staleAfter: Duration, limit: Int): List<UserId>

    /**
     * How many self-registrations of [gymId] are still open: AWAITING_APPROVAL, or PENDING/FAILED on their way there.
     * A REJECTED one is closed and does not count.
     */
    fun countOpenSelfRegistrations(gymId: GymId): Long

    /**
     * Approves a self-registration: AWAITING_APPROVAL becomes ACTIVE and `approved_at` is set, when the user is a SELF
     * row in that status and its version is still [fence]. False (changing nothing) otherwise.
     */
    fun approve(id: UserId, fence: Long): Boolean

    /**
     * Ids of SELF users still AWAITING_APPROVAL that were created more than [olderThan] ago, oldest first, at most
     * [limit]. Row level security applies: only the SYSTEM role sees users of every gym.
     */
    fun findExpiredRegistrationIds(olderThan: Duration, limit: Int): List<UserId>

    /** Clears the assigned trainer of every member of [gymId] assigned to [trainerId]; returns how many members were unassigned. */
    fun unassignMembers(trainerId: UserId, gymId: GymId): Int

    /** Sets (or, with a null [trainerId], clears) the trainer of the member [memberId] of [gymId]; false when there is no such member profile. */
    fun assignTrainer(memberId: UserId, gymId: GymId, trainerId: UserId?): Boolean

    /** Leaves the member without an active program when [programId] is the one they follow. */
    fun clearActiveProgram(memberId: UserId, gymId: GymId, programId: UUID): Boolean

    /** Sets the program the member follows and the first day it counts for, or clears both with null; false when there is no such member profile. */
    fun setActiveProgram(memberId: UserId, gymId: GymId, programId: UUID?, since: LocalDate?): Boolean

    /** Sets the last day the member [memberId] of [gymId] may write; false when there is no such member profile. The user's version does not change. */
    fun setMembershipValidUntil(memberId: UserId, gymId: GymId, validUntil: LocalDate): Boolean

    /** Sets the status when the user's version is still [fence]; returns false (changing nothing) otherwise. */
    fun setStatus(id: UserId, status: UserStatus, fence: Long): Boolean

    /** Removes the user and its member profile when its version is still [fence] (provisioning compensation). */
    fun delete(id: UserId, fence: Long): Boolean
}
