package com.stratai.gym.saas.training.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.training.application.LoggedExercise
import com.stratai.gym.saas.training.application.TodayWorkout
import com.stratai.gym.saas.training.application.WorkoutDay
import java.time.LocalDate
import java.util.UUID

/** Body of `PUT /members/{id}/workouts/{scheduledDate}/attendance`; mirrors `AttendanceRequest`. Any other property makes it invalid. */
class AttendanceRequest(val attended: Boolean? = null) {
    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    @Suppress("UNUSED_PARAMETER")
    private fun unknown(name: String, value: Any?) {
        unknownProperties++
    }

    /** Whether the body had a property that is not a field. */
    fun hasUnknownProperties() = unknownProperties > 0
}

/** Mirrors `LoggedExercise`. */
data class LoggedExerciseResponse(val scheduledDate: LocalDate, val performedOn: LocalDate, val programExerciseId: UUID, val completed: Boolean)

/** Mirrors `Attendance`. [attended] is whether the day counts as attended now, which a logged exercise makes true whatever was toggled. */
data class AttendanceResponse(val scheduledDate: LocalDate, val attended: Boolean)

/** Mirrors `WorkoutExercise`. */
data class WorkoutExerciseResponse(val programExerciseId: UUID, val exerciseId: UUID, val name: String?, val sets: Int, val reps: Int, val completed: Boolean)

/** Mirrors `WorkoutDay`. */
data class WorkoutDayResponse(val scheduledDate: LocalDate, val programDayId: UUID, val label: String, val attended: Boolean, val exercises: List<WorkoutExerciseResponse>)

/** Mirrors `TodayWorkout`. */
data class TodayWorkoutResponse(val date: LocalDate, val state: String, val programId: UUID?, val today: WorkoutDayResponse?, val makeUp: WorkoutDayResponse?)

fun LoggedExercise.toResponse() = LoggedExerciseResponse(scheduledDate, performedOn, programExerciseId, completed = true)

private fun WorkoutDay.toResponse() = WorkoutDayResponse(
    scheduledDate, programDayId, label, attended,
    exercises.map { WorkoutExerciseResponse(it.exercise.id, it.exercise.exerciseId, it.exercise.name, it.exercise.sets, it.exercise.reps, it.completed) },
)

fun TodayWorkout.toResponse() = TodayWorkoutResponse(date, state.name, programId, today?.toResponse(), makeUp?.toResponse())
