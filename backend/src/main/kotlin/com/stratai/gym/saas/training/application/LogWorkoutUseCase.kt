package com.stratai.gym.saas.training.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.api.GymCalendar
import com.stratai.gym.saas.identity.api.MemberAccess
import com.stratai.gym.saas.identity.api.MemberAccessReader
import com.stratai.gym.saas.programs.api.ProgramSchedule
import com.stratai.gym.saas.programs.api.ScheduledDay
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.domain.LogWindow
import java.time.LocalDate
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * The member records what they did with the program they follow (workout-tracking: Log completed exercise, Log date
 * rules, Attendance). Only the member does it, for themselves; the staff reads but never writes. Dates are judged on the
 * calendar of the member's gym, and the date a session was performed on is always the server's, never the client's.
 *
 * A date is loggable when it is today or yesterday on that calendar, falls on the weekday of the exercise's day, and is
 * not before the program was chosen. Anything else is a `LogDateNotAllowed`; an exercise that is not one of the active
 * program's is as if it did not exist.
 */
@Service
@Transactional
class LogWorkoutUseCase(
    private val members: MemberAccessReader,
    private val calendar: GymCalendar,
    private val schedule: ProgramSchedule,
    private val workouts: WorkoutRepository,
) {
    /** Checks [programExerciseId] off for [scheduledDate]; repeating it is a success that changes nothing. */
    fun log(memberId: UserId, scheduledDate: LocalDate, programExerciseId: UUID): LoggedExercise {
        val (member, today) = writable(memberId, scheduledDate)
        val (programId, program) = activeProgram(member)
        val day = program.days.firstOrNull { d -> d.exercises.any { it.id == programExerciseId } } ?: throw TrainingException.NotFound()
        requireScheduled(member, day, scheduledDate)
        val performedOn = workouts.log(member.gymId, memberId, programId, day.id, scheduledDate, today, programExerciseId)
        return LoggedExercise(scheduledDate, performedOn, programExerciseId)
    }

    /** Takes the check off an exercise; it is a success when there was none. */
    fun unlog(memberId: UserId, scheduledDate: LocalDate, programExerciseId: UUID) {
        writable(memberId, scheduledDate)
        workouts.unlog(memberId, scheduledDate, programExerciseId)
    }

    /** Sets the member's "attended" toggle for [scheduledDate]; the answer says whether the day counts as attended now. */
    fun setAttendance(memberId: UserId, scheduledDate: LocalDate, attended: Boolean): Boolean {
        val (member, today) = writable(memberId, scheduledDate)
        val (programId, program) = activeProgram(member)
        val day = program.dayOn(LogWindow.weekdayOf(scheduledDate)) ?: throw TrainingException.LogDateNotAllowed("The program has no day scheduled on that date")
        requireScheduled(member, day, scheduledDate)
        workouts.setAttended(member.gymId, memberId, programId, day.id, scheduledDate, today, attended)
        return workouts.daysBetween(memberId, scheduledDate, scheduledDate).any { it.programDayId == day.id && it.attended }
    }

    /** The member the caller writes for and the date it is now in their gym, once [scheduledDate] is known to be inside the window. */
    private fun writable(memberId: UserId, scheduledDate: LocalDate): Pair<MemberAccess, LocalDate> {
        val caller = TenantContextHolder.require()
        if (caller.role != Role.MEMBER) throw TrainingException.NotAllowed()
        val principal = AccessPrincipal(caller.userId ?: throw TrainingException.NotAllowed(), caller.gymId, caller.role)
        val member = members.find(memberId)?.takeIf { AccessPolicy.canLogWorkouts(principal, it) } ?: throw TrainingException.NotFound()
        val today = calendar.today(member.gymId) ?: throw TrainingException.NotFound()
        if (!LogWindow.allows(scheduledDate, today)) throw TrainingException.LogDateNotAllowed("Only today's workout and yesterday's make-up can be recorded")
        return member to today
    }

    private fun activeProgram(member: MemberAccess) = member.activeProgramId
        ?.let { id -> schedule.find(id)?.let { id to it } }
        ?: throw TrainingException.NotFound()

    private fun requireScheduled(member: MemberAccess, day: ScheduledDay, scheduledDate: LocalDate) {
        if (day.weekday != LogWindow.weekdayOf(scheduledDate)) throw TrainingException.LogDateNotAllowed("That exercise is not scheduled on that date")
        val since = member.activeProgramSince
        if (since != null && scheduledDate < since) throw TrainingException.LogDateNotAllowed("The program did not count for that date yet")
    }
}
