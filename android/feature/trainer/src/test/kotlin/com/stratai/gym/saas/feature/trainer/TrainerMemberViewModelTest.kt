package com.stratai.gym.saas.feature.trainer

import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.DayState
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeProgramsRepository
import com.stratai.gym.saas.core.data.FakeTrainingRepository
import com.stratai.gym.saas.core.data.MainDispatcherRule
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.ProgramSource
import com.stratai.gym.saas.core.data.Progress
import com.stratai.gym.saas.core.data.ProgressPeriod
import com.stratai.gym.saas.core.data.ProgressState
import com.stratai.gym.saas.core.data.Today
import com.stratai.gym.saas.core.data.TrainerMember
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TrainerMemberViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val training = FakeTrainingRepository()
    private val programs = FakeProgramsRepository()

    private val ana = TrainerMember("m-1", "ana", "Ana", null)
    private val bruno = TrainerMember("m-2", "bruno", "Bruno", null)

    private fun progress(period: ProgressPeriod, percent: Int) =
        DataResult.Success(Progress(period, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), ProgressState.OK, 10, 5, percent, 4, 2))

    private fun program(id: String, source: ProgramSource, active: Boolean = false) =
        Program(id = id, name = "Plan $id", daysPerWeek = 3, days = emptyList(), source = source, active = active)

    private val rest = DataResult.Success(Today(LocalDate.of(2026, 12, 7), DayState.REST_DAY, "p1", null, null))

    private fun viewModel(): TrainerMemberViewModel {
        training.progress = progress(ProgressPeriod.WEEK, 40)
        training.today = rest
        programs.list = DataResult.Success(listOf(program("p1", ProgramSource.TRAINER, active = true), program("p2", ProgramSource.SELF)))
        return TrainerMemberViewModel(training, programs)
    }

    @Test
    fun `nothing is open until a member is chosen`() {
        val viewModel = viewModel()

        assertNull(viewModel.state.value.member)
        assertEquals(0, training.todayCalls)
    }

    @Test
    fun `opening a member loads progress, today and programs for that member only`() {
        val viewModel = viewModel()

        viewModel.open(ana)

        val state = viewModel.state.value
        assertEquals(ana, state.member)
        assertEquals(40, (state.progress as Load.Ready).value.percent)
        assertEquals(DayState.REST_DAY, (state.today as Load.Ready).value.state)
        assertEquals(listOf("p1", "p2"), (state.programs as Load.Ready).value.map { it.id })
        assertEquals(listOf(ProgressPeriod.WEEK), training.progressCalls)
        assertEquals(listOf("list" to "m-1"), programs.calls)
    }

    @Test
    fun `each section fails on its own and can be retried`() {
        val viewModel = viewModel()
        training.today = DataResult.Failure(FailureReason.NETWORK)

        viewModel.open(ana)

        assertTrue(viewModel.state.value.today is Load.Failed)
        assertTrue(viewModel.state.value.progress is Load.Ready)
        assertTrue(viewModel.state.value.programs is Load.Ready)

        training.today = rest
        viewModel.retry(Section.TODAY)
        assertTrue(viewModel.state.value.today is Load.Ready)
    }

    @Test
    fun `switching the period drops the numbers of the other one`() {
        val viewModel = viewModel()
        viewModel.open(ana)
        val gate = CompletableDeferred<Unit>()
        training.progressGate = gate
        training.progress = progress(ProgressPeriod.MONTH, 70)

        viewModel.selectPeriod(ProgressPeriod.MONTH)

        assertEquals(ProgressPeriod.MONTH, viewModel.state.value.period)
        assertTrue(viewModel.state.value.progress is Load.Loading)
        gate.complete(Unit)
        assertEquals(70, (viewModel.state.value.progress as Load.Ready).value.percent)
    }

    @Test
    fun `a late answer for the previous period never lands on the new one`() {
        val viewModel = viewModel()
        viewModel.open(ana)
        val old = CompletableDeferred<Unit>()
        training.progressGate = old
        training.progress = progress(ProgressPeriod.MONTH, 70)
        viewModel.selectPeriod(ProgressPeriod.MONTH)
        training.progressGate = null
        training.progress = progress(ProgressPeriod.WEEK, 10)
        viewModel.selectPeriod(ProgressPeriod.WEEK)

        old.complete(Unit)

        assertEquals(10, (viewModel.state.value.progress as Load.Ready).value.percent)
    }

    @Test
    fun `a late answer of the previous member never shows under the next one`() {
        val viewModel = viewModel()
        val gate = CompletableDeferred<Unit>()
        programs.listGate = gate
        programs.listIgnoresCancellation = true
        programs.list = DataResult.Success(listOf(program("ana-program", ProgramSource.TRAINER)))
        viewModel.open(ana)
        programs.listGate = null
        programs.list = DataResult.Success(listOf(program("bruno-program", ProgramSource.TRAINER)))
        viewModel.open(bruno)

        gate.complete(Unit)

        assertEquals(listOf("bruno-program"), (viewModel.state.value.programs as Load.Ready).value.map { it.id })
        assertEquals(bruno, viewModel.state.value.member)
    }

    @Test
    fun `closing forgets the member and every number of them`() {
        val viewModel = viewModel()
        viewModel.open(ana)

        viewModel.close()

        assertEquals(TrainerMemberState(), viewModel.state.value)
    }

    @Test
    fun `opening the same member again keeps what is loaded`() {
        val viewModel = viewModel()
        viewModel.open(ana)
        viewModel.selectPeriod(ProgressPeriod.MONTH)

        viewModel.open(ana)

        assertEquals(ProgressPeriod.MONTH, viewModel.state.value.period)
        assertEquals(1, training.todayCalls)
    }

    @Test
    fun `coming back to the screen reloads the programs the builder may have changed`() {
        val viewModel = viewModel()
        viewModel.open(ana)
        assertEquals(1, programs.listCalls)

        viewModel.onScreenShown()
        assertEquals(1, programs.listCalls)
        viewModel.onScreenShown()
        assertEquals(2, programs.listCalls)
        assertEquals(2, training.todayCalls)
    }

    @Test
    fun `only a trainer program can be deleted, after a confirmation`() {
        val viewModel = viewModel()
        viewModel.open(ana)

        viewModel.askDelete("p2")
        assertNull(viewModel.state.value.confirmDelete)
        viewModel.askDelete("p1")
        assertEquals("p1", viewModel.state.value.confirmDelete?.id)
        assertTrue(programs.deleted.isEmpty())

        viewModel.confirmDelete()

        assertEquals(listOf("p1"), programs.deleted)
        assertEquals(listOf("delete" to "m-1"), programs.calls.filter { it.first == "delete" })
        assertEquals(listOf("p2"), (viewModel.state.value.programs as Load.Ready).value.map { it.id })
        assertNull(viewModel.state.value.confirmDelete)
    }

    @Test
    fun `a trainer delete asks the repository not to track the membership`() {
        val viewModel = viewModel()
        viewModel.open(ana)
        viewModel.askDelete("p1")

        viewModel.confirmDelete()

        assertEquals(false, programs.tracking["delete"])
    }

    @Test
    fun `cancelling the confirmation deletes nothing`() {
        val viewModel = viewModel()
        viewModel.open(ana)
        viewModel.askDelete("p1")

        viewModel.cancelDelete()

        assertTrue(programs.deleted.isEmpty())
        assertNull(viewModel.state.value.confirmDelete)
    }

    @Test
    fun `a refused delete says so and reloads the list`() {
        val viewModel = viewModel()
        viewModel.open(ana)
        viewModel.askDelete("p1")
        programs.delete = DataResult.Failure(FailureReason.OTHER)

        viewModel.confirmDelete()

        assertEquals(DetailMessage.DELETE_FAILED, viewModel.state.value.message)
        assertEquals(2, programs.listCalls)
        viewModel.dismissMessage()
        assertNull(viewModel.state.value.message)
    }

    @Test
    fun `deleting a program that is already gone sends one request`() {
        val viewModel = viewModel()
        viewModel.open(ana)
        viewModel.askDelete("p1")
        viewModel.confirmDelete()
        viewModel.askDelete("p1")

        assertFalse(viewModel.state.value.busy)
        assertEquals(listOf("p1"), programs.deleted)
    }
}
