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
    fun `only the member writes their own body data`() {
        assertTrue(AccessPolicy.canWriteMemberBody(principal(Role.MEMBER, userId = member.memberId), member))
        assertFalse(AccessPolicy.canWriteMemberBody(principal(Role.MEMBER), member))
        assertFalse(AccessPolicy.canWriteMemberBody(principal(Role.TRAINER, userId = trainer), member))
        assertFalse(AccessPolicy.canWriteMemberBody(principal(Role.GYM_ADMIN), member))
        assertFalse(AccessPolicy.canWriteMemberBody(principal(Role.SUPERADMIN, gymId = null), member))
    }

    @Test
    fun `only a gym admin with a gym creates trainers and members`() {
        listOf(Role.TRAINER, Role.MEMBER).forEach { assertTrue(AccessPolicy.canCreateUser(principal(Role.GYM_ADMIN), it), "$it") }
        listOf(Role.GYM_ADMIN, Role.SUPERADMIN, Role.SYSTEM).forEach {
            assertFalse(AccessPolicy.canCreateUser(principal(Role.GYM_ADMIN), it), "an admin must not create $it")
        }
        listOf(Role.MEMBER, Role.TRAINER, Role.SUPERADMIN, Role.SYSTEM).forEach {
            assertFalse(AccessPolicy.canCreateUser(principal(it, gymId = gym.takeIf { _ -> it != Role.SUPERADMIN && it != Role.SYSTEM }), Role.MEMBER), "$it")
        }
        assertFalse(AccessPolicy.canCreateUser(principal(Role.GYM_ADMIN, gymId = null), Role.MEMBER))
    }

    @Test
    fun `a gym admin resets trainers and members of their own gym only`() {
        listOf(Role.TRAINER, Role.MEMBER).forEach {
            assertTrue(AccessPolicy.canResetPassword(principal(Role.GYM_ADMIN), gym, it), "$it")
            assertFalse(AccessPolicy.canResetPassword(principal(Role.GYM_ADMIN), otherGym, it), "$it of another gym")
        }
        assertFalse(AccessPolicy.canResetPassword(principal(Role.GYM_ADMIN), gym, Role.GYM_ADMIN))
        assertFalse(AccessPolicy.canResetPassword(principal(Role.GYM_ADMIN), null, Role.SUPERADMIN))
        assertFalse(AccessPolicy.canResetPassword(principal(Role.TRAINER), gym, Role.MEMBER))
        assertFalse(AccessPolicy.canResetPassword(principal(Role.SUPERADMIN, gymId = null), gym, Role.MEMBER))
    }

    @Test
    fun `nobody reads a member of another gym even when the user ids match`() {
        val foreign = member.copy(gymId = otherGym)
        assertFalse(AccessPolicy.canReadMember(principal(Role.MEMBER, userId = member.memberId), foreign))
        assertFalse(AccessPolicy.canReadMember(principal(Role.TRAINER, userId = trainer), foreign))
    }

    @Test
    fun `the assigned trainer and the admin of the gym write a member's programs, and the member writes their own`() {
        assertTrue(AccessPolicy.canManageMemberPrograms(principal(Role.TRAINER, userId = trainer), member))
        assertTrue(AccessPolicy.canManageMemberPrograms(principal(Role.GYM_ADMIN), member))
        assertFalse(AccessPolicy.canManageMemberPrograms(principal(Role.TRAINER), member), "another trainer")
        assertFalse(AccessPolicy.canManageMemberPrograms(principal(Role.GYM_ADMIN, gymId = otherGym), member), "another gym")
        assertTrue(AccessPolicy.canManageMemberPrograms(principal(Role.MEMBER, userId = member.memberId), member), "their own")
        assertFalse(AccessPolicy.canManageMemberPrograms(principal(Role.MEMBER), member), "another member")
        assertFalse(AccessPolicy.canManageMemberPrograms(principal(Role.SUPERADMIN, gymId = null), member))
    }

    @Test
    fun `only the member chooses which of their programs they follow`() {
        assertTrue(AccessPolicy.canChooseActiveProgram(principal(Role.MEMBER, userId = member.memberId), member))
        assertFalse(AccessPolicy.canChooseActiveProgram(principal(Role.MEMBER), member), "another member")
        assertFalse(AccessPolicy.canChooseActiveProgram(principal(Role.MEMBER, userId = member.memberId, gymId = otherGym), member), "another gym")
        assertFalse(AccessPolicy.canChooseActiveProgram(principal(Role.TRAINER, userId = trainer), member))
        assertFalse(AccessPolicy.canChooseActiveProgram(principal(Role.GYM_ADMIN), member))
        assertFalse(AccessPolicy.canChooseActiveProgram(principal(Role.SUPERADMIN, gymId = null), member))
    }
}
