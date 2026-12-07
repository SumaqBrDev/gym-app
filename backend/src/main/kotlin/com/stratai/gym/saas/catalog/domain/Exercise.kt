package com.stratai.gym.saas.catalog.domain

import com.stratai.gym.saas.shared.GymId
import java.util.UUID

/** Muscle groups an exercise can train; [code] is what the API and the database use. */
enum class MuscleGroup(val code: String) {
    CHEST("chest"), BACK("back"), SHOULDERS("shoulders"), BICEPS("biceps"), TRICEPS("triceps"), FOREARMS("forearms"),
    ABS("abs"), GLUTES("glutes"), QUADRICEPS("quadriceps"), HAMSTRINGS("hamstrings"), CALVES("calves"),
    FULL_BODY("full_body"), CARDIO("cardio");

    companion object {
        fun parse(code: String?): MuscleGroup = entries.firstOrNull { it.code == code }
            ?: throw IllegalArgumentException("muscleGroup must be one of ${entries.joinToString { it.code }}")
    }
}

/** Equipment an exercise needs; [code] is what the API and the database use. */
enum class Equipment(val code: String) {
    BARBELL("barbell"), DUMBBELL("dumbbell"), MACHINE("machine"), CABLE("cable"), BODYWEIGHT("bodyweight"),
    KETTLEBELL("kettlebell"), BAND("band"), OTHER("other");

    companion object {
        fun parse(code: String?): Equipment = entries.firstOrNull { it.code == code }
            ?: throw IllegalArgumentException("equipment must be one of ${entries.joinToString { it.code }}")
    }
}

/** What the media of an exercise is, derived from the MIME type it was uploaded with. */
enum class ExerciseMediaType {
    VIDEO, IMAGE, ANIMATION;

    companion object {
        fun of(contentType: String?): ExerciseMediaType = when (contentType) {
            "video/mp4" -> VIDEO
            "image/gif" -> ANIMATION
            else -> IMAGE
        }
    }
}

/**
 * The ordered images of an exercise: at most [MAX_IMAGES], no media twice. The list order is the position, from 1 and
 * without gaps, so contiguity cannot be broken by construction.
 */
data class ExerciseGallery(val mediaIds: List<UUID>) {
    init {
        require(mediaIds.size <= MAX_IMAGES) { "an exercise can have at most $MAX_IMAGES images" }
        require(mediaIds.toSet().size == mediaIds.size) { "an image can appear only once in a gallery" }
    }

    /** The 1-based positions of the images, in order. */
    fun positions(): List<Int> = mediaIds.indices.map { it + 1 }

    companion object {
        const val MAX_IMAGES = 3

        /** The MIME types a gallery image can have. */
        val IMAGE_TYPES: Set<String> = setOf("image/png", "image/jpeg", "image/webp")

        fun of(mediaIds: List<UUID>): ExerciseGallery = ExerciseGallery(mediaIds)
    }
}

/** The languages of the product (localization: Supported languages) and how server content falls back among them. */
object CatalogLocales {
    val ALL: Set<String> = linkedSetOf("es", "en", "pt-BR")

    /** The language a user without a gym (the superadmin) reads. */
    const val DEFAULT = "es"
}

/** One translation of an exercise: a name and, optionally, a description. */
data class ExerciseText(val name: String, val description: String?) {
    companion object {
        const val MAX_NAME = 100
        const val MAX_DESCRIPTION = 2000

        /** A validated text: the name is trimmed and mandatory, a blank description is no description. */
        fun of(name: String?, description: String?): ExerciseText {
            val cleanName = name?.trim().orEmpty()
            require(cleanName.isNotEmpty()) { "name is required" }
            require(cleanName.length <= MAX_NAME) { "name can have at most $MAX_NAME characters" }
            val cleanDescription = description?.trim()?.takeIf { it.isNotEmpty() }
            require(cleanDescription == null || cleanDescription.length <= MAX_DESCRIPTION) { "description can have at most $MAX_DESCRIPTION characters" }
            return ExerciseText(cleanName, cleanDescription)
        }
    }
}

/**
 * An exercise with every translation it has. A global exercise ([gymId] null) carries all of [CatalogLocales.ALL]; a
 * custom one has a single translation, in the language its gym had when it was written, shown unchanged to everybody.
 */
data class Exercise(
    val id: UUID,
    val gymId: GymId?,
    val muscleGroup: MuscleGroup,
    val equipment: Equipment,
    val mediaId: UUID?,
    val mediaType: ExerciseMediaType?,
    val archived: Boolean,
    val translations: Map<String, ExerciseText>,
) {
    /** Global exercises are readable by every gym and editable by the superadmin only. */
    val isGlobal: Boolean get() = gymId == null
}
