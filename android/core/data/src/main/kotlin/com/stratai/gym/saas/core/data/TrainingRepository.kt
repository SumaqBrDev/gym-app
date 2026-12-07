package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.api.ProgramsApi
import com.stratai.gym.saas.core.network.api.TrainingApi
import com.stratai.gym.saas.core.network.api.model.AttendanceRequest
import com.stratai.gym.saas.core.network.api.model.ProgressPeriodKind
import com.stratai.gym.saas.core.network.api.model.WorkoutState
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import kotlinx.serialization.SerializationException
import retrofit2.Response
import com.stratai.gym.saas.core.network.api.model.MemberProgress as ApiProgress
import com.stratai.gym.saas.core.network.api.model.ProgressState as ApiProgressState
import com.stratai.gym.saas.core.network.api.model.Program as ApiProgram
import com.stratai.gym.saas.core.network.api.model.TodayWorkout as ApiToday
import com.stratai.gym.saas.core.network.api.model.WorkoutDay as ApiWorkoutDay

/** The member's training data, behind an interface so view models are tested with a fake. */
interface TrainingRepository {
    suspend fun today(memberId: String): DataResult<Today>

    suspend fun program(memberId: String, programId: String): DataResult<Program>

    /** How much of the plan the member did in [period], counted by the server on the calendar of the gym. */
    suspend fun progress(memberId: String, period: ProgressPeriod): DataResult<Progress>

    /** Checks or unchecks one exercise for [scheduledDate], which must be a date the server sent. */
    suspend fun setExercise(memberId: String, scheduledDate: LocalDate, exerciseId: String, completed: Boolean): DataResult<Unit>

    /** Returns whether the day counts as attended afterwards. */
    suspend fun setAttendance(memberId: String, scheduledDate: LocalDate, attended: Boolean): DataResult<Boolean>
}

class RetrofitTrainingRepository @Inject constructor(
    private val training: TrainingApi,
    private val programs: ProgramsApi,
    private val membership: MembershipStatus,
) : TrainingRepository {
    override suspend fun today(memberId: String): DataResult<Today> {
        val result = send(memberId, write = false) { training.getMemberToday(UUID.fromString(memberId)) }.require { it.toDomain() }
        // A read the server accepted proves the member is let in; writes stay the judge of an expired membership.
        if (result is DataResult.Success) membership.markActive(memberId)
        return result
    }

    override suspend fun program(memberId: String, programId: String) =
        send(memberId, write = false) { programs.getMemberProgram(UUID.fromString(memberId), UUID.fromString(programId)) }.require { it.toDomain() }

    override suspend fun progress(memberId: String, period: ProgressPeriod) =
        send(memberId, write = false) { training.getMemberProgress(UUID.fromString(memberId), period.toApi()) }.require { it.toDomain() }

    override suspend fun setExercise(memberId: String, scheduledDate: LocalDate, exerciseId: String, completed: Boolean): DataResult<Unit> {
        val member = UUID.fromString(memberId)
        val exercise = UUID.fromString(exerciseId)
        val result = if (completed) {
            send(memberId, write = true) { training.logMemberExercise(member, scheduledDate, exercise) }
        } else {
            send(memberId, write = true) { training.unlogMemberExercise(member, scheduledDate, exercise) }
        }
        return when (result) {
            is DataResult.Failure -> result
            is DataResult.Success -> DataResult.Success(Unit)
        }
    }

    override suspend fun setAttendance(memberId: String, scheduledDate: LocalDate, attended: Boolean) =
        send(memberId, write = true) { training.setMemberAttendance(UUID.fromString(memberId), scheduledDate, AttendanceRequest(attended)) }
            .require { it.attended }

    /** Runs a call and classifies the answer. A success may carry no body (204), hence the nullable value. */
    private suspend fun <A> send(memberId: String, write: Boolean, request: suspend () -> Response<A>): DataResult<A?> = try {
        val response = request()
        if (response.isSuccessful) {
            if (write) membership.markActive(memberId)
            DataResult.Success(response.body())
        } else {
            val reason = failureFor(response.code(), response.errorBody()?.string())
            if (reason == FailureReason.MEMBERSHIP_EXPIRED) membership.markExpired(memberId)
            DataResult.Failure(reason)
        }
    } catch (_: IOException) {
        DataResult.Failure(FailureReason.NETWORK)
    } catch (_: SerializationException) {
        DataResult.Failure(FailureReason.NETWORK)
    }

    private fun <A, T> DataResult<A?>.require(map: (A) -> T): DataResult<T> = when (this) {
        is DataResult.Failure -> this
        is DataResult.Success -> value?.let { DataResult.Success(map(it)) } ?: DataResult.Failure(FailureReason.OTHER)
    }
}

private fun ApiToday.toDomain() = Today(
    date = date,
    state = when (state) {
        WorkoutState.SCHEDULED -> DayState.SCHEDULED
        WorkoutState.REST_DAY -> DayState.REST_DAY
        WorkoutState.NO_PROGRAM -> DayState.NO_PROGRAM
    },
    programId = programId?.toString(),
    today = today?.toDomain(),
    makeUp = makeUp?.toDomain(),
)

private fun ApiWorkoutDay.toDomain() = WorkoutDay(
    scheduledDate = scheduledDate,
    label = label,
    attended = attended,
    exercises = exercises.map { WorkoutExercise(it.programExerciseId.toString(), it.name, it.sets, it.reps, it.completed) },
)

private fun ApiProgram.toDomain() = Program(
    id = id.toString(),
    name = name,
    daysPerWeek = daysPerWeek,
    days = days.sortedBy { it.weekday }.map { day ->
        ProgramDay(day.id.toString(), day.weekday, day.label, day.exercises.map { ProgramExercise(it.id.toString(), it.name, it.removed, it.sets, it.reps) })
    },
)

private fun ProgressPeriod.toApi() = when (this) {
    ProgressPeriod.WEEK -> ProgressPeriodKind.WEEK
    ProgressPeriod.MONTH -> ProgressPeriodKind.MONTH
}

private fun ApiProgress.toDomain() = Progress(
    period = when (period.kind) {
        ProgressPeriodKind.WEEK -> ProgressPeriod.WEEK
        ProgressPeriodKind.MONTH -> ProgressPeriod.MONTH
    },
    from = period.from,
    to = period.to,
    state = when (state) {
        ApiProgressState.OK -> ProgressState.OK
        ApiProgressState.NO_PROGRAM -> ProgressState.NO_PROGRAM
        ApiProgressState.NO_PLAN -> ProgressState.NO_PLAN
    },
    planned = planned,
    executed = executed,
    percent = percent,
    plannedDays = plannedDays,
    attendedDays = attendedDays,
)
