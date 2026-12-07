package com.stratai.gym.saas.catalog.api

import java.util.UUID
import org.springframework.modulith.NamedInterface

/** A catalog exercise as the modules that use it see it: its name in the language of the caller's gym, and whether it was retired. */
@NamedInterface("api")
data class ExerciseRef(val id: UUID, val name: String, val archived: Boolean)

/** Looks up catalog exercises for the modules that reference them (a program's exercises); joins the caller's transaction. */
@NamedInterface("api")
interface ExerciseLookup {
    /**
     * The exercises among [ids] that are global or of the caller's gym, retired ones included (what already uses a retired
     * exercise keeps showing it). Another gym's exercise and an id that does not exist are simply missing from the result.
     */
    fun find(ids: Set<UUID>): Map<UUID, ExerciseRef>
}

/**
 * Implemented by every module that references catalog exercises, so deleting a custom exercise can tell whether anything
 * still uses it and retire it instead. Runs in the caller's transaction.
 */
@NamedInterface("api")
fun interface ExerciseUsage {
    /** Whether anything of this module still references the exercise, however old (a retired reference counts). */
    fun used(exerciseId: UUID): Boolean
}
