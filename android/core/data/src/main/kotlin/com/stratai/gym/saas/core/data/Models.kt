package com.stratai.gym.saas.core.data

import java.time.LocalDate

/** Why a call failed, reduced to what the screens react to. */
enum class FailureReason {
    /** No answer from the server: offline, timeout or an unreadable body. */
    NETWORK,

    /** The membership is over: reads still work, writes are refused. */
    MEMBERSHIP_EXPIRED,

    /** The server refused the scheduled date: it is not today or yesterday, or not that exercise's weekday. */
    LOG_DATE_NOT_ALLOWED,
    /** The server answered with a 5xx: not the member's doing, worth retrying later. */
    SERVER,
    OTHER,
}

sealed interface DataResult<out T> {
    data class Success<T>(val value: T) : DataResult<T>

    data class Failure(val reason: FailureReason) : DataResult<Nothing>
}

enum class DayState { SCHEDULED, REST_DAY, NO_PROGRAM }

/** An exercise of a scheduled day; [id] is the program exercise id, which logs refer to. */
data class WorkoutExercise(val id: String, val name: String?, val sets: Int, val reps: Int, val completed: Boolean)

/** A planned day. [scheduledDate] is the server's date for it: logs must send exactly this value. */
data class WorkoutDay(val scheduledDate: LocalDate, val label: String, val attended: Boolean, val exercises: List<WorkoutExercise>) {
    val unfinished: List<WorkoutExercise> get() = exercises.filterNot { it.completed }

    fun withCompleted(exerciseId: String, completed: Boolean): WorkoutDay =
        copy(exercises = exercises.map { if (it.id == exerciseId) it.copy(completed = completed) else it })
}

/** What `GET /members/{id}/today` says. [date] is the gym's today, never derived from the device clock. */
data class Today(val date: LocalDate, val state: DayState, val programId: String?, val today: WorkoutDay?, val makeUp: WorkoutDay?)

data class ProgramExercise(val id: String, val name: String?, val removed: Boolean, val sets: Int, val reps: Int)

/** [weekday] is the ISO weekday, Monday = 1. */
data class ProgramDay(val id: String, val weekday: Int, val label: String, val exercises: List<ProgramExercise>)

data class Program(val id: String, val name: String, val daysPerWeek: Int, val days: List<ProgramDay>)
