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
}
