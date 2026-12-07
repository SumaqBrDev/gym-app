package com.stratai.gym.saas.training.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.api.GymCalendar
import com.stratai.gym.saas.identity.api.MemberAccessReader
import com.stratai.gym.saas.programs.api.ProgramSchedule
import com.stratai.gym.saas.programs.api.ScheduledDay
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.domain.LogWindow
import java.time.LocalDate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * The workout of a member today (workout-tracking: Today's workout view): the day of the active program scheduled for
 * today on the gym's calendar with what is already done, and, when yesterday was a scheduled day not fully performed, the
 * make-up with the exercises that remain. The member, their assigned trainer and the admin of their gym read it.
 */
@Service
@Transactional
class ViewTodayWorkoutUseCase(
    private val members: MemberAccessReader,
    private val calendar: GymCalendar,
    private val schedule: ProgramSchedule,
    private val workouts: WorkoutRepository,
) {
    fun view(memberId: UserId): TodayWorkout {
        val caller = TenantContextHolder.require()
        if (caller.role !in READERS) throw TrainingException.NotAllowed()
        val principal = AccessPrincipal(caller.userId ?: throw TrainingException.NotAllowed(), caller.gymId, caller.role)
        val member = members.find(memberId)?.takeIf { AccessPolicy.canReadMember(principal, it) } ?: throw TrainingException.NotFound()
        val date = calendar.today(member.gymId) ?: throw TrainingException.NotFound()
        val programId = member.activeProgramId
        val program = programId?.let(schedule::find) ?: return TodayWorkout(date, WorkoutState.NO_PROGRAM, null, null, null)

        val yesterday = date.minusDays(1)
        val recorded = workouts.daysBetween(memberId, yesterday, date)
        val today = program.dayOn(LogWindow.weekdayOf(date))?.let { dayView(it, date, recorded, remainingOnly = false) }
        val missed = program.dayOn(LogWindow.weekdayOf(yesterday))
            ?.takeIf { member.activeProgramSince.let { since -> since == null || yesterday >= since } }
            ?.let { dayView(it, yesterday, recorded, remainingOnly = true) }
            ?.takeIf { it.exercises.isNotEmpty() }
        return TodayWorkout(date, if (today != null) WorkoutState.SCHEDULED else WorkoutState.REST_DAY, programId, today, missed)
    }

    private fun dayView(day: ScheduledDay, date: LocalDate, recorded: List<DaySnapshot>, remainingOnly: Boolean): WorkoutDay {
        val snapshot = recorded.firstOrNull { it.scheduledDate == date && it.programDayId == day.id }
        val done = snapshot?.loggedExerciseIds.orEmpty()
        val shown = day.exercises.map { WorkoutExercise(it, it.id in done) }.filter { !remainingOnly || !it.completed }
        return WorkoutDay(date, day.id, day.label, snapshot?.attended ?: false, shown)
    }

    private companion object {
        val READERS = setOf(Role.MEMBER, Role.TRAINER, Role.GYM_ADMIN)
    }
}
