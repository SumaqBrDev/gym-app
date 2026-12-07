package com.stratai.gym.saas.feature.trainer

import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeTrainerRepository
import com.stratai.gym.saas.core.data.MainDispatcherRule
import com.stratai.gym.saas.core.data.Progress
import com.stratai.gym.saas.core.data.ProgressPeriod
import com.stratai.gym.saas.core.data.ProgressState
import com.stratai.gym.saas.core.data.TrainerMember
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TrainerMembersViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeTrainerRepository()

    private fun progress(state: ProgressState, percent: Int?) =
        Progress(ProgressPeriod.MONTH, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), state, 10, 5, percent, 4, 2)

    private val ana = TrainerMember("m-1", "ana", "Ana Lopez", progress(ProgressState.OK, 50))
    private val bruno = TrainerMember("m-2", "bruno.r", "Bruno Reis", progress(ProgressState.NO_PROGRAM, null))
    private val carla = TrainerMember("m-3", "carla", "Carla", null)

    private fun viewModel() = TrainerMembersViewModel(repository)

    @Test
    fun `loads the members in the order the server sent them`() {
        repository.members = DataResult.Success(listOf(ana, bruno, carla))

        val state = viewModel().state.value

        assertEquals(MembersStatus.READY, state.status)
        assertEquals(listOf("m-1", "m-2", "m-3"), state.visible.map { it.memberId })
    }

    @Test
    fun `an empty list is ready and says there is nobody`() {
        repository.members = DataResult.Success(emptyList())

        val state = viewModel().state.value

        assertEquals(MembersStatus.READY, state.status)
        assertTrue(state.visible.isEmpty())
        assertFalse(state.filtering)
    }

    @Test
    fun `the first load failing shows the error, and retrying loads`() {
        repository.members = DataResult.Failure(FailureReason.NETWORK)
        val viewModel = viewModel()
        assertEquals(MembersStatus.FAILED, viewModel.state.value.status)

        repository.members = DataResult.Success(listOf(ana))
        viewModel.refresh()

        assertEquals(MembersStatus.READY, viewModel.state.value.status)
        assertEquals(1, viewModel.state.value.visible.size)
    }

    @Test
    fun `a first load that fails is not left refreshing`() {
        repository.members = DataResult.Failure(FailureReason.NETWORK)

        val state = viewModel().state.value

        assertEquals(MembersStatus.FAILED, state.status)
        assertFalse(state.refreshing)
    }

    @Test
    fun `search filters by name or username, ignoring case and spaces around`() {
        repository.members = DataResult.Success(listOf(ana, bruno, carla))
        val viewModel = viewModel()

        viewModel.setQuery("  LOPEZ ")
        assertEquals(listOf("m-1"), viewModel.state.value.visible.map { it.memberId })

        viewModel.setQuery("bruno.r")
        assertEquals(listOf("m-2"), viewModel.state.value.visible.map { it.memberId })

        viewModel.setQuery("zzz")
        assertTrue(viewModel.state.value.visible.isEmpty())
        assertTrue(viewModel.state.value.filtering)

        viewModel.setQuery("   ")
        assertEquals(3, viewModel.state.value.visible.size)
        assertFalse(viewModel.state.value.filtering)
    }

    @Test
    fun `a failed refresh keeps the list on screen and says so`() {
        repository.members = DataResult.Success(listOf(ana))
        val viewModel = viewModel()
        repository.members = DataResult.Failure(FailureReason.SERVER)

        viewModel.refresh()

        assertEquals(MembersStatus.READY, viewModel.state.value.status)
        assertEquals(1, viewModel.state.value.visible.size)
        assertTrue(viewModel.state.value.refreshFailed)

        repository.members = DataResult.Success(listOf(ana, bruno))
        viewModel.refresh()
        assertFalse(viewModel.state.value.refreshFailed)
        assertEquals(2, viewModel.state.value.visible.size)
    }

    @Test
    fun `a refresh keeps the search text and shows the spinner while it runs`() {
        repository.members = DataResult.Success(listOf(ana, bruno))
        val viewModel = viewModel()
        viewModel.setQuery("ana")
        val gate = CompletableDeferred<Unit>()
        repository.gate = gate

        viewModel.refresh()
        assertTrue(viewModel.state.value.refreshing)
        gate.complete(Unit)

        assertFalse(viewModel.state.value.refreshing)
        assertEquals("ana", viewModel.state.value.query)
    }

    @Test
    fun `a newer refresh replaces one still in flight`() {
        repository.members = DataResult.Success(listOf(ana))
        val viewModel = viewModel()
        val old = CompletableDeferred<Unit>()
        repository.gate = old
        viewModel.refresh()
        repository.members = DataResult.Success(listOf(bruno))
        repository.gate = null
        viewModel.refresh()

        old.complete(Unit)

        assertEquals(listOf("m-2"), viewModel.state.value.visible.map { it.memberId })
    }

    @Test
    fun `coming back to the screen reloads but the first show does not`() {
        repository.members = DataResult.Success(listOf(ana))
        val viewModel = viewModel()
        assertEquals(1, repository.calls)

        viewModel.onScreenShown()
        assertEquals(1, repository.calls)
        viewModel.onScreenShown()
        assertEquals(2, repository.calls)
    }

    @Test
    fun `the row of a member reports the state of the month`() {
        assertEquals(MemberProgressLabel.Percent(50), ana.label())
        assertEquals(MemberProgressLabel.NoProgram, bruno.label())
        assertEquals(MemberProgressLabel.NoData, carla.label())
        assertEquals(MemberProgressLabel.NoPlan, TrainerMember("m", "u", "U", progress(ProgressState.NO_PLAN, null)).label())
        // A state OK without a percent never shows a made-up number.
        assertEquals(MemberProgressLabel.NoData, TrainerMember("m", "u", "U", progress(ProgressState.OK, null)).label())
    }
}
