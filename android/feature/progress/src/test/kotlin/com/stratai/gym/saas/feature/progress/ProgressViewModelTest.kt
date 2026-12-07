package com.stratai.gym.saas.feature.progress

import app.cash.turbine.test
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeTrainingRepository
import com.stratai.gym.saas.core.data.MainDispatcherRule
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Progress
import com.stratai.gym.saas.core.data.ProgressPeriod
import com.stratai.gym.saas.core.data.ProgressState
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProgressViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeTrainingRepository()
    private val membership = MembershipStatus()
    private val member = "m-1"

    private fun ok(period: ProgressPeriod, percent: Int, executed: Int = 3, planned: Int = 4) = DataResult.Success(
        Progress(period, LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 6), ProgressState.OK, planned, executed, percent, 3, 2),
    )

    private fun empty(state: ProgressState) = DataResult.Success(
        Progress(ProgressPeriod.WEEK, LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 6), state, 0, 0, null, 0, 0),
    )

    private fun viewModel(id: String? = member) = ProgressViewModel(repository, { id }, membership)

    @Test
    fun `loads the week first and shows percent, exercises and attended days`() {
        repository.progress = ok(ProgressPeriod.WEEK, percent = 75)

        val state = viewModel().state.value

        assertEquals(listOf(ProgressPeriod.WEEK), repository.progressCalls)
        assertEquals(ProgressStatus.OK, state.status)
        assertEquals(ProgressPeriod.WEEK, state.period)
        assertEquals(75, state.progress!!.percent)
        assertEquals(3, state.progress!!.executed)
        assertEquals(4, state.progress!!.planned)
        assertEquals(2, state.progress!!.attendedDays)
        assertEquals(3, state.progress!!.plannedDays)
    }

    @Test
    fun `a member without a program or without a plan gets their own empty state`() {
        repository.progress = empty(ProgressState.NO_PROGRAM)
        assertEquals(ProgressStatus.NO_PROGRAM, viewModel().state.value.status)

        repository.progress = empty(ProgressState.NO_PLAN)
        assertEquals(ProgressStatus.NO_PLAN, viewModel().state.value.status)
    }

    @Test
    fun `a failed first load shows the error and retry loads again`() = runTest {
        repository.progress = DataResult.Failure(FailureReason.NETWORK)
        val viewModel = viewModel()
        assertEquals(ProgressStatus.FAILED, viewModel.state.value.status)

        repository.progress = ok(ProgressPeriod.WEEK, 50)
        viewModel.state.test {
            assertEquals(ProgressStatus.FAILED, awaitItem().status)
            viewModel.refresh()
            assertEquals(ProgressStatus.LOADING, awaitItem().status)
            assertEquals(ProgressStatus.OK, awaitItem().status)
        }
    }

    @Test
    fun `switching to the month asks for the month and keeps it selected`() {
        repository.progress = ok(ProgressPeriod.WEEK, 75)
        val viewModel = viewModel()

        repository.progress = ok(ProgressPeriod.MONTH, 40)
        viewModel.selectPeriod(ProgressPeriod.MONTH)

        assertEquals(listOf(ProgressPeriod.WEEK, ProgressPeriod.MONTH), repository.progressCalls)
        assertEquals(ProgressPeriod.MONTH, viewModel.state.value.period)
        assertEquals(40, viewModel.state.value.progress!!.percent)
    }

    @Test
    fun `choosing the period that is already selected does not reload`() {
        repository.progress = ok(ProgressPeriod.WEEK, 75)
        val viewModel = viewModel()

        viewModel.selectPeriod(ProgressPeriod.WEEK)

        assertEquals(1, repository.progressCalls.size)
    }

    @Test
    fun `while the other period loads the old numbers are not shown under the new tab`() = runTest {
        repository.progress = ok(ProgressPeriod.WEEK, 75)
        val viewModel = viewModel()
        val gate = CompletableDeferred<Unit>()
        repository.progressGate = gate
        repository.progress = ok(ProgressPeriod.MONTH, 40)

        viewModel.selectPeriod(ProgressPeriod.MONTH)

        assertEquals(ProgressStatus.LOADING, viewModel.state.value.status)
        assertNull(viewModel.state.value.progress)
        gate.complete(Unit)
        assertEquals(40, viewModel.state.value.progress!!.percent)
    }

    @Test
    fun `a late answer for the period the member left never overwrites the one they chose`() {
        val gate = CompletableDeferred<Unit>()
        repository.progressGate = gate
        repository.progress = ok(ProgressPeriod.WEEK, 75)
        val viewModel = viewModel()

        repository.progressGate = null
        repository.progress = ok(ProgressPeriod.MONTH, 40)
        viewModel.selectPeriod(ProgressPeriod.MONTH)
        gate.complete(Unit)

        assertEquals(ProgressPeriod.MONTH, viewModel.state.value.period)
        assertEquals(40, viewModel.state.value.progress!!.percent)
    }

    @Test
    fun `a failed switch shows the error for the chosen period and retry asks for that period`() {
        repository.progress = ok(ProgressPeriod.WEEK, 75)
        val viewModel = viewModel()

        repository.progress = DataResult.Failure(FailureReason.SERVER)
        viewModel.selectPeriod(ProgressPeriod.MONTH)
        assertEquals(ProgressStatus.FAILED, viewModel.state.value.status)
        assertEquals(ProgressPeriod.MONTH, viewModel.state.value.period)

        repository.progress = ok(ProgressPeriod.MONTH, 40)
        viewModel.refresh()

        assertEquals(ProgressPeriod.MONTH, repository.progressCalls.last())
        assertEquals(ProgressStatus.OK, viewModel.state.value.status)
    }

    @Test
    fun `the read-only banner follows the membership of this member only`() {
        repository.progress = ok(ProgressPeriod.WEEK, 75)
        val viewModel = viewModel()
        assertFalse(viewModel.state.value.readOnly)

        membership.markExpired("someone-else")
        assertFalse(viewModel.state.value.readOnly)
        membership.markExpired(member)
        assertTrue(viewModel.state.value.readOnly)
        membership.markActive(member)
        assertFalse(viewModel.state.value.readOnly)
    }

    @Test
    fun `an expired member still reads their progress`() {
        membership.markExpired(member)
        repository.progress = ok(ProgressPeriod.WEEK, 75)

        val state = viewModel().state.value

        assertTrue(state.readOnly)
        assertEquals(ProgressStatus.OK, state.status)
    }

    @Test
    fun `without a signed-in member nothing is requested`() {
        val state = viewModel(id = null).state.value

        assertEquals(ProgressStatus.FAILED, state.status)
        assertTrue(repository.progressCalls.isEmpty())
    }

    @Test
    fun `coming back to the screen reloads quietly and a failed reload keeps what was shown`() {
        repository.progress = ok(ProgressPeriod.WEEK, 75)
        val viewModel = viewModel()
        viewModel.onScreenShown()
        assertEquals(1, repository.progressCalls.size)

        repository.progress = ok(ProgressPeriod.WEEK, 80)
        viewModel.onScreenShown()
        assertEquals(80, viewModel.state.value.progress!!.percent)

        repository.progress = DataResult.Failure(FailureReason.NETWORK)
        viewModel.onScreenShown()
        assertEquals(ProgressStatus.OK, viewModel.state.value.status)
        assertEquals(80, viewModel.state.value.progress!!.percent)
    }
}
