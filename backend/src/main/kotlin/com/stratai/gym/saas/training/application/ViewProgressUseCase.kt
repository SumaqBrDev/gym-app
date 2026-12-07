package com.stratai.gym.saas.training.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.api.GymCalendar
import com.stratai.gym.saas.identity.api.MemberAccessReader
import com.stratai.gym.saas.programs.api.ProgramSchedule
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.domain.Period
import com.stratai.gym.saas.training.domain.PeriodKind
import com.stratai.gym.saas.training.domain.PeriodResolver
import com.stratai.gym.saas.training.domain.Progress
import com.stratai.gym.saas.training.domain.ProgressCalculator
import java.time.LocalDate
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** A member's progress over [period] for the program they follow, [programId], which is null when they follow none. */
data class MemberProgress(val period: Period, val programId: UUID?, val progress: Progress)

/**
 * The progress of a member over the week or month that contains a date (progress-metrics). The date defaults to today on
 * the gym's calendar. The member, their assigned trainer and the admin of their gym read it; a member whose membership
 * expired still can, because it is a read.
 */
@Service
@Transactional
class ViewProgressUseCase(
    private val members: MemberAccessReader,
    private val calendar: GymCalendar,
    private val schedule: ProgramSchedule,
    private val readModel: ProgressReadModel,
) {
    fun view(memberId: UserId, kind: PeriodKind, date: LocalDate?): MemberProgress {
        val caller = TenantContextHolder.require()
        if (caller.role !in READERS) throw TrainingException.NotAllowed()
        val principal = AccessPrincipal(caller.userId ?: throw TrainingException.NotAllowed(), caller.gymId, caller.role)
        val member = members.find(memberId)?.takeIf { AccessPolicy.canReadMember(principal, it) } ?: throw TrainingException.NotFound()
        val period = PeriodResolver.resolve(kind, date ?: calendar.today(member.gymId) ?: throw TrainingException.NotFound())
        val programId = member.activeProgramId
        val program = programId?.let(schedule::find)
        val counts = if (program != null) readModel.countsOf(memberId, program.id, period) else ProgressCounts(0, 0)
        val progress = ProgressCalculator.compute(period, program?.days?.associate { it.weekday to it.exercises.size }, counts.executed, counts.attendedDays)
        return MemberProgress(period, program?.id, progress)
    }

    private companion object {
        val READERS = setOf(Role.MEMBER, Role.TRAINER, Role.GYM_ADMIN)
    }
}
