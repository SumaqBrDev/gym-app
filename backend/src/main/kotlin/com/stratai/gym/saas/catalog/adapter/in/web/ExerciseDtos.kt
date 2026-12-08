package com.stratai.gym.saas.catalog.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.catalog.application.ExerciseException
import com.stratai.gym.saas.catalog.application.ExerciseView
import com.stratai.gym.saas.catalog.application.ImageView
import com.stratai.gym.saas.catalog.application.Page
import com.stratai.gym.saas.catalog.application.PlatformExerciseView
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

    /** Throws the 400 of the contract when the body had a property that is not a field. */
    fun requireNoUnknownProperties(shape: String) {
        if (unknownProperties > 0) throw ExerciseException.Invalid("The body must be exactly $shape")
    }
}

/** Body of `POST /exercises` and `PATCH /exercises/{id}`; mirrors `CustomExerciseRequest`. */
class CustomExerciseRequest(
    val name: String? = null,
    val description: String? = null,
    val muscleGroup: String? = null,
    val equipment: String? = null,
    val mediaId: UUID? = null,
    /** On a change, true removes the media of the exercise; an absent or null `mediaId` leaves it as it is. */
    val clearMedia: Boolean = false,
) : StrictRequest()

/** One language of `PlatformExerciseRequest`; mirrors `ExerciseTranslation`. */
class ExerciseTranslationRequest(val name: String? = null, val description: String? = null) : StrictRequest()

/** Body of `POST /platform/exercises` and `PATCH /platform/exercises/{id}`; mirrors `PlatformExerciseRequest`. */
class PlatformExerciseRequest(
    val translations: Map<String, ExerciseTranslationRequest>? = null,
    val muscleGroup: String? = null,
    val equipment: String? = null,
    val mediaId: UUID? = null,
) : StrictRequest()

/** Body of `PUT /exercises/{id}/images` and `PUT /platform/exercises/{id}/images`; mirrors `ReplaceExerciseImagesRequest`. */
class ReplaceImagesRequest(val mediaIds: List<UUID>? = null) : StrictRequest()

/** One image of a gallery; mirrors the `ExerciseImage` schema. [url] is a credential: it is never printed. */
data class ExerciseImageResponse(val position: Int, val mediaId: UUID, val url: String) {
    override fun toString() = "ExerciseImageResponse(position=$position, mediaId=$mediaId)"
}

/** An exercise as a gym user reads it; mirrors the `Exercise` schema. [mediaUrl] is a credential: it is never printed. */
data class ExerciseResponse(
    val id: UUID,
    val scope: String,
    val name: String,
    val description: String?,
    val muscleGroup: String,
    val equipment: String,
    val mediaType: String?,
    val mediaUrl: String?,
    val images: List<ExerciseImageResponse>,
) {
    override fun toString() = "ExerciseResponse(id=$id)"
}

data class ExercisePageResponse(val items: List<ExerciseResponse>, val total: Long, val limit: Int, val offset: Int)

data class ExerciseTranslationResponse(val name: String, val description: String?)

/** A global exercise as the superadmin manages it; mirrors the `PlatformExercise` schema. */
data class PlatformExerciseResponse(
    val id: UUID,
    val muscleGroup: String,
    val equipment: String,
    val mediaType: String?,
    val mediaUrl: String?,
    val archived: Boolean,
    val translations: Map<String, ExerciseTranslationResponse>,
    val images: List<ExerciseImageResponse>,
) {
    override fun toString() = "PlatformExerciseResponse(id=$id)"
}

data class PlatformExercisePageResponse(val items: List<PlatformExerciseResponse>, val total: Long, val limit: Int, val offset: Int)

fun ExerciseView.toResponse() = ExerciseResponse(
    exercise.id, if (exercise.gymId == null) "GLOBAL" else "GYM", exercise.name, exercise.description,
    exercise.muscleGroup.code, exercise.equipment.code, exercise.mediaType?.name, mediaUrl, images.map { it.toResponse() },
)

fun ImageView.toResponse() = ExerciseImageResponse(position, mediaId, url)

fun Page<ExerciseView>.toResponse() = ExercisePageResponse(items.map { it.toResponse() }, total, limit, offset)

fun PlatformExerciseView.toResponse() = PlatformExerciseResponse(
    exercise.id, exercise.muscleGroup.code, exercise.equipment.code, exercise.mediaType?.name, mediaUrl, exercise.archived,
    exercise.translations.mapValues { ExerciseTranslationResponse(it.value.name, it.value.description) }, images.map { it.toResponse() },
)

fun Page<PlatformExerciseView>.toResponse() = PlatformExercisePageResponse(items.map { it.toResponse() }, total, limit, offset)
