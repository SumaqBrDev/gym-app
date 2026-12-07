package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.catalog.api.ExerciseLookup
import com.stratai.gym.saas.catalog.api.ExerciseRef
import com.stratai.gym.saas.catalog.api.ExerciseUsage
import com.stratai.gym.saas.catalog.domain.CatalogLocales
import com.stratai.gym.saas.catalog.domain.Equipment
import com.stratai.gym.saas.catalog.domain.Exercise
import com.stratai.gym.saas.catalog.domain.ExerciseGallery
import com.stratai.gym.saas.catalog.domain.ExerciseMediaType
import com.stratai.gym.saas.catalog.domain.ExerciseText
import com.stratai.gym.saas.catalog.domain.MuscleGroup
import com.stratai.gym.saas.identity.api.GymLanguageReader
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.media.api.MediaRef
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.PermissionDeniedDataAccessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Why an exercise operation was refused. [message] is written for the caller and never contains request data. */
sealed class ExerciseException(message: String) : RuntimeException(message) {
    class NotAllowed : ExerciseException("The caller's role may not do this")

    /** No such exercise for this caller; also what another gym's exercise and a retired one look like. */
    class NotFound : ExerciseException("Exercise not found")

    class Invalid(message: String) : ExerciseException(message)
}

/** What the picker filters by; every part is optional and [q] is plain text matched against the name in the user's language. */
data class ExerciseFilter(val muscleGroup: MuscleGroup? = null, val equipment: Equipment? = null, val q: String? = null)

/** An exercise as one user reads it: the text already resolved to their language (see [ExerciseRepository.search]). */
data class LocalizedExercise(
    val id: UUID,
    val gymId: GymId?,
    val name: String,
    val description: String?,
    val muscleGroup: MuscleGroup,
    val equipment: Equipment,
    val mediaId: UUID?,
    val mediaType: ExerciseMediaType?,
)

/** One image of an exercise gallery with its short-lived URL, which is a credential and is never printed. */
class ImageView(val position: Int, val mediaId: UUID, val url: String) {
    override fun toString() = "ImageView(position=$position, mediaId=$mediaId)"
}

/** A [LocalizedExercise] with the short-lived URL of its media and its gallery; the URLs are credentials and are never printed. */
class ExerciseView(val exercise: LocalizedExercise, val mediaUrl: String?, val images: List<ImageView> = emptyList()) {
    override fun toString() = "ExerciseView(id=${exercise.id})"
}

/** An [Exercise] with every translation and the URL of its media, as the superadmin manages it. */
class PlatformExerciseView(val exercise: Exercise, val mediaUrl: String?, val images: List<ImageView> = emptyList()) {
    override fun toString() = "PlatformExerciseView(id=${exercise.id})"
}

class Page<T>(val items: List<T>, val total: Long, val limit: Int, val offset: Int)

/** Outbound port to `exercise` and `exercise_translation`. Every method joins the caller's transaction. */
interface ExerciseRepository {
    /**
     * Active exercises that are global or of [gymId], with the text in [language], else `en`, else the first language
     * there is; ordered by that name. [ExerciseFilter.q] matches that same resolved name, ignoring case.
     */
    fun search(gymId: GymId?, language: String, filter: ExerciseFilter, limit: Int, offset: Int): Page<LocalizedExercise>

    /** The active exercise [id] if it is global or of [gymId], resolved like [search]. */
    fun findLocalized(id: UUID, gymId: GymId?, language: String): LocalizedExercise?

    /** The exercise [id], retired or not, with all its translations, if the caller's tenant can see it. */
    fun findById(id: UUID): Exercise?

    /** Every global exercise, retired ones included, ordered by English name. */
    fun listGlobal(limit: Int, offset: Int): Page<Exercise>

    fun insert(exercise: Exercise)

    /** Writes the columns and upserts every translation of [exercise], bumping its version. */
    fun update(exercise: Exercise)

    fun delete(id: UUID)

    /** The exercises among [ids] visible to [gymId] (global or its own), retired ones included, named in [language]. */
    fun refs(ids: Set<UUID>, gymId: GymId, language: String): List<ExerciseRef>

    /** Takes the row lock of the exercise, so a program that is being written with it and a delete of it are serialized. */
    fun lock(id: UUID)

    /** Retires the exercise: it leaves the picker but stays readable by what already uses it. */
    fun archive(id: UUID)
}

private const val MAX_LIMIT = 100

/** Validates a page request the way the contract states it. */
internal fun requirePage(limit: Int, offset: Int) {
    if (limit !in 1..MAX_LIMIT) throw ExerciseException.Invalid("limit must be between 1 and $MAX_LIMIT")
    if (offset < 0) throw ExerciseException.Invalid("offset must not be negative")
}

/** The signed URLs of a page of exercises: the main media of each and every image of its gallery. */
internal class ExerciseMedia(val galleries: Map<UUID, List<ImageView>>, private val urls: Map<UUID, String>) {
    fun gallery(exerciseId: UUID): List<ImageView> = galleries[exerciseId].orEmpty()

    fun url(mediaId: UUID?): String? = mediaId?.let(urls::get)
}

/**
 * The galleries of [exerciseIds] and the URL of each of their [mainMediaIds], from one query for the gallery rows and one
 * for all the media, so a page of 100 costs the same as one exercise. Images keep the position they have in the gallery;
 * one that has no URL (not complete, or changed since) is left out. Exercises without images have an empty gallery.
 */
internal fun exerciseMedia(images: ExerciseImageRepository, media: MediaReader, exerciseIds: Set<UUID>, mainMediaIds: Collection<UUID?>): ExerciseMedia {
    val galleries = images.findByExercises(exerciseIds)
    val wanted = galleries.values.flatten() + mainMediaIds.filterNotNull()
    val urls = if (wanted.isEmpty()) emptyMap() else media.signedGetUrls(wanted.toSet())
    return ExerciseMedia(galleries.mapValues { (_, mediaIds) -> mediaIds.mapIndexedNotNull { index, id -> urls[id]?.let { ImageView(index + 1, id, it) } } }, urls)
}

/**
 * Runs the locked part of a gallery replacement. The database can still refuse it when the world moved after the checks: a
 * write the policy does not allow means the exercise is not the caller's to write (not found), and a media that was reaped
 * meanwhile breaks its foreign key (a bad request, like any media that is not there).
 */
internal fun <T> refusingStaleGalleryWrite(block: () -> T): T = try {
    block()
} catch (_: PermissionDeniedDataAccessException) {
    throw ExerciseException.NotFound()
} catch (_: DataIntegrityViolationException) {
    throw ExerciseException.Invalid("an image is no longer available")
}

/** Runs [block] turning the domain's validation failures into [ExerciseException.Invalid]. */
internal fun <T> validating(block: () -> T): T = try {
    block()
} catch (e: IllegalArgumentException) {
    throw ExerciseException.Invalid(e.message.orEmpty())
}

/**
 * A media is attachable when it is a completed EXERCISE_MEDIA of exactly the scope of the exercise ([gymId] null for a
 * global one). A missing media, another gym's (invisible through row level security) and one that does not qualify all
 * look the same.
 */
internal fun MediaReader.requireExerciseMedia(gymId: GymId?, mediaId: UUID): ExerciseMediaType = ExerciseMediaType.of(exerciseMedia(gymId, mediaId).contentType)

/** A gallery image is an [requireExerciseMedia] whose MIME type is one of [ExerciseGallery.IMAGE_TYPES]: no video, no animation. */
internal fun MediaReader.requireExerciseImage(gymId: GymId?, mediaId: UUID) {
    if (exerciseMedia(gymId, mediaId).contentType !in ExerciseGallery.IMAGE_TYPES) {
        throw ExerciseException.Invalid("a gallery image must be png, jpeg or webp")
    }
}

private fun MediaReader.exerciseMedia(gymId: GymId?, mediaId: UUID): MediaRef {
    val media = find(mediaId)
    if (media == null || !media.ready || media.purpose != MediaPurpose.EXERCISE_MEDIA || media.gymId != gymId) {
        throw ExerciseException.Invalid("mediaId must be a completed exercise media of the same scope as the exercise")
    }
    return media
}

/**
 * Browses the catalog: the global exercises and the caller's own gym's, in the language of the gym (the superadmin,
 * who has no gym, reads `es`). A user of another gym, or a retired exercise, is simply not there.
 */
@Service
@Transactional
class BrowseExercisesUseCase(
    private val exercises: ExerciseRepository,
    private val media: MediaReader,
    private val languages: GymLanguageReader,
    private val images: ExerciseImageRepository,
) {
    fun search(filter: ExerciseFilter, limit: Int, offset: Int): Page<ExerciseView> {
        requirePage(limit, offset)
        val caller = TenantContextHolder.require()
        val page = exercises.search(caller.gymId, languageOf(caller), filter, limit, offset)
        val loaded = exerciseMedia(images, media, page.items.map { it.id }.toSet(), page.items.map { it.mediaId })
        return Page(page.items.map { view(it, loaded) }, page.total, page.limit, page.offset)
    }

    fun get(id: UUID): ExerciseView {
        val caller = TenantContextHolder.require()
        return exercises.findLocalized(id, caller.gymId, languageOf(caller))?.let { view(it, exerciseMedia(images, media, setOf(id), listOf(it.mediaId))) } ?: throw ExerciseException.NotFound()
    }

    private fun languageOf(caller: TenantContext): String = caller.gymId?.let(languages::languageOf) ?: CatalogLocales.DEFAULT

    private fun view(exercise: LocalizedExercise, loaded: ExerciseMedia) = ExerciseView(exercise, loaded.url(exercise.mediaId), loaded.gallery(exercise.id))
}

/**
 * What a gym admin sends to create or change a custom exercise; on a change a null field stays as it is. A null cannot
 * tell "leave the media" from "remove it", so removing it is the explicit [clearMedia], which cannot come with a [mediaId].
 */
data class CustomExerciseCommand(
    val name: String? = null,
    val description: String? = null,
    val muscleGroup: String? = null,
    val equipment: String? = null,
    val mediaId: UUID? = null,
    val clearMedia: Boolean = false,
)

/**
 * A GYM_ADMIN's custom exercises (exercise-catalog: Custom exercises per gym). They belong to the caller's gym, have a
 * single text in the gym's language, and cannot touch the global catalog or another gym. The role is decided before
 * anything is read; a global exercise is forbidden, another gym's is not found.
 */
@Service
@Transactional
class ManageCustomExercisesUseCase(
    private val exercises: ExerciseRepository,
    private val media: MediaReader,
    private val languages: GymLanguageReader,
    private val usages: List<ExerciseUsage>,
    private val images: ExerciseImageRepository,
) {
    fun create(command: CustomExerciseCommand): ExerciseView {
        val gymId = adminGym()
        if (command.clearMedia) throw ExerciseException.Invalid("clearMedia only applies when changing an exercise")
        val language = languages.languageOf(gymId) ?: throw ExerciseException.NotAllowed()
        val created = validating {
            Exercise(
                id = UUID.randomUUID(),
                gymId = gymId,
                muscleGroup = MuscleGroup.parse(command.muscleGroup),
                equipment = Equipment.parse(command.equipment),
                mediaId = command.mediaId,
                mediaType = command.mediaId?.let { media.requireExerciseMedia(gymId, it) },
                archived = false,
                translations = mapOf(language to ExerciseText.of(command.name, command.description)),
            )
        }
        exercises.insert(created)
        return view(created.id, gymId, language)
    }

    fun update(id: UUID, command: CustomExerciseCommand): ExerciseView {
        val gymId = adminGym()
        val current = editable(id, gymId)
        if (command.clearMedia && command.mediaId != null) throw ExerciseException.Invalid("clearMedia cannot come with a mediaId")
        val (locale, text) = current.translations.entries.first()
        val updated = validating {
            current.copy(
                muscleGroup = command.muscleGroup?.let(MuscleGroup::parse) ?: current.muscleGroup,
                equipment = command.equipment?.let(Equipment::parse) ?: current.equipment,
                mediaId = if (command.clearMedia) null else command.mediaId ?: current.mediaId,
                mediaType = if (command.clearMedia) null else command.mediaId?.let { media.requireExerciseMedia(gymId, it) } ?: current.mediaType,
                translations = mapOf(locale to ExerciseText.of(command.name ?: text.name, command.description ?: text.description)),
            )
        }
        exercises.update(updated)
        return view(id, gymId, languages.languageOf(gymId) ?: locale)
    }

    /**
     * Makes [mediaIds] the whole gallery of the custom exercise [id]. The exercise row is locked first, like a delete, so two
     * replacements (or a replacement and a delete) of one exercise are serialized; the media must be the gym's own images.
     */
    fun replaceImages(id: UUID, mediaIds: List<UUID>): ExerciseView {
        val gymId = adminGym()
        editable(id, gymId)
        refusingStaleGalleryWrite {
            exercises.lock(id)
            editable(id, gymId) // read again: it may have been deleted or retired while this waited for the lock
            val gallery = validating { ExerciseGallery.of(mediaIds).also { g -> g.mediaIds.forEach { media.requireExerciseImage(gymId, it) } } }
            images.replace(id, gallery)
        }
        return view(id, gymId, languages.languageOf(gymId) ?: CatalogLocales.DEFAULT)
    }

    /**
     * An exercise nothing uses is deleted; one that programs reference is retired instead, so they and their logs stay
     * valid and readable (exercise-catalog: Deletion and usage). The row is locked first: a program that is saved with it
     * meanwhile either commits before the check (and the exercise is retired) or waits for this transaction.
     */
    fun delete(id: UUID) {
        val gymId = adminGym()
        editable(id, gymId)
        exercises.lock(id)
        if (usages.any { it.used(id) }) exercises.archive(id) else exercises.delete(id)
    }

    private fun adminGym(): GymId {
        val caller = TenantContextHolder.require()
        return caller.gymId?.takeIf { caller.role == Role.GYM_ADMIN } ?: throw ExerciseException.NotAllowed()
    }

    private fun editable(id: UUID, gymId: GymId): Exercise {
        val current = exercises.findById(id)?.takeUnless { it.archived } ?: throw ExerciseException.NotFound()
        if (current.isGlobal) throw ExerciseException.NotAllowed()
        if (current.gymId != gymId) throw ExerciseException.NotFound()
        return current
    }

    private fun view(id: UUID, gymId: GymId, language: String): ExerciseView {
        val saved = checkNotNull(exercises.findLocalized(id, gymId, language))
        val loaded = exerciseMedia(images, media, setOf(id), listOf(saved.mediaId))
        return ExerciseView(saved, loaded.url(saved.mediaId), loaded.gallery(id))
    }
}

/** One language of a global exercise as the superadmin sends it. */
data class TextCommand(val name: String?, val description: String?)

/** What the superadmin sends to create or change a global exercise; on a change a null field stays as it is. */
data class GlobalExerciseCommand(
    val translations: Map<String, TextCommand>? = null,
    val muscleGroup: String? = null,
    val equipment: String? = null,
    val mediaId: UUID? = null,
)

/**
 * The SUPERADMIN's global catalog (exercise-catalog: Global catalog). Every global exercise has a name and a description
 * in all of `es`, `en` and `pt-BR` (assumption A1) and global media only. Removing one retires it: it leaves the picker
 * but programs and logs that already use it keep working.
 */
@Service
@Transactional
class ManageGlobalExercisesUseCase(
    private val exercises: ExerciseRepository,
    private val media: MediaReader,
    private val images: ExerciseImageRepository,
) {

    fun list(limit: Int, offset: Int): Page<PlatformExerciseView> {
        requireSuperadmin()
        requirePage(limit, offset)
        val page = exercises.listGlobal(limit, offset)
        val loaded = exerciseMedia(images, media, page.items.map { it.id }.toSet(), page.items.map { it.mediaId })
        return Page(page.items.map { view(it, loaded) }, page.total, page.limit, page.offset)
    }

    fun create(command: GlobalExerciseCommand): PlatformExerciseView {
        requireSuperadmin()
        val created = validating {
            Exercise(
                id = UUID.randomUUID(),
                gymId = null,
                muscleGroup = MuscleGroup.parse(command.muscleGroup),
                equipment = Equipment.parse(command.equipment),
                mediaId = command.mediaId,
                mediaType = command.mediaId?.let { media.requireExerciseMedia(null, it) },
                archived = false,
                translations = allLanguages(command.translations),
            )
        }
        exercises.insert(created)
        return view(created)
    }

    fun update(id: UUID, command: GlobalExerciseCommand): PlatformExerciseView {
        requireSuperadmin()
        val current = global(id)
        val updated = validating {
            current.copy(
                muscleGroup = command.muscleGroup?.let(MuscleGroup::parse) ?: current.muscleGroup,
                equipment = command.equipment?.let(Equipment::parse) ?: current.equipment,
                mediaId = command.mediaId ?: current.mediaId,
                mediaType = command.mediaId?.let { media.requireExerciseMedia(null, it) } ?: current.mediaType,
                translations = command.translations?.let(::allLanguages) ?: current.translations,
            )
        }
        exercises.update(updated)
        return view(updated)
    }

    /** Makes [mediaIds] the whole gallery of the global exercise [id]; the media must be global images. */
    fun replaceImages(id: UUID, mediaIds: List<UUID>): PlatformExerciseView {
        requireSuperadmin()
        global(id)
        val current = refusingStaleGalleryWrite {
            exercises.lock(id)
            val locked = global(id) // read again: it may have been deleted or retired while this waited for the lock
            val gallery = validating { ExerciseGallery.of(mediaIds).also { g -> g.mediaIds.forEach { media.requireExerciseImage(null, it) } } }
            images.replace(id, gallery)
            locked
        }
        return view(current)
    }

    fun retire(id: UUID) {
        requireSuperadmin()
        global(id)
        exercises.archive(id)
    }

    private fun requireSuperadmin() {
        if (TenantContextHolder.require().role != Role.SUPERADMIN) throw ExerciseException.NotAllowed()
    }

    private fun global(id: UUID): Exercise = exercises.findById(id)?.takeIf { it.isGlobal && !it.archived } ?: throw ExerciseException.NotFound()

    /** A text for each of es, en and pt-BR with a description, and nothing else. */
    private fun allLanguages(texts: Map<String, TextCommand>?): Map<String, ExerciseText> {
        require(texts != null && texts.keys == CatalogLocales.ALL) { "translations must have exactly ${CatalogLocales.ALL.joinToString()}" }
        return texts.mapValues { (locale, text) ->
            ExerciseText.of(text.name, text.description).also { require(it.description != null) { "the $locale description is required" } }
        }
    }

    private fun view(exercise: Exercise) = view(exercise, exerciseMedia(images, media, setOf(exercise.id), listOf(exercise.mediaId)))

    private fun view(exercise: Exercise, loaded: ExerciseMedia) = PlatformExerciseView(exercise, loaded.url(exercise.mediaId), loaded.gallery(exercise.id))
}

/** [ExerciseLookup] over the exercise tables, naming the exercises in the language of the caller's gym. */
@Service
@Transactional
class ExerciseLookupService(private val exercises: ExerciseRepository, private val languages: GymLanguageReader) : ExerciseLookup {
    override fun find(ids: Set<UUID>): Map<UUID, ExerciseRef> {
        if (ids.isEmpty()) return emptyMap()
        val gymId = TenantContextHolder.require().gymId ?: return emptyMap()
        return exercises.refs(ids, gymId, languages.languageOf(gymId) ?: CatalogLocales.DEFAULT).associateBy { it.id }
    }
}

/** Persistence port of the image gallery of an exercise. */
interface ExerciseImageRepository {
    /** The media of each exercise among [ids] that has a gallery, in position order; exercises without images are absent. */
    fun findByExercises(ids: Set<UUID>): Map<UUID, List<UUID>>

    /** Atomically makes [gallery] the whole gallery of [exerciseId], dropping what it had. */
    fun replace(exerciseId: UUID, gallery: ExerciseGallery)
}
