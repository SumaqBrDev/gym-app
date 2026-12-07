package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.ActiveProgramChoice
import com.stratai.gym.saas.identity.api.ActiveProgramLink
import com.stratai.gym.saas.identity.api.AssignedMember
import com.stratai.gym.saas.identity.api.MemberAccess
import com.stratai.gym.saas.identity.api.MemberAccessReader
import com.stratai.gym.saas.identity.api.TrainerRoster
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The member-facing parts of the user tables that other modules use; both join the caller's transaction. */
@Service
@Transactional
class MemberDirectoryService(
    private val users: AppUserRepository,
    private val gyms: GymBrandingReader,
    private val clock: Clock,
) : MemberAccessReader, ActiveProgramLink, TrainerRoster {

    override fun activeMembersOf(trainerId: UserId, limit: Int): List<AssignedMember> {
        val gymId = checkNotNull(TenantContextHolder.require().gymId) { "A trainer's members are always listed inside a gym" }
        return users.findActiveMembersOfTrainer(gymId, trainerId, limit)
            .map { AssignedMember(it.user.id, it.user.username, it.user.displayName, it.activeProgramId) }
    }

    override fun find(memberId: UserId): MemberAccess? {
        val detail = users.findDetail(memberId) ?: return null
        val gymId = detail.user.gymId ?: return null
        if (detail.user.role != Role.MEMBER) return null
        return MemberAccess(memberId, gymId, detail.trainerId, detail.activeProgramId, detail.activeProgramSince)
    }

    override fun clearIfActive(memberId: UserId, programId: UUID) {
        val gymId = checkNotNull(TenantContextHolder.require().gymId) { "A program is always changed inside a gym" }
        users.clearActiveProgram(memberId, gymId, programId)
    }

    override fun choose(memberId: UserId, programId: UUID?): ActiveProgramChoice {
        val gymId = checkNotNull(TenantContextHolder.require().gymId) { "A program is always chosen inside a gym" }
        val current = users.findDetail(memberId)
        if (current?.activeProgramId == programId) return ActiveProgramChoice(current?.activeProgramId, current?.activeProgramSince)
        val since = programId?.let { today(gymId) }
        check(users.setActiveProgram(memberId, gymId, programId, since)) { "The member has no profile in this gym" }
        return ActiveProgramChoice(programId, since)
    }

    /** The date it is now in the gym, on the gym's own calendar. */
    private fun today(gymId: GymId): LocalDate {
        val timezone = checkNotNull(gyms.findById(gymId)) { "The gym is not visible to its own member" }.timezone
        return LocalDate.now(clock.withZone(ZoneId.of(timezone)))
    }
}
