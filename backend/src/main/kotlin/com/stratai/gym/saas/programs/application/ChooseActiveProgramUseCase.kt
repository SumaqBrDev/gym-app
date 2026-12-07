package com.stratai.gym.saas.programs.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.api.ActiveProgramChoice
import com.stratai.gym.saas.identity.api.ActiveProgramLink
import com.stratai.gym.saas.identity.api.MemberAccessReader
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * The member chooses which of their programs they follow (training-programs: Active program). Only the member does it,
 * for themselves: the staff assigns programs but never picks for them. The program must be one of theirs that was not
 * deleted, trainer-assigned or their own; whatever else it is looks like a program that does not exist.
 *
 * The program row is locked while the choice is written, so a deletion of that program at the same instant either
 * happens first (and the choice finds nothing) or after (and clears the choice). Two choices at once end with one of
 * them: the member's profile holds a single program id.
 */
@Service
@Transactional
class ChooseActiveProgramUseCase(
    private val programs: ProgramRepository,
    private val members: MemberAccessReader,
    private val activeLink: ActiveProgramLink,
) {
    /** Makes [programId] the active program of [memberId]; a null [programId] leaves them without one. */
    fun choose(memberId: UserId, programId: UUID?): ActiveProgramChoice {
        val caller = TenantContextHolder.require()
        if (caller.role != Role.MEMBER) throw ProgramException.NotAllowed()
        val principal = AccessPrincipal(caller.userId ?: throw ProgramException.NotAllowed(), caller.gymId, caller.role)
        members.find(memberId)?.takeIf { AccessPolicy.canChooseActiveProgram(principal, it) } ?: throw ProgramException.NotFound()
        if (programId != null) programs.findByIdForUpdate(memberId, programId) ?: throw ProgramException.NotFound()
        return activeLink.choose(memberId, programId)
    }
}
