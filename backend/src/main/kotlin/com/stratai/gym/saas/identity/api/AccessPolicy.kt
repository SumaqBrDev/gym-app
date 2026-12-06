package com.stratai.gym.saas.identity.api

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import org.springframework.modulith.NamedInterface

/** The caller of an operation. */
@NamedInterface("api")
data class AccessPrincipal(val userId: UserId, val gymId: GymId?, val role: Role)

/** The member whose data is being read and who is assigned to train them. */
@NamedInterface("api")
data class MemberAccess(val memberId: UserId, val gymId: GymId, val trainerId: UserId?)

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
