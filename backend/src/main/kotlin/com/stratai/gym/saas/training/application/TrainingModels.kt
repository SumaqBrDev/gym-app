package com.stratai.gym.saas.training.application

import com.stratai.gym.saas.programs.api.ScheduledExercise
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import java.util.UUID

/** Why a workout operation was refused. [message] is written for the caller and never contains request data. */
sealed class TrainingException(message: String) : RuntimeException(message) {
    /** The caller's role may not do this. */
    class NotAllowed : TrainingException("The caller's role may not do this")

    /** No such member or exercise for this caller; also what another gym's, and a member the caller may not see, look like. */
    class NotFound : TrainingException("Not found")

    /** The date is not one the member may record for that exercise or day. */
    class LogDateNotAllowed(message: String) : TrainingException(message)
}

/** The exercise of the active program a member checked off for [scheduledDate]; [performedOn] is the server's date of the first log of that day. */
data class LoggedExercise(val scheduledDate: LocalDate, val performedOn: LocalDate, val programExerciseId: UUID)

/** What is recorded for one scheduled day: the member's own toggle and the exercises checked off. */
data class DaySnapshot(
    val scheduledDate: LocalDate,
    val programDayId: UUID,
    val performedOn: LocalDate,
    val attendedFlag: Boolean,
    val loggedExerciseIds: Set<UUID>,
) {
    /** A day counts as attended when the member said so or checked off at least one exercise (workout-tracking: Attendance). */
    val attended: Boolean get() = attendedFlag || loggedExerciseIds.isNotEmpty()
}

/** An exercise of a scheduled day and whether the member already did it. */
data class WorkoutExercise(val exercise: ScheduledExercise, val completed: Boolean)

/** A scheduled day the member can record: the date of its plan, its label, whether it counts as attended and the exercises to show. */
data class WorkoutDay(val scheduledDate: LocalDate, val programDayId: UUID, val label: String, val attended: Boolean, val exercises: List<WorkoutExercise>)

enum class WorkoutState { SCHEDULED, REST_DAY, NO_PROGRAM }

/** Today's workout (workout-tracking: Today's workout view): the day scheduled today and the make-up of yesterday's, if there is one. */
data class TodayWorkout(val date: LocalDate, val state: WorkoutState, val programId: UUID?, val today: WorkoutDay?, val makeUp: WorkoutDay?)

/** Outbound port to the workout tables. Every method joins the caller's transaction. */
interface WorkoutRepository {
    /**
     * Checks [programExerciseId] off for [scheduledDate] and returns the date the day's session was first performed on.
     * The session is created by the first log with [performedOn]; repeating a log changes nothing.
     */
    fun log(gymId: GymId, memberId: UserId, programId: UUID, programDayId: UUID, scheduledDate: LocalDate, performedOn: LocalDate, programExerciseId: UUID): LocalDate

    /** Removes the log of [programExerciseId] for [scheduledDate]; a session left with nothing in it goes too. Does nothing when there is no log. */
    fun unlog(memberId: UserId, scheduledDate: LocalDate, programExerciseId: UUID)

    /** Sets the member's own "attended" toggle for the day; a session with neither the toggle nor a log does not exist. */
    fun setAttended(gymId: GymId, memberId: UserId, programId: UUID, programDayId: UUID, scheduledDate: LocalDate, performedOn: LocalDate, attended: Boolean)

    /** What is recorded for the days of [memberId] scheduled between [from] and [to], both included. */
    fun daysBetween(memberId: UserId, from: LocalDate, to: LocalDate): List<DaySnapshot>
}
