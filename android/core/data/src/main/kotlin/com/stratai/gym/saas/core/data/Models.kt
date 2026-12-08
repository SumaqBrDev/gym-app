package com.stratai.gym.saas.core.data

import java.time.LocalDate

/** Why a call failed, reduced to what the screens react to. */
enum class FailureReason {
    /** No answer from the server: offline, timeout or an unreadable body. */
    NETWORK,

    /** The membership is over: reads still work, writes are refused. */
    MEMBERSHIP_EXPIRED,

    /** The server refused the scheduled date: it is not today or yesterday, or not that exercise's weekday. */
    LOG_DATE_NOT_ALLOWED,
    /** Too many uploads were announced and never finished: wait for them to expire. */
    TOO_MANY_PENDING_UPLOADS,

    /** The server refused because of the state it is in (409), e.g. completing an upload whose file never arrived. */
    CONFLICT,

    /** The file is over the size the server accepts (413). */
    PAYLOAD_TOO_LARGE,

    /** The member already has 20 programs of their own (409 `TOO_MANY_PROGRAMS`): delete one first. */
    TOO_MANY_PROGRAMS,

    /** The server found the request invalid (400), e.g. a file it does not accept. */
    BAD_REQUEST,

    /** Storage refused the signed upload (403): the link is no longer valid, ask for a new one. */
    UPLOAD_LINK_EXPIRED,

    /** The thing asked for does not exist, or is not visible to the caller: a retired exercise, or another gym's (404). */
    NOT_FOUND,

    /** The server answered with a 5xx: not the member's doing, worth retrying later. */
    SERVER,
    OTHER,
}

sealed interface DataResult<out T> {
    data class Success<T>(val value: T) : DataResult<T>

    data class Failure(val reason: FailureReason) : DataResult<Nothing>
}

enum class DayState { SCHEDULED, REST_DAY, NO_PROGRAM }

/** An exercise of a scheduled day; [id] is the program exercise id, which logs refer to. */
data class WorkoutExercise(val id: String, val name: String?, val sets: Int, val reps: Int, val completed: Boolean, val exerciseId: String = "")

/** A planned day. [scheduledDate] is the server's date for it: logs must send exactly this value. */
data class WorkoutDay(val scheduledDate: LocalDate, val label: String, val attended: Boolean, val exercises: List<WorkoutExercise>) {
    val unfinished: List<WorkoutExercise> get() = exercises.filterNot { it.completed }

    fun withCompleted(exerciseId: String, completed: Boolean): WorkoutDay =
        copy(exercises = exercises.map { if (it.id == exerciseId) it.copy(completed = completed) else it })
}

/** What `GET /members/{id}/today` says. [date] is the gym's today, never derived from the device clock. */
data class Today(val date: LocalDate, val state: DayState, val programId: String?, val today: WorkoutDay?, val makeUp: WorkoutDay?)

/** [id] is the program's own id of the exercise, stable across edits; [exerciseId] names the catalog exercise. */
data class ProgramExercise(val id: String, val name: String?, val removed: Boolean, val sets: Int, val reps: Int, val exerciseId: String = "")

/** [weekday] is the ISO weekday, Monday = 1. */
data class ProgramDay(val id: String, val weekday: Int, val label: String, val exercises: List<ProgramExercise>)

/** Who made a program: the member can only change the ones they made themselves. */
enum class ProgramSource { TRAINER, SELF }

data class Program(
    val id: String,
    val name: String,
    val daysPerWeek: Int,
    val days: List<ProgramDay>,
    val source: ProgramSource = ProgramSource.TRAINER,
    val active: Boolean = false,
)

/**
 * An exercise of the catalog the member can add to a program; [muscleGroup] and [equipment] are the wire values.
 * [thumbnail] is its first step image, when it has a gallery.
 */
data class CatalogExercise(val id: String, val name: String, val muscleGroup: String, val equipment: String, val thumbnail: ExerciseImage? = null)

/** One step image of an exercise. [url] is a short-lived signed link: never a cache key, never logged; [mediaId] is the stable identity. */
data class ExerciseImage(val position: Int, val mediaId: String, val url: String) {
    // The URL is a credential: it must not end up in a log or a crash report through a printed state.
    override fun toString() = "ExerciseImage(position=$position, mediaId=$mediaId)"
}

/** One exercise of the catalog as the detail screen shows it; [images] are in position order (empty when it has none). */
data class ExerciseDetail(val id: String, val name: String, val description: String?, val images: List<ExerciseImage>)

enum class ProgressPeriod { WEEK, MONTH }

enum class ProgressState { OK, NO_PROGRAM, NO_PLAN }

/**
 * What `GET /members/{id}/progress` says for one period. [from] and [to] are the server's dates (both included).
 * [percent] is only there when [state] is [ProgressState.OK]; [executed] may exceed [planned] when it is capped.
 */
data class Progress(
    val period: ProgressPeriod,
    val from: LocalDate,
    val to: LocalDate,
    val state: ProgressState,
    val planned: Int,
    val executed: Int,
    val percent: Int?,
    val plannedDays: Int,
    val attendedDays: Int,
)

/** A member's measurements; every number may be unset. [avatarUrl] is signed and short-lived: never use it as a cache key. */
data class BodyData(
    val heightCm: java.math.BigDecimal?,
    val startWeightKg: java.math.BigDecimal?,
    val currentWeightKg: java.math.BigDecimal?,
    val targetWeightKg: java.math.BigDecimal?,
    val avatarMediaId: String?,
    val avatarUrl: String?,
)

/** A progress photo. [mediaId] identifies the picture for the cache; [url] is signed and short-lived. */
data class Photo(val id: String, val mediaId: String, val takenAt: java.time.Instant, val weightKg: java.math.BigDecimal?, val url: String?)

/** The newest photos first; [truncated] says there are older ones the server did not send. */
data class PhotoList(val items: List<Photo>, val truncated: Boolean)
