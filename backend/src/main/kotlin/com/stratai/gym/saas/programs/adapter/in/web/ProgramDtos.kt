package com.stratai.gym.saas.programs.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.programs.application.ProgramException
import com.stratai.gym.saas.programs.application.ProgramView
import com.stratai.gym.saas.programs.domain.DayDraft
import com.stratai.gym.saas.programs.domain.ExerciseDraft
import com.stratai.gym.saas.programs.domain.ProgramDraft
import java.time.LocalDate
import java.util.UUID

/** A request body that remembers any property it does not declare, so the controller refuses it instead of ignoring it. */
abstract class StrictRequest {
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

/** One exercise of `ProgramRequest`; mirrors `ProgramExerciseRequest`. [id] names an exercise the program already has. */
class ProgramExerciseRequest(val id: UUID? = null, val exerciseId: UUID? = null, val sets: Int? = null, val reps: Int? = null) : StrictRequest()

/** One day of `ProgramRequest`; mirrors `ProgramDayRequest`. */
class ProgramDayRequest(val weekday: Int? = null, val label: String? = null, val exercises: List<ProgramExerciseRequest>? = null) : StrictRequest()

/** Body of `POST /members/{id}/programs` and `PUT /members/{id}/programs/{programId}`; mirrors `ProgramRequest`. */
class ProgramRequest(val name: String? = null, val daysPerWeek: Int? = null, val days: List<ProgramDayRequest>? = null) : StrictRequest() {

    /** The draft to check, after the body is known to hold nothing but the declared properties. */
    fun toDraft(): ProgramDraft {
        val everything = listOf<StrictRequest>(this) + days.orEmpty() + days.orEmpty().flatMap { it.exercises.orEmpty() }
        if (everything.any { it.hasUnknownProperties() }) throw ProgramException.Invalid("The body must be exactly {name, daysPerWeek, days: [{weekday, label, exercises: [{id, exerciseId, sets, reps}]}]}")
        return ProgramDraft(
            name, daysPerWeek,
            days?.map { day -> DayDraft(day.weekday, day.label, day.exercises?.map { ExerciseDraft(it.id, it.exerciseId, it.sets, it.reps) }) },
        )
    }
}

/** Body of `PUT /members/{id}/active-program`; mirrors `ActiveProgramRequest`. A null or absent [programId] leaves the member without an active program. */
class ActiveProgramRequest(val programId: UUID? = null) : StrictRequest()

/** The program a member follows and the first day it counts for (a date in the gym's timezone); mirrors `ActiveProgram`. */
data class ActiveProgramResponse(val programId: UUID?, val since: LocalDate?)

/** An exercise of a program; mirrors `ProgramExercise`. [removed] is true when the catalog retired the exercise. */
data class ProgramExerciseResponse(val id: UUID, val exerciseId: UUID, val name: String?, val removed: Boolean, val sets: Int, val reps: Int)

data class ProgramDayResponse(val id: UUID, val weekday: Int, val label: String, val exercises: List<ProgramExerciseResponse>)

/** A program with its days; mirrors the `Program` schema. [active] says whether the member follows it. */
data class ProgramResponse(
    val id: UUID,
    val memberId: UUID,
    val createdBy: UUID?,
    val source: String,
    val name: String,
    val daysPerWeek: Int,
    val active: Boolean,
    val days: List<ProgramDayResponse>,
)

/** Mirrors `ProgramList`. */
data class ProgramListResponse(val items: List<ProgramResponse>)

fun ProgramView.toResponse() = ProgramResponse(
    id = program.id,
    memberId = program.memberId.value,
    createdBy = program.createdBy?.value,
    source = program.source.name,
    name = program.name,
    daysPerWeek = program.daysPerWeek,
    active = active,
    days = program.days.map { day ->
        ProgramDayResponse(
            day.id, day.weekday, day.label,
            day.exercises.map { ProgramExerciseResponse(it.id, it.exerciseId, exercises[it.exerciseId]?.name, exercises[it.exerciseId]?.archived ?: false, it.sets, it.reps) },
        )
    },
)
