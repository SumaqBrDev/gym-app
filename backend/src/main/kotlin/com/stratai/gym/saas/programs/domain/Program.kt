package com.stratai.gym.saas.programs.domain

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import java.util.UUID

/** Who wrote a program: the staff that assigns it to a member, or the member for themselves. */
enum class ProgramSource { TRAINER, SELF }

/** One exercise of a program day as a client sends it: [id] names an exercise the program already has, else it is new. */
data class ExerciseDraft(val id: UUID?, val exerciseId: UUID?, val sets: Int?, val reps: Int?)

/** One day of a program as a client sends it, before it is checked. */
data class DayDraft(val weekday: Int?, val label: String?, val exercises: List<ExerciseDraft>?)

/** What a client sends to create or replace a program, before it is checked. */
data class ProgramDraft(val name: String?, val daysPerWeek: Int?, val days: List<DayDraft>?) {

    /** The checked content; a rule that is broken is an [IllegalArgumentException] whose message is written for the caller. */
    fun validated(): ProgramContent {
        val cleanName = name?.trim().orEmpty()
        require(cleanName.isNotEmpty()) { "name is required" }
        require(cleanName.length <= ProgramContent.MAX_NAME) { "name can have at most ${ProgramContent.MAX_NAME} characters" }
        require(daysPerWeek != null && daysPerWeek in 1..ProgramContent.MAX_DAYS) { "daysPerWeek must be between 1 and ${ProgramContent.MAX_DAYS}" }
        require(days.orEmpty().size <= ProgramContent.MAX_DAYS) { "a program can have at most ${ProgramContent.MAX_DAYS} days" }
        val checkedDays = days.orEmpty().map(::checked)
        require(checkedDays.size == daysPerWeek) { "daysPerWeek is $daysPerWeek but the program has ${checkedDays.size} days" }
        require(checkedDays.map { it.weekday }.toSet().size == checkedDays.size) { "the weekdays of the days must be distinct" }
        val ids = checkedDays.flatMap { day -> day.exercises.mapNotNull { it.id } }
        require(ids.toSet().size == ids.size) { "an exercise id appears more than once" }
        return ProgramContent(cleanName, daysPerWeek, checkedDays.sortedBy { it.weekday })
    }

    private fun checked(day: DayDraft): DayContent {
        require(day.weekday != null && day.weekday in 1..7) { "weekday must be an ISO weekday between 1 (Monday) and 7 (Sunday)" }
        val label = day.label?.trim().orEmpty()
        require(label.isNotEmpty() && label.length <= ProgramContent.MAX_LABEL) { "label is required and can have at most ${ProgramContent.MAX_LABEL} characters" }
        val exercises = day.exercises.orEmpty()
        require(exercises.isNotEmpty()) { "every day needs at least one exercise" }
        require(exercises.size <= ProgramContent.MAX_EXERCISES_PER_DAY) { "a day can have at most ${ProgramContent.MAX_EXERCISES_PER_DAY} exercises" }
        return DayContent(day.weekday, label, exercises.map(::checked))
    }

    private fun checked(exercise: ExerciseDraft): ExerciseContent {
        require(exercise.exerciseId != null) { "exerciseId is required" }
        require(exercise.sets != null && exercise.sets in 1..ProgramContent.MAX_SETS) { "sets must be between 1 and ${ProgramContent.MAX_SETS}" }
        require(exercise.reps != null && exercise.reps in 1..ProgramContent.MAX_REPS) { "reps must be between 1 and ${ProgramContent.MAX_REPS}" }
        return ExerciseContent(exercise.id, exercise.exerciseId, exercise.sets, exercise.reps)
    }
}

data class ExerciseContent(val id: UUID?, val exerciseId: UUID, val sets: Int, val reps: Int)

data class DayContent(val weekday: Int, val label: String, val exercises: List<ExerciseContent>)

/** A program whose rules hold: a name, as many days as `daysPerWeek` on distinct weekdays, each with at least one exercise. */
data class ProgramContent(val name: String, val daysPerWeek: Int, val days: List<DayContent>) {
    companion object {
        const val MAX_DAYS = 7
        const val MAX_NAME = 100
        const val MAX_LABEL = 50
        const val MAX_EXERCISES_PER_DAY = 30
        const val MAX_SETS = 20
        const val MAX_REPS = 100
    }
}

data class ProgramExercise(val id: UUID, val exerciseId: UUID, val sets: Int, val reps: Int)

data class ProgramDay(val id: UUID, val weekday: Int, val label: String, val exercises: List<ProgramExercise>)

/**
 * A program of one member. A day is told apart by its weekday and an exercise by its id, which is how an edit keeps what
 * logs refer to: whatever an edit leaves out is retired by the persistence, never deleted.
 */
data class Program(
    val id: UUID,
    val gymId: GymId,
    val memberId: UserId,
    val createdBy: UserId?,
    val source: ProgramSource,
    val name: String,
    val daysPerWeek: Int,
    val days: List<ProgramDay>,
) {
    /**
     * This program with [content] as its structure. A day keeps its id when the weekday is the same; an exercise keeps its id
     * when the request names it, and then it must belong to that very day and still be the same catalog exercise.
     */
    fun withContent(content: ProgramContent, newId: () -> UUID = UUID::randomUUID): Program = copy(
        name = content.name,
        daysPerWeek = content.daysPerWeek,
        days = content.days.map { day ->
            val current = days.firstOrNull { it.weekday == day.weekday }
            ProgramDay(current?.id ?: newId(), day.weekday, day.label, day.exercises.map { exercise -> merge(current, exercise, newId) })
        },
    )

    private fun merge(day: ProgramDay?, exercise: ExerciseContent, newId: () -> UUID): ProgramExercise {
        val id = exercise.id ?: return ProgramExercise(newId(), exercise.exerciseId, exercise.sets, exercise.reps)
        val existing = day?.exercises?.firstOrNull { it.id == id }
        require(existing != null) { "exercise $id is not an exercise of this day" }
        require(existing.exerciseId == exercise.exerciseId) { "exercise $id cannot become another exercise; remove it and add the new one" }
        return ProgramExercise(id, exercise.exerciseId, exercise.sets, exercise.reps)
    }

    companion object {
        fun create(id: UUID, gymId: GymId, memberId: UserId, createdBy: UserId?, source: ProgramSource, content: ProgramContent): Program =
            Program(id, gymId, memberId, createdBy, source, content.name, content.daysPerWeek, emptyList()).withContent(content)
    }
}
