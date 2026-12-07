package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.api.model.ProgramDayRequest
import com.stratai.gym.saas.core.network.api.model.ProgramExerciseRequest
import com.stratai.gym.saas.core.network.api.model.ProgramRequest
import java.util.UUID

/** Backend limits of a program, mirrored here so the builder reports them before anything is sent. */
object ProgramLimits {
    const val NAME = 100
    const val LABEL = 50
    const val EXERCISES_PER_DAY = 30
    const val SETS = 20
    const val REPS = 100
    const val DAYS = 7
}

/**
 * An exercise row of a draft. [key] is the client's identity of the row and stays put while it is reordered; [id] is
 * the program's own id of an exercise the server already has, absent for one added in this session. [sets] and
 * [reps] are null while the field is empty.
 */
data class DraftExercise(val key: String, val id: String?, val exerciseId: String, val name: String?, val sets: Int?, val reps: Int?)

/** A day of a draft. The [weekday] (ISO, Monday = 1) is what identifies the day for the server. */
data class DraftDay(val weekday: Int, val label: String, val exercises: List<DraftExercise>)

enum class DraftError {
    NAME_REQUIRED,
    NAME_TOO_LONG,
    DAYS_REQUIRED,
    LABEL_REQUIRED,
    LABEL_TOO_LONG,
    EXERCISES_REQUIRED,
    EXERCISES_TOO_MANY,
    SETS_INVALID,
    REPS_INVALID,
}

/** Where an error belongs, so the screen shows it next to its field. */
sealed interface DraftField {
    data object Name : DraftField

    data object Days : DraftField

    data class Label(val weekday: Int) : DraftField

    data class Exercises(val weekday: Int) : DraftField

    data class Sets(val key: String) : DraftField

    data class Reps(val key: String) : DraftField
}

/** The program being built or edited, before it is sent. Every change returns a new draft. */
data class ProgramDraft(val name: String, val days: List<DraftDay>) {
    /** Checks the draft against the backend rules; an empty result means it may be sent. */
    fun validate(): Map<DraftField, DraftError> = buildMap {
        if (name.isBlank()) put(DraftField.Name, DraftError.NAME_REQUIRED) else if (name.trim().length > ProgramLimits.NAME) put(DraftField.Name, DraftError.NAME_TOO_LONG)
        if (days.isEmpty()) put(DraftField.Days, DraftError.DAYS_REQUIRED)
        for (day in days) {
            if (day.label.isBlank()) put(DraftField.Label(day.weekday), DraftError.LABEL_REQUIRED)
            else if (day.label.trim().length > ProgramLimits.LABEL) put(DraftField.Label(day.weekday), DraftError.LABEL_TOO_LONG)
            if (day.exercises.isEmpty()) put(DraftField.Exercises(day.weekday), DraftError.EXERCISES_REQUIRED)
            else if (day.exercises.size > ProgramLimits.EXERCISES_PER_DAY) put(DraftField.Exercises(day.weekday), DraftError.EXERCISES_TOO_MANY)
            for (exercise in day.exercises) {
                if (exercise.sets !in 1..ProgramLimits.SETS) put(DraftField.Sets(exercise.key), DraftError.SETS_INVALID)
                if (exercise.reps !in 1..ProgramLimits.REPS) put(DraftField.Reps(exercise.key), DraftError.REPS_INVALID)
            }
        }
    }

    /** The request body of a valid draft: trimmed text, days by weekday, an exercise `id` only for rows the server knows. */
    internal fun toRequest(): ProgramRequest {
        val ordered = days.sortedBy { it.weekday }.map { day ->
            ProgramDayRequest(
                weekday = day.weekday,
                label = day.label.trim(),
                exercises = day.exercises.map {
                    ProgramExerciseRequest(exerciseId = UUID.fromString(it.exerciseId), sets = it.sets ?: 0, reps = it.reps ?: 0, id = it.id?.let(UUID::fromString))
                },
            )
        }
        return ProgramRequest(name = name.trim(), daysPerWeek = ordered.size, days = ordered)
    }

    fun unusedWeekdays(): List<Int> = (1..ProgramLimits.DAYS).filter { weekday -> days.none { it.weekday == weekday } }

    /** Adds an empty day on [weekday], keeping the days in week order; a taken weekday changes nothing. */
    fun addDay(weekday: Int): ProgramDraft =
        if (weekday !in 1..ProgramLimits.DAYS || days.any { it.weekday == weekday }) this
        else copy(days = (days + DraftDay(weekday, "", emptyList())).sortedBy { it.weekday })

    fun removeDay(weekday: Int): ProgramDraft = copy(days = days.filterNot { it.weekday == weekday })

    fun setName(value: String): ProgramDraft = copy(name = value)

    fun setLabel(weekday: Int, value: String): ProgramDraft = changeDay(weekday) { it.copy(label = value) }

    fun addExercise(weekday: Int, exercise: DraftExercise): ProgramDraft = changeDay(weekday) { it.copy(exercises = it.exercises + exercise) }

    fun removeExercise(weekday: Int, key: String): ProgramDraft = changeDay(weekday) { day -> day.copy(exercises = day.exercises.filterNot { it.key == key }) }

    fun changeExercise(weekday: Int, key: String, change: (DraftExercise) -> DraftExercise): ProgramDraft =
        changeDay(weekday) { day -> day.copy(exercises = day.exercises.map { if (it.key == key) change(it) else it }) }

    /** Moves the exercise one place ([delta] -1 up, +1 down); at the ends nothing changes. */
    fun moveExercise(weekday: Int, key: String, delta: Int): ProgramDraft = changeDay(weekday) { day ->
        val index = day.exercises.indexOfFirst { it.key == key }
        val target = index + delta
        if (index < 0 || target !in day.exercises.indices) {
            day
        } else {
            day.copy(exercises = day.exercises.toMutableList().also { list -> list[index] = list[target].also { list[target] = list[index] } })
        }
    }

    private fun changeDay(weekday: Int, change: (DraftDay) -> DraftDay) = copy(days = days.map { if (it.weekday == weekday) change(it) else it })

    companion object {
        val Empty = ProgramDraft("", emptyList())

        /** The draft of an existing program: every exercise keeps its program id, which the server needs to keep its logs. */
        fun from(program: Program) = ProgramDraft(
            name = program.name,
            days = program.days.sortedBy { it.weekday }.map { day ->
                DraftDay(day.weekday, day.label, day.exercises.map { DraftExercise(it.id, it.id, it.exerciseId, it.name, it.sets, it.reps) })
            },
        )
    }
}
