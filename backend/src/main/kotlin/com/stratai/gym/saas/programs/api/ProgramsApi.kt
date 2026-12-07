package com.stratai.gym.saas.programs.api

import java.util.UUID
import org.springframework.modulith.NamedInterface

/** An exercise a program day currently has, with the name it shows in the language of the caller's gym (null if the catalog lost it). */
@NamedInterface("api")
data class ScheduledExercise(val id: UUID, val exerciseId: UUID, val name: String?, val sets: Int, val reps: Int)

/** A day a program currently has: [weekday] is the ISO weekday (Monday = 1) it is scheduled on. */
@NamedInterface("api")
data class ScheduledDay(val id: UUID, val weekday: Int, val label: String, val exercises: List<ScheduledExercise>)

/** What a program schedules now; days and exercises that edits retired are not part of it. */
@NamedInterface("api")
data class ScheduledProgram(val id: UUID, val days: List<ScheduledDay>) {
    /** The day scheduled on [weekday], if any; a program has at most one. */
    fun dayOn(weekday: Int): ScheduledDay? = days.firstOrNull { it.weekday == weekday }
}

/** Reads the schedule of a program for the modules that track what a member does with it; joins the caller's transaction. */
@NamedInterface("api")
interface ProgramSchedule {
    /** The schedule of the program [programId], or null when it does not exist, was deleted or is not visible to the caller. */
    fun find(programId: UUID): ScheduledProgram?

    /** The schedules of [programIds] by id, in a number of queries that does not depend on how many there are; programs [find] would not return are left out. */
    fun findAll(programIds: Collection<UUID>): Map<UUID, ScheduledProgram>
}
