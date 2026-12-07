package com.stratai.gym.saas.identity.api

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import java.util.UUID
import org.springframework.modulith.NamedInterface

/** The caller of an operation. */
@NamedInterface("api")
data class AccessPrincipal(val userId: UserId, val gymId: GymId?, val role: Role)

/**
 * The member whose data is being read, who is assigned to train them, and the program they follow, if any, with the first
 * day it counts for.
 */
@NamedInterface("api")
data class MemberAccess(
    val memberId: UserId,
    val gymId: GymId,
    val trainerId: UserId?,
    val activeProgramId: UUID? = null,
    val activeProgramSince: LocalDate? = null,
)

/** Cross-cutting authorization rules other modules apply before reading member data (identity-access: Roles). */
@NamedInterface("api")
object AccessPolicy {

    /**
     * MEMBER reads self, TRAINER reads assigned members, GYM_ADMIN reads their own gym.
     * SUPERADMIN and SYSTEM never read member data, and nobody reads across gyms.
     */
    fun canReadMember(principal: AccessPrincipal, member: MemberAccess): Boolean {
        if (principal.gymId != member.gymId) return false
        return when (principal.role) {
            Role.MEMBER -> principal.userId == member.memberId
            Role.TRAINER -> principal.userId == member.trainerId
            Role.GYM_ADMIN -> true
            Role.SUPERADMIN, Role.SYSTEM -> false
        }
    }

    /**
     * Who writes the programs of a member: the TRAINER assigned to them, the GYM_ADMIN of their gym, and the member for
     * themselves. Nobody else, and nobody across gyms.
     */
    fun canManageMemberPrograms(principal: AccessPrincipal, member: MemberAccess): Boolean =
        principal.role in PROGRAM_WRITERS && canReadMember(principal, member)

    /** Which of their programs a member follows is their own choice; the staff assigns programs but never picks for them. */
    fun canChooseActiveProgram(principal: AccessPrincipal, member: MemberAccess): Boolean =
        principal.role == Role.MEMBER && canReadMember(principal, member)

    /** Only the member records what they did (workout-tracking: Read-only and tenancy); the staff reads their logs but never writes them. */
    fun canLogWorkouts(principal: AccessPrincipal, member: MemberAccess): Boolean =
        principal.role == Role.MEMBER && canReadMember(principal, member)

    /** Body data and progress photos are the member's own to write (body-tracking: Privacy and access); the staff reads them and never writes. */
    fun canWriteMemberBody(principal: AccessPrincipal, member: MemberAccess): Boolean =
        principal.role == Role.MEMBER && canReadMember(principal, member)

    /**
     * GYM_ADMIN creates TRAINER and MEMBER accounts, in their own gym only (account-provisioning: Who creates
     * whom). Gym admins are created by the SUPERADMIN through the platform endpoints, which apply their own rule.
     */
    fun canCreateUser(principal: AccessPrincipal, role: Role): Boolean =
        principal.role == Role.GYM_ADMIN && principal.gymId != null && role in GYM_ADMIN_MANAGED_ROLES

    /** GYM_ADMIN regenerates the password of a TRAINER or MEMBER of their own gym, never of another admin. */
    fun canResetPassword(principal: AccessPrincipal, targetGymId: GymId?, targetRole: Role): Boolean =
        principal.role == Role.GYM_ADMIN && principal.gymId != null && principal.gymId == targetGymId &&
            targetRole in GYM_ADMIN_MANAGED_ROLES

    /** Only a GYM_ADMIN administers the accounts of a gym (identity-access: Roles, "Manage gym users": own gym). */
    fun canManageUsers(principal: AccessPrincipal): Boolean = principal.role == Role.GYM_ADMIN && principal.gymId != null

    /** A GYM_ADMIN administers the TRAINERs and MEMBERs of their own gym, never another admin or another gym's users. */
    fun canManageUser(principal: AccessPrincipal, targetGymId: GymId?, targetRole: Role): Boolean =
        canManageUsers(principal) && principal.gymId == targetGymId && targetRole in GYM_ADMIN_MANAGED_ROLES

    /** Only a MEMBER is deleted (account-provisioning: Deactivate and delete users); a trainer is deactivated instead. */
    fun canDeleteUser(targetRole: Role): Boolean = targetRole == Role.MEMBER

    /** Only the SUPERADMIN creates the GYM_ADMIN of a gym (account-provisioning: Who creates whom). */
    fun canCreateGymAdmin(principal: AccessPrincipal): Boolean = principal.role == Role.SUPERADMIN

    /** Only the SUPERADMIN lists the admins of a gym, so it can offer a password reset for the existing ones. */
    fun canListGymAdmins(principal: AccessPrincipal): Boolean = principal.role == Role.SUPERADMIN

    /** The SUPERADMIN regenerates the password of any GYM_ADMIN, and of nobody else: gym staff belong to their own admin. */
    fun canResetGymAdminPassword(principal: AccessPrincipal, targetRole: Role): Boolean =
        principal.role == Role.SUPERADMIN && targetRole == Role.GYM_ADMIN

    private val GYM_ADMIN_MANAGED_ROLES = setOf(Role.TRAINER, Role.MEMBER)
    private val PROGRAM_WRITERS = setOf(Role.TRAINER, Role.GYM_ADMIN, Role.MEMBER)
}

/**
 * The language of a gym (`es`, `en` or `pt-BR`), which is the language of the server content its users read
 * (localization: Translated server content). It joins the caller's transaction.
 */
@NamedInterface("api")
interface GymLanguageReader {
    /** The language of [gymId], or null when the gym is not visible to the caller. */
    fun languageOf(gymId: GymId): String?
}

/** Finds the member a request is about, as the caller's tenant sees it; joins the caller's transaction. */
@NamedInterface("api")
interface MemberAccessReader {
    /** The MEMBER [memberId], or null when there is no such member in a gym the caller can see. */
    fun find(memberId: UserId): MemberAccess?
}

/** A member as a trainer sees them in their list: who they are and the program they follow, if any. */
@NamedInterface("api")
data class AssignedMember(val memberId: UserId, val username: String, val displayName: String, val activeProgramId: UUID?)

/** The members a trainer is assigned to, read in one query whatever their number; joins the caller's transaction. */
@NamedInterface("api")
interface TrainerRoster {
    /**
     * The ACTIVE members of the caller's gym assigned to [trainerId], ordered by display name, then username, at most [limit].
     * Members that cannot sign in (disabled or not yet provisioned) are not part of it.
     */
    fun activeMembersOf(trainerId: UserId, limit: Int): List<AssignedMember>
}

/** The calendar of a gym: what day it is there now, which is what "today" means to everything its members do. */
@NamedInterface("api")
interface GymCalendar {
    /** The date it is now in [gymId]'s timezone, or null when the gym is not visible to the caller. */
    fun today(gymId: GymId): LocalDate?
}

/** The program a member follows and the first day it counts for, a date on the calendar of their gym; both null when there is none. */
@NamedInterface("api")
data class ActiveProgramChoice(val programId: UUID?, val since: LocalDate?)

/** What the programs do to the program a member follows, which is stored with the member's profile. */
@NamedInterface("api")
interface ActiveProgramLink {
    /** Leaves [memberId] without an active program if [programId] is it. */
    fun clearIfActive(memberId: UserId, programId: UUID)

    /**
     * Makes [programId] the program [memberId] follows, or with null leaves them without one; the previous one stops being
     * it in the same write. A program that is already the active one keeps its date; a new one starts today, on the
     * calendar of the member's gym. The caller has checked that the program is the member's.
     */
    fun choose(memberId: UserId, programId: UUID?): ActiveProgramChoice
}
