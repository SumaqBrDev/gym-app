package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.catalog.domain.ExerciseGallery
import com.stratai.gym.saas.catalog.domain.ImageFormat
import com.stratai.gym.saas.media.api.MediaImportException
import com.stratai.gym.saas.media.api.MediaImporter
import com.stratai.gym.saas.media.api.MediaPurpose
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.UUID
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** The manifest of an image import cannot be used; [message] names the problem and never contains file contents. */
class ManifestException(message: String) : RuntimeException(message)

/** One exercise of the manifest: its English name and its image files, in gallery order. */
data class ImportEntry(val en: String, val images: List<String>)

/** `manifest.json`: which files make the gallery of which exercise, matched by English name. */
class ImportManifest(val entries: List<ImportEntry>) {
    companion object {
        const val FILE_NAME = "manifest.json"

        private val mapper = JsonMapper()

        /** Parses `{"exercises":[{"en":"Bench press","images":["a.png","b.png"]}]}`; throws [ManifestException] when it is not that. */
        fun parse(json: String): ImportManifest {
            val root = try {
                mapper.readTree(json)
            } catch (_: JacksonException) {
                throw ManifestException("The manifest is not valid JSON")
            }
            val exercises = root?.get("exercises")
            if (exercises == null || !exercises.isArray) throw ManifestException("The manifest needs an \"exercises\" array")
            if (exercises.isEmpty) throw ManifestException("The manifest needs at least one exercise")
            val entries = exercises.toList().mapIndexed { index, node -> entry(index + 1, node) }
            val repeated = entries.groupBy { it.en.lowercase(Locale.ROOT) }.filterValues { it.size > 1 }.values.firstOrNull()
            if (repeated != null) throw ManifestException("The exercise \"${repeated.first().en}\" appears more than once")
            return ImportManifest(entries)
        }

        private fun entry(position: Int, node: JsonNode): ImportEntry {
            val en = node.get("en")?.takeIf { it.isString }?.asString()?.trim()
            if (en.isNullOrEmpty()) throw ManifestException("Exercise #$position needs a non-blank \"en\" name")
            val images = node.get("images")
            if (images == null || !images.isArray || images.any { !it.isString }) throw ManifestException("\"$en\" needs an \"images\" array of file names")
            val files: List<String> = images.toList().map { it.asString() }
            if (files.size !in 1..ExerciseGallery.MAX_IMAGES) throw ManifestException("\"$en\" needs 1 to ${ExerciseGallery.MAX_IMAGES} images")
            if (files.toSet().size != files.size) throw ManifestException("\"$en\" lists a file more than once")
            return ImportEntry(en, files)
        }
    }
}

class PlannedFile(val name: String, val path: Path, val contentType: String)

class PlannedExercise(val en: String, val exerciseId: UUID, val files: List<PlannedFile>)

/** What an import would do, or why it cannot: [problems] is empty exactly when every exercise and file checked out. */
class ImportPlan(val items: List<PlannedExercise>, val problems: List<String>)

/** Checks a whole import before any upload, collecting every problem so the operator fixes them in one pass. */
object ImportPlanner {
    /** [exercisesByEnName] maps a lower-case English name to the ids of the active global exercises that have it. */
    fun plan(manifest: ImportManifest, dir: Path, exercisesByEnName: Map<String, List<UUID>>): ImportPlan {
        val problems = mutableListOf<String>()
        val items = manifest.entries.mapNotNull { entry ->
            val ids = exercisesByEnName[entry.en.lowercase(Locale.ROOT)].orEmpty()
            val before = problems.size
            when {
                ids.isEmpty() -> problems += "\"${entry.en}\": no active global exercise has this English name"
                ids.size > 1 -> problems += "\"${entry.en}\": ${ids.size} exercises have this English name"
            }
            val files = entry.images.mapNotNull { name -> check(entry.en, name, dir, problems) }
            if (problems.size == before) PlannedExercise(entry.en, ids.single(), files) else null
        }
        return ImportPlan(items, problems)
    }

    private fun check(en: String, name: String, dir: Path, problems: MutableList<String>): PlannedFile? {
        val label = "\"$en\" / $name"
        if (!isPlainFileName(name)) {
            problems += "$label: must be a plain file name inside the import directory"
            return null
        }
        val path = dir.resolve(name)
        if (!Files.isRegularFile(path)) {
            problems += "$label: file not found"
            return null
        }
        val size = Files.size(path)
        when {
            size == 0L -> problems += "$label: the file is empty"
            size > ImageFormat.MAX_BYTES -> problems += "$label: the file is larger than 5 MB"
            else -> {
                val type = ImageFormat.sniff(Files.newInputStream(path).use { it.readNBytes(ImageFormat.HEADER_BYTES) })
                if (type != null) return PlannedFile(name, path, type)
                problems += "$label: the content is not a PNG, JPEG or WebP image"
            }
        }
        return null
    }

    private fun isPlainFileName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == ':' || it == '\u0000' }
}

enum class ImportOutcome { IMPORTED, SKIPPED, WOULD_IMPORT, FAILED }

class ImportResult(val en: String, val exerciseId: UUID, val outcome: ImportOutcome)

/** [problems] are validation failures (nothing was written); [results] has one line per exercise otherwise. */
class ImportReport(val problems: List<String>, val results: List<ImportResult>) {
    val succeeded: Boolean get() = problems.isEmpty() && results.none { it.outcome == ImportOutcome.FAILED }
}

/**
 * The operator's one-off import of the exercise images (design: Import Command). Everything is validated before the
 * first upload; a problem anywhere refuses the whole import and writes nothing. Then, exercise by exercise: one that
 * already has a gallery is left alone unless [run] is told to replace it, a dry run only reports, and otherwise each
 * file becomes a READY global media and the exercise's gallery is replaced in one step. A failure on one exercise leaves
 * its gallery as it was (the uploaded media are unreferenced and the cleanup reaps them), is reported, and does not stop
 * the others; running again finishes what failed. It must run as a SUPERADMIN and holds no transaction of its own.
 */
@Service
class ExerciseImageImportService(private val exercises: ManageGlobalExercisesUseCase, private val importer: MediaImporter) {

    fun run(dir: Path, dryRun: Boolean, replace: Boolean): ImportReport {
        val manifest = try {
            ImportManifest.parse(readManifest(dir))
        } catch (e: ManifestException) {
            return ImportReport(listOf("${ImportManifest.FILE_NAME}: ${e.message}"), emptyList())
        }
        val catalog = activeGlobals()
        val plan = ImportPlanner.plan(manifest, dir, catalog.idsByEnName)
        if (plan.problems.isNotEmpty()) return ImportReport(plan.problems, emptyList())
        return ImportReport(emptyList(), plan.items.map { item -> result(item, item.exerciseId in catalog.withGallery, dryRun, replace) })
    }

    private fun readManifest(dir: Path): String {
        val file = dir.resolve(ImportManifest.FILE_NAME)
        if (!Files.isRegularFile(file)) throw ManifestException("file not found in the import directory")
        return try {
            Files.readString(file)
        } catch (_: IOException) {
            throw ManifestException("the file cannot be read")
        }
    }

    private fun result(item: PlannedExercise, hasGallery: Boolean, dryRun: Boolean, replace: Boolean): ImportResult {
        val outcome = when {
            hasGallery && !replace -> ImportOutcome.SKIPPED
            dryRun -> ImportOutcome.WOULD_IMPORT
            else -> if (import(item)) ImportOutcome.IMPORTED else ImportOutcome.FAILED
        }
        return ImportResult(item.en, item.exerciseId, outcome)
    }

    private fun import(item: PlannedExercise): Boolean = try {
        val media = item.files.map { file ->
            val bytes = Files.readAllBytes(file.path)
            // The file may have changed since it was validated, so its type is read again from the bytes about to be stored.
            val type = ImageFormat.sniff(bytes) ?: throw MediaImportException("The file is no longer a PNG, JPEG or WebP image")
            importer.importGlobal(MediaPurpose.EXERCISE_MEDIA, type, bytes)
        }
        exercises.replaceImages(item.exerciseId, media)
        true
    } catch (_: MediaImportException) {
        false
    } catch (_: ExerciseException) {
        false
    } catch (_: IOException) {
        false
    } catch (_: DataAccessException) {
        false
    }

    private class Catalog(val idsByEnName: Map<String, List<UUID>>, val withGallery: Set<UUID>)

    /** The active global exercises by lower-case English name, and which of them already have a gallery. */
    private fun activeGlobals(): Catalog {
        val byName = mutableMapOf<String, MutableList<UUID>>()
        val withGallery = mutableSetOf<UUID>()
        var offset = 0
        do {
            val page = exercises.list(PAGE, offset)
            page.items.filterNot { it.exercise.archived }.forEach { view ->
                view.exercise.translations["en"]?.let { byName.getOrPut(it.name.trim().lowercase(Locale.ROOT)) { mutableListOf() }.add(view.exercise.id) }
                if (view.images.isNotEmpty()) withGallery += view.exercise.id
            }
            offset += PAGE
        } while (offset < page.total)
        return Catalog(byName, withGallery)
    }

    private companion object {
        const val PAGE = 100
    }
}
