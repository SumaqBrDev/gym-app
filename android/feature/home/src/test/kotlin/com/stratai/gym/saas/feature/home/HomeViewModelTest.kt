package com.stratai.gym.saas.feature.home

import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.DayState
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeTrainingRepository
import com.stratai.gym.saas.core.data.MainDispatcherRule
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Today
import com.stratai.gym.saas.core.data.WorkoutDay
import com.stratai.gym.saas.core.data.WorkoutExercise
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeTrainingRepository()
    private val membership = MembershipStatus()
    private val member = "m-1"
    private val tuesday = LocalDate.of(2026, 12, 8)

    private fun exercise(id: String, completed: Boolean) = WorkoutExercise(id, "Exercise $id", 3, 10, completed)

    private fun day(date: LocalDate, vararg exercises: WorkoutExercise) = WorkoutDay(date, "Day", false, exercises.toList())

    private fun scheduled(makeUp: WorkoutDay? = null) =
        DataResult.Success(Today(tuesday, DayState.SCHEDULED, "p-1", day(tuesday, exercise("a", true), exercise("b", false)), makeUp))

    private fun viewModel(id: String? = member) = HomeViewModel(repository, { id }, membership)

    @Test
    fun `shows today's scheduled day with the state of each exercise`() {
        repository.today = scheduled()

        val state = viewModel().state.value

        assertEquals(HomeStatus.SCHEDULED, state.status)
        assertEquals(listOf(true, false), state.today!!.exercises.map { it.completed })
        assertNull(state.makeUp)
        assertFalse(state.readOnly)
    }

    @Test
    fun `the make-up banner lists only the unfinished exercises of yesterday`() {
        val yesterday = day(tuesday.minusDays(1), exercise("x", true), exercise("y", false))
        repository.today = scheduled(makeUp = yesterday)

        val makeUp = viewModel().state.value.makeUp!!

        assertEquals(tuesday.minusDays(1), makeUp.scheduledDate)
        assertEquals(listOf("y"), makeUp.exercises.map { it.id })
    }

    @Test
    fun `a make-up day that is fully done shows no banner`() {
        repository.today = scheduled(makeUp = day(tuesday.minusDays(1), exercise("x", true)))

        assertNull(viewModel().state.value.makeUp)
    }

    @Test
    fun `a rest day still offers yesterday's make-up`() {
        val makeUp = day(tuesday.minusDays(1), exercise("y", false))
        repository.today = DataResult.Success(Today(tuesday, DayState.REST_DAY, "p-1", null, makeUp))

        val state = viewModel().state.value

        assertEquals(HomeStatus.REST_DAY, state.status)
        assertEquals(1, state.makeUp!!.exercises.size)
    }

    @Test
    fun `a member without an active program sees the empty state`() {
        repository.today = DataResult.Success(Today(tuesday, DayState.NO_PROGRAM, null, null, null))

        assertEquals(HomeStatus.NO_PROGRAM, viewModel().state.value.status)
    }

    @Test
    fun `a failed load shows the error and retry loads again`() {
        val viewModel = viewModel()
        assertEquals(HomeStatus.FAILED, viewModel.state.value.status)

        repository.today = scheduled()
        viewModel.refresh()

        assertEquals(HomeStatus.SCHEDULED, viewModel.state.value.status)
    }

    @Test
    fun `a failed refresh keeps what was already on screen`() {
        repository.today = scheduled()
        val viewModel = viewModel()

        repository.today = DataResult.Failure(FailureReason.NETWORK)
        viewModel.refresh()

        assertEquals(HomeStatus.SCHEDULED, viewModel.state.value.status)
    }

    @Test
    fun `an expired membership turns the screen read-only, also when it is learned later`() {
        repository.today = scheduled()
        val viewModel = viewModel()
        assertFalse(viewModel.state.value.readOnly)

        membership.markExpired(member)

        assertTrue(viewModel.state.value.readOnly)
        assertEquals(HomeStatus.SCHEDULED, viewModel.state.value.status)
    }

    @Test
    fun `without a member session the load fails`() {
        assertEquals(HomeStatus.FAILED, viewModel(id = null).state.value.status)
    }

    @Test
    fun `the first time the screen is shown does not load again, coming back does`() {
        repository.today = scheduled()
        val viewModel = viewModel()
        assertEquals(1, repository.todayCalls)

        viewModel.onScreenShown()
        assertEquals(1, repository.todayCalls)

        viewModel.onScreenShown()
        assertEquals(2, repository.todayCalls)
    }
}
