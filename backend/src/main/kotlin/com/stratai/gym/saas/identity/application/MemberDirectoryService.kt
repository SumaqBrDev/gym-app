package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.ActiveProgramLink
import com.stratai.gym.saas.identity.api.MemberAccess
import com.stratai.gym.saas.identity.api.MemberAccessReader
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The member-facing parts of the user tables that other modules use; both join the caller's transaction. */
@Service
@Transactional
class MemberDirectoryService(private val users: AppUserRepository) : MemberAccessReader, ActiveProgramLink {

    override fun find(memberId: UserId): MemberAccess? {
        val detail = users.findDetail(memberId) ?: return null
        val gymId = detail.user.gymId ?: return null
        if (detail.user.role != Role.MEMBER) return null
        return MemberAccess(memberId, gymId, detail.trainerId, detail.activeProgramId)
    }

    override fun clearIfActive(memberId: UserId, programId: UUID) {
        val gymId = checkNotNull(TenantContextHolder.require().gymId) { "A program is always changed inside a gym" }
        users.clearActiveProgram(memberId, gymId, programId)
    }
}
