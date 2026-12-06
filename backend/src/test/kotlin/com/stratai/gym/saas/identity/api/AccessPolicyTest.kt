package com.stratai.gym.saas.identity.api

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Who may read a member's data (identity-access: Roles). */
class AccessPolicyTest {
    private val gym = GymId(UUID.randomUUID())
    private val otherGym = GymId(UUID.randomUUID())
    private val trainer = UserId(UUID.randomUUID())
    private val member = MemberAccess(memberId = UserId(UUID.randomUUID()), gymId = gym, trainerId = trainer)

    private fun principal(role: Role, gymId: GymId? = gym, userId: UserId = UserId(UUID.randomUUID())) =
        AccessPrincipal(userId, gymId, role)

    @Test
    fun `a member reads only themselves`() {
        assertTrue(AccessPolicy.canReadMember(principal(Role.MEMBER, userId = member.memberId), member))
        assertFalse(AccessPolicy.canReadMember(principal(Role.MEMBER), member))
    }

    @Test
    fun `a trainer reads only the members assigned to them`() {
        assertTrue(AccessPolicy.canReadMember(principal(Role.TRAINER, userId = trainer), member))
        assertFalse(AccessPolicy.canReadMember(principal(Role.TRAINER), member))
        assertFalse(AccessPolicy.canReadMember(principal(Role.TRAINER, userId = trainer), member.copy(trainerId = null)))
    }

    @Test
    fun `a gym admin reads every member of their own gym only`() {
        assertTrue(AccessPolicy.canReadMember(principal(Role.GYM_ADMIN), member))
        assertFalse(AccessPolicy.canReadMember(principal(Role.GYM_ADMIN, gymId = otherGym), member))
    }

    @Test
    fun `the superadmin and the system never read member data`() {
        assertFalse(AccessPolicy.canReadMember(principal(Role.SUPERADMIN, gymId = null), member))
        assertFalse(AccessPolicy.canReadMember(principal(Role.SYSTEM, gymId = null), member))
    }

    @Test
    fun `nobody reads a member of another gym even when the user ids match`() {
        val foreign = member.copy(gymId = otherGym)
        assertFalse(AccessPolicy.canReadMember(principal(Role.MEMBER, userId = member.memberId), foreign))
        assertFalse(AccessPolicy.canReadMember(principal(Role.TRAINER, userId = trainer), foreign))
    }
}
