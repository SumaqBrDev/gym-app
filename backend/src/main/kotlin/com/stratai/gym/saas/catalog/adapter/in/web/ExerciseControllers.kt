package com.stratai.gym.saas.catalog.adapter.`in`.web

import com.stratai.gym.saas.catalog.application.BrowseExercisesUseCase
import com.stratai.gym.saas.catalog.application.CustomExerciseCommand
import com.stratai.gym.saas.catalog.application.ExerciseException
import com.stratai.gym.saas.catalog.application.ExerciseFilter
import com.stratai.gym.saas.catalog.application.GlobalExerciseCommand
import com.stratai.gym.saas.catalog.application.ManageCustomExercisesUseCase
import com.stratai.gym.saas.catalog.application.ManageGlobalExercisesUseCase
import com.stratai.gym.saas.catalog.application.TextCommand
import com.stratai.gym.saas.catalog.domain.Equipment
import com.stratai.gym.saas.catalog.domain.MuscleGroup
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** The catalog every gym user reads, and the custom exercises of a gym (exercise-catalog: Custom exercises per gym, Search and filter). */
@RestController
class ExerciseController(private val browse: BrowseExercisesUseCase, private val custom: ManageCustomExercisesUseCase) {

    @GetMapping("/exercises")
    fun list(
        @RequestParam(required = false) muscleGroup: String?,
        @RequestParam(required = false) equipment: String?,
        @RequestParam(required = false) q: String?,
        @RequestParam(defaultValue = "50") limit: Int,
        @RequestParam(defaultValue = "0") offset: Int,
    ): ExercisePageResponse {
        val filter = try {
            ExerciseFilter(muscleGroup?.let(MuscleGroup::parse), equipment?.let(Equipment::parse), q)
        } catch (e: IllegalArgumentException) {
            throw ExerciseException.Invalid(e.message.orEmpty())
        }
        if (q != null && q.length > MAX_QUERY) throw ExerciseException.Invalid("q can have at most $MAX_QUERY characters")
        return browse.search(filter, limit, offset).toResponse()
    }

    @GetMapping("/exercises/{id}")
    fun get(@PathVariable id: UUID): ExerciseResponse = browse.get(id).toResponse()

    @PostMapping("/exercises")
    fun create(@RequestBody request: CustomExerciseRequest): ResponseEntity<ExerciseResponse> =
        ResponseEntity.status(HttpStatus.CREATED).body(custom.create(request.toCommand()).toResponse())

    @PatchMapping("/exercises/{id}")
    fun update(@PathVariable id: UUID, @RequestBody request: CustomExerciseRequest): ExerciseResponse =
        custom.update(id, request.toCommand()).toResponse()

    @PutMapping("/exercises/{id}/images")
    fun replaceImages(@PathVariable id: UUID, @RequestBody request: ReplaceImagesRequest): ExerciseResponse =
        custom.replaceImages(id, request.toMediaIds()).toResponse()

    @DeleteMapping("/exercises/{id}")
    fun delete(@PathVariable id: UUID): ResponseEntity<Void> {
        custom.delete(id)
        return ResponseEntity.noContent().build()
    }

    private fun CustomExerciseRequest.toCommand(): CustomExerciseCommand {
        requireNoUnknownProperties("{name, description, muscleGroup, equipment, mediaId, clearMedia}")
        return CustomExerciseCommand(name, description, muscleGroup, equipment, mediaId, clearMedia)
    }

    private companion object {
        const val MAX_QUERY = 100
    }
}

/** The global catalog, managed by the SUPERADMIN (exercise-catalog: Global catalog). */
@RestController
class PlatformExerciseController(private val global: ManageGlobalExercisesUseCase) {

    @GetMapping("/platform/exercises")
    fun list(@RequestParam(defaultValue = "50") limit: Int, @RequestParam(defaultValue = "0") offset: Int): PlatformExercisePageResponse =
        global.list(limit, offset).toResponse()

    @PostMapping("/platform/exercises")
    fun create(@RequestBody request: PlatformExerciseRequest): ResponseEntity<PlatformExerciseResponse> =
        ResponseEntity.status(HttpStatus.CREATED).body(global.create(request.toCommand()).toResponse())

    @PatchMapping("/platform/exercises/{id}")
    fun update(@PathVariable id: UUID, @RequestBody request: PlatformExerciseRequest): PlatformExerciseResponse =
        global.update(id, request.toCommand()).toResponse()

    @PutMapping("/platform/exercises/{id}/images")
    fun replaceImages(@PathVariable id: UUID, @RequestBody request: ReplaceImagesRequest): PlatformExerciseResponse =
        global.replaceImages(id, request.toMediaIds()).toResponse()

    @DeleteMapping("/platform/exercises/{id}")
    fun retire(@PathVariable id: UUID): ResponseEntity<Void> {
        global.retire(id)
        return ResponseEntity.noContent().build()
    }

    private fun PlatformExerciseRequest.toCommand(): GlobalExerciseCommand {
        requireNoUnknownProperties("{translations, muscleGroup, equipment, mediaId}")
        translations?.values?.forEach { it.requireNoUnknownProperties("{name, description}") }
        return GlobalExerciseCommand(translations?.mapValues { TextCommand(it.value.name, it.value.description) }, muscleGroup, equipment, mediaId)
    }
}

/** The ordered media of the body; an absent or null `mediaIds` is a `400`, since an empty gallery has to be sent as `[]`. */
private fun ReplaceImagesRequest.toMediaIds(): List<UUID> {
    requireNoUnknownProperties("{mediaIds}")
    return mediaIds ?: throw ExerciseException.Invalid("mediaIds is required")
}
