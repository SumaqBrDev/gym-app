package com.stratai.gym.saas.training.application

import com.stratai.gym.saas.identity.api.GymCalendar
import com.stratai.gym.saas.identity.api.TrainerRoster
import com.stratai.gym.saas.programs.api.ProgramSchedule
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.domain.PeriodKind
import com.stratai.gym.saas.training.domain.PeriodResolver
import com.stratai.gym.saas.training.domain.ProgressCalculator
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** A member of a trainer's list; [monthlyProgress] is null unless it was asked for. */
data class TrainerMember(val memberId: UserId, val username: String, val displayName: String, val monthlyProgress: MemberProgress?)

/**
 * The trainer's overview (progress-metrics: Trainer overview): the ACTIVE members assigned to the caller, each with the
 * progress of the current month on the gym's calendar when asked. Only a TRAINER has assigned members, so any other role is
 * refused. The list is capped at [MAX_MEMBERS] and never pages, so a trainer with more members sees the first of them by name.
 * The members, their programs and their counts are read in a number of queries that does not depend on how many there are;
 * the percentages are computed in memory with the same [ProgressCalculator] a single member's progress uses.
 */
@Service
@Transactional
class ListTrainerMembersUseCase(
    private val roster: TrainerRoster,
    private val calendar: GymCalendar,
    private val schedule: ProgramSchedule,
    private val readModel: ProgressReadModel,
) {
    fun list(withMonthlyProgress: Boolean): List<TrainerMember> {
        val caller = TenantContextHolder.require()
        if (caller.role != Role.TRAINER) throw TrainingException.NotAllowed()
        val gymId = caller.gymId ?: throw TrainingException.NotAllowed()
        val members = roster.activeMembersOf(caller.userId ?: throw TrainingException.NotAllowed(), MAX_MEMBERS)
        if (!withMonthlyProgress || members.isEmpty()) return members.map { TrainerMember(it.memberId, it.username, it.displayName, null) }

        val period = PeriodResolver.resolve(PeriodKind.MONTH, calendar.today(gymId) ?: throw TrainingException.NotFound())
        val followed: Map<UserId, UUID> = members.mapNotNull { member -> member.activeProgramId?.let { member.memberId to it } }.toMap()
        val programs = schedule.findAll(followed.values)
        val counts = readModel.countsOfMany(followed.filterValues { it in programs }, period)
        return members.map { member ->
            val program = member.activeProgramId?.let(programs::get)
            val recorded = counts[member.memberId] ?: ProgressCounts(0, 0)
            val progress = ProgressCalculator.compute(period, program?.days?.associate { it.weekday to it.exercises.size }, recorded.executed, recorded.attendedDays)
            TrainerMember(member.memberId, member.username, member.displayName, MemberProgress(period, program?.id, progress))
        }
    }

    companion object {
        /** The most members the overview lists. */
        const val MAX_MEMBERS = 200
    }
}
