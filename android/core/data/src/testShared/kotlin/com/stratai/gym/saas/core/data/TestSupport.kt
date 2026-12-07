package com.stratai.gym.saas.core.data

import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

// Compiled into the unit tests of every module that uses it (see the `testShared` source set in their build files).

/** Runs `viewModelScope` work eagerly on the test thread. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(UnconfinedTestDispatcher())

    override fun finished(description: Description) = Dispatchers.resetMain()
}

class LogCall(val scheduledDate: LocalDate, val exerciseId: String, val completed: Boolean)

/** A scripted repository: set the results, inspect the writes. */
class FakeTrainingRepository : TrainingRepository {
    var today: DataResult<Today> = DataResult.Failure(FailureReason.OTHER)
    var program: DataResult<Program> = DataResult.Failure(FailureReason.OTHER)
    var exercise: DataResult<Unit> = DataResult.Success(Unit)
    var attendance: DataResult<Boolean>? = null
    var todayCalls = 0
    val logs = mutableListOf<LogCall>()
    val attendances = mutableListOf<Pair<LocalDate, Boolean>>()

    /** When set, [setExercise] suspends until it completes, to observe the optimistic state. */
    var gate: CompletableDeferred<Unit>? = null

    /** When set, [today] answers with what was scripted when it was called, but only once this completes. */
    var todayGate: CompletableDeferred<Unit>? = null

    override suspend fun today(memberId: String): DataResult<Today> {
        todayCalls++
        val answer = today
        todayGate?.await()
        return answer
    }

    override suspend fun program(memberId: String, programId: String) = program

    override suspend fun setExercise(memberId: String, scheduledDate: LocalDate, exerciseId: String, completed: Boolean): DataResult<Unit> {
        logs += LogCall(scheduledDate, exerciseId, completed)
        gate?.await()
        return exercise
    }

    override suspend fun setAttendance(memberId: String, scheduledDate: LocalDate, attended: Boolean): DataResult<Boolean> {
        attendances += scheduledDate to attended
        return attendance ?: DataResult.Success(attended)
    }
}
