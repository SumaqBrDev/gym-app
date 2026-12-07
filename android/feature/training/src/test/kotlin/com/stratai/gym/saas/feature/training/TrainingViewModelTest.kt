package com.stratai.gym.saas.feature.training

import app.cash.turbine.test
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.DayState
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeTrainingRepository
import com.stratai.gym.saas.core.data.MainDispatcherRule
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.ProgramDay
import com.stratai.gym.saas.core.data.ProgramExercise
import com.stratai.gym.saas.core.data.Today
import com.stratai.gym.saas.core.data.WorkoutDay
import com.stratai.gym.saas.core.data.WorkoutExercise
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TrainingViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeTrainingRepository()
    private val membership = MembershipStatus()
    private val member = "m-1"

    // The server's today is deliberately far from any plausible device date, to prove the clock is never used.
    private val serverToday = LocalDate.of(2031, 3, 5)
    private val serverYesterday = serverToday.minusDays(1)

    private fun day(date: LocalDate, vararg completed: Boolean) =
        WorkoutDay(date, "Day", false, completed.mapIndexed { i, done -> WorkoutExercise("e-$date-$i", "Exercise $i", 3, 10, done) })

    private val program = Program("p-1", "Strength", 3, listOf(ProgramDay("d-1", 1, "Push", listOf(ProgramExercise("x-1", "Bench", false, 3, 10)))))

    private fun load(makeUp: WorkoutDay? = null, today: WorkoutDay? = day(serverToday, false, true)) {
        repository.today = DataResult.Success(Today(serverToday, DayState.SCHEDULED, "p-1", today, makeUp))
        repository.program = DataResult.Success(program)
    }

    private fun viewModel(hint: String? = null) = TrainingViewModel(repository, { member }, membership, { hint })

    private fun TrainingViewModel.completed(date: LocalDate) =
        (state.value.let { if (it.today?.scheduledDate == date) it.today else it.makeUp })!!.exercises.map { it.completed }

    @Test
    fun `loads the active program and today's day`() {
        load()

        val state = viewModel().state.value

        assertEquals(TrainingStatus.READY, state.status)
        assertEquals("Strength", state.program!!.name)
        assertEquals(serverToday, state.today!!.scheduledDate)
    }

    @Test
    fun `a member without a program sees the empty state and no program is requested`() {
        repository.today = DataResult.Success(Today(serverToday, DayState.NO_PROGRAM, null, null, null))

        assertEquals(TrainingStatus.NO_PROGRAM, viewModel().state.value.status)
    }

    @Test
    fun `a failed first load shows the error and retry recovers`() {
        val viewModel = viewModel()
        assertEquals(TrainingStatus.FAILED, viewModel.state.value.status)

        load()
        viewModel.refresh()

        assertEquals(TrainingStatus.READY, viewModel.state.value.status)
    }

    @Test
    fun `checking an exercise shows it done at once and sends the server's scheduled date`() {
        load()
        val viewModel = viewModel()
        repository.gate = CompletableDeferred()

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")

        assertEquals(listOf(true, true), viewModel.completed(serverToday))
        assertEquals(listOf(serverToday), repository.logs.map { it.scheduledDate })
        assertTrue(repository.logs.single().completed)

        repository.gate!!.complete(Unit)
        assertEquals(listOf(true, true), viewModel.completed(serverToday))
        assertNull(viewModel.state.value.message)
    }

    @Test
    fun `unchecking sends a removal`() {
        load()
        val viewModel = viewModel()

        viewModel.toggleExercise(serverToday, "e-$serverToday-1")

        assertEquals(listOf(false, false), viewModel.completed(serverToday))
        assertFalse(repository.logs.single().completed)
    }

    @Test
    fun `a make-up exercise is logged for yesterday's date`() {
        load(makeUp = day(serverYesterday, false))
        val viewModel = viewModel()

        viewModel.toggleExercise(serverYesterday, "e-$serverYesterday-0")

        assertEquals(listOf(serverYesterday), repository.logs.map { it.scheduledDate })
        assertEquals(listOf(true), viewModel.completed(serverYesterday))
    }

    @Test
    fun `a failed write rolls the exercise back and tells the member`() {
        load()
        val viewModel = viewModel()
        repository.exercise = DataResult.Failure(FailureReason.NETWORK)

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")

        assertEquals(listOf(false, true), viewModel.completed(serverToday))
        assertEquals(TrainingMessage.LOG_FAILED, viewModel.state.value.message)

        viewModel.dismissMessage()
        assertNull(viewModel.state.value.message)
    }

    @Test
    fun `a refused log date rolls back, explains it and reloads the day from the server`() {
        load()
        val viewModel = viewModel()
        repository.exercise = DataResult.Failure(FailureReason.LOG_DATE_NOT_ALLOWED)
        val loadsBefore = repository.todayCalls

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")

        assertEquals(TrainingMessage.DATE_NOT_ALLOWED, viewModel.state.value.message)
        assertEquals(listOf(false, true), viewModel.completed(serverToday))
        assertEquals(loadsBefore + 1, repository.todayCalls)
    }

    @Test
    fun `an expired membership rolls back and turns the screen read-only`() {
        load()
        val viewModel = viewModel()
        repository.exercise = DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED)

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")

        assertTrue(viewModel.state.value.readOnly)
        assertEquals(listOf(false, true), viewModel.completed(serverToday))
        assertNull(viewModel.state.value.message)
    }

    @Test
    fun `a read-only screen still sends the attempt because the server decides`() {
        load()
        val viewModel = viewModel()
        membership.markExpired(member)

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")
        viewModel.toggleAttendance(serverToday)

        assertEquals(1, repository.logs.size)
        assertEquals(1, repository.attendances.size)
        assertEquals(listOf(true, true), viewModel.completed(serverToday))
    }

    @Test
    fun `a renewed member whose write is accepted keeps the change`() {
        load()
        val viewModel = viewModel()
        membership.markExpired(member)

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")
        membership.markActive(member)

        assertFalse(viewModel.state.value.readOnly)
        assertEquals(listOf(true, true), viewModel.completed(serverToday))
        assertNull(viewModel.state.value.message)
    }

    @Test
    fun `a member that is still expired is refused, rolled back and shown the banner again`() {
        load()
        val viewModel = viewModel()
        membership.markExpired(member)
        repository.exercise = DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED)

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")

        assertTrue(viewModel.state.value.readOnly)
        assertEquals(listOf(false, true), viewModel.completed(serverToday))
    }

    @Test
    fun `a second tap while the first write is in flight is ignored`() {
        load()
        val viewModel = viewModel()
        repository.gate = CompletableDeferred()

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")
        viewModel.toggleExercise(serverToday, "e-$serverToday-0")

        assertEquals(1, repository.logs.size)
    }

    @Test
    fun `the attendance toggle is optimistic and rolls back on failure`() {
        load()
        val viewModel = viewModel()

        viewModel.toggleAttendance(serverToday)
        assertTrue(viewModel.state.value.today!!.attended)
        assertEquals(listOf(serverToday to true), repository.attendances)

        repository.attendance = DataResult.Failure(FailureReason.NETWORK)
        viewModel.toggleAttendance(serverToday)
        assertTrue(viewModel.state.value.today!!.attended)
        assertEquals(TrainingMessage.LOG_FAILED, viewModel.state.value.message)
    }

    private fun serverWith(vararg completed: Boolean, attended: Boolean = false) {
        repository.today = DataResult.Success(Today(serverToday, DayState.SCHEDULED, "p-1", day(serverToday, *completed).copy(attended = attended), null))
    }

    @Test
    fun `a refresh during a pending write waits for it and never flickers back`() = kotlinx.coroutines.test.runTest {
        load()
        val viewModel = viewModel()
        repository.gate = CompletableDeferred()

        viewModel.state.test {
            assertEquals(listOf(false, true), awaitItem().today!!.exercises.map { it.completed })
            viewModel.toggleExercise(serverToday, "e-$serverToday-0")
            assertEquals(listOf(true, true), awaitItem().today!!.exercises.map { it.completed })
            val loadsBefore = repository.todayCalls

            viewModel.refresh()
            assertEquals(loadsBefore, repository.todayCalls)

            serverWith(true, true, attended = true)
            repository.gate!!.complete(Unit)

            assertEquals(loadsBefore + 1, repository.todayCalls)
            expectNoEvents()
        }
        assertEquals(listOf(true, true), viewModel.completed(serverToday))
    }

    @Test
    fun `a refresh answered from before a write that finished meanwhile is dropped and asked again`() = kotlinx.coroutines.test.runTest {
        load()
        val viewModel = viewModel()
        repository.todayGate = CompletableDeferred()

        viewModel.state.test {
            awaitItem()
            val loadsBefore = repository.todayCalls
            viewModel.refresh()
            viewModel.toggleExercise(serverToday, "e-$serverToday-0")
            assertEquals(listOf(true, true), awaitItem().today!!.exercises.map { it.completed })

            serverWith(true, true, attended = true)
            repository.todayGate!!.complete(Unit)

            assertEquals(loadsBefore + 2, repository.todayCalls)
            expectNoEvents()
        }
    }

    @Test
    fun `a refresh with no write pending loads at once`() {
        load()
        val viewModel = viewModel()
        val loadsBefore = repository.todayCalls

        viewModel.refresh()

        assertEquals(loadsBefore + 1, repository.todayCalls)
    }

    @Test
    fun `the first time the screen is shown does not load again, coming back does`() {
        load()
        val viewModel = viewModel()
        assertEquals(1, repository.todayCalls)

        viewModel.onScreenShown()
        assertEquals(1, repository.todayCalls)

        viewModel.onScreenShown()
        assertEquals(2, repository.todayCalls)
    }

    @Test
    fun `checking an exercise marks the day attended at once and a failed write restores both`() {
        load()
        val viewModel = viewModel()
        assertFalse(viewModel.state.value.today!!.attended)
        repository.exercise = DataResult.Failure(FailureReason.NETWORK)
        repository.gate = CompletableDeferred()

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")
        assertTrue(viewModel.state.value.today!!.attended)

        repository.gate!!.complete(Unit)
        assertFalse(viewModel.state.value.today!!.attended)
        assertEquals(listOf(false, true), viewModel.completed(serverToday))
    }

    @Test
    fun `unchecking the last exercise leaves the attended flag as it was until a refresh`() {
        repository.today = DataResult.Success(Today(serverToday, DayState.SCHEDULED, "p-1", day(serverToday, true).copy(attended = true), null))
        repository.program = DataResult.Success(program)
        val viewModel = viewModel()

        viewModel.toggleExercise(serverToday, "e-$serverToday-0")
        assertTrue(viewModel.state.value.today!!.attended)

        serverWith(false, attended = false)
        viewModel.refresh()
        assertFalse(viewModel.state.value.today!!.attended)
    }

    @Test
    fun `state updates are observable as a flow`() = kotlinx.coroutines.test.runTest {
        load()
        val viewModel = viewModel()

        viewModel.state.test {
            assertEquals(TrainingStatus.READY, awaitItem().status)
            viewModel.toggleExercise(serverToday, "e-$serverToday-0")
            assertEquals(listOf(true, true), awaitItem().today!!.exercises.map { it.completed })
        }
    }

    @Test
    fun `the program the profile names is requested without waiting for today`() {
        load()
        val gate = CompletableDeferred<Unit>()
        repository.todayGate = gate

        viewModel(hint = "p-1")

        assertEquals(listOf("p-1"), repository.programCalls)
        gate.complete(Unit)
    }

    @Test
    fun `when today names the same program it is loaded only once`() {
        load()

        val state = viewModel(hint = "p-1").state.value

        assertEquals(listOf("p-1"), repository.programCalls)
        assertEquals("Strength", state.program!!.name)
    }

    @Test
    fun `a program the profile no longer names is replaced by the one today names`() {
        load()
        repository.programById["p-old"] = DataResult.Success(program.copy(id = "p-old", name = "Old plan"))

        val state = viewModel(hint = "p-old").state.value

        assertEquals(listOf("p-old", "p-1"), repository.programCalls)
        assertEquals("Strength", state.program!!.name)
    }

    @Test
    fun `without a hint the program comes from today`() {
        load()

        viewModel(hint = null)

        assertEquals(listOf("p-1"), repository.programCalls)
    }

    @Test
    fun `a member without a program asks for none even when the profile named a stale one`() {
        repository.today = DataResult.Success(Today(serverToday, DayState.NO_PROGRAM, null, null, null))

        val state = viewModel(hint = "p-gone").state.value

        assertEquals(TrainingStatus.NO_PROGRAM, state.status)
        assertNull(state.program)
    }
}
