package com.stratai.gym.saas.feature.programs

import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeProgramsRepository
import com.stratai.gym.saas.core.data.MainDispatcherRule
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.ProgramSource
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MyProgramsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeProgramsRepository()
    private val membership = MembershipStatus()
    private val member = "m-1"
    private var profileRefreshes = 0

    private fun program(id: String, source: ProgramSource = ProgramSource.SELF, active: Boolean = false) =
        Program(id = id, name = "Plan $id", daysPerWeek = 0, days = emptyList(), source = source, active = active)

    private fun load(vararg programs: Program) {
        repository.list = DataResult.Success(programs.toList())
    }

    private fun viewModel() = MyProgramsViewModel(repository, { member }, membership, { profileRefreshes++ })

    @Test
    fun `a slow reload that started before a choice never overwrites it`() {
        load(program("a"), program("b"))
        val viewModel = viewModel()
        val gate = CompletableDeferred<Unit>()
        repository.listGate = gate
        viewModel.refresh()

        viewModel.activate("a")
        gate.complete(Unit)

        assertEquals("a", viewModel.state.value.activeId)
    }

    @Test
    fun `a refused change reloads the list because the program may be gone`() {
        load(program("a"), program("b"))
        val viewModel = viewModel()
        repository.delete = DataResult.Failure(FailureReason.OTHER)
        load(program("b"))

        viewModel.delete("a")
        viewModel.confirm()

        assertEquals(2, repository.listCalls)
        assertEquals(listOf("b"), viewModel.state.value.programs.map { it.id })
        assertEquals(ProgramsMessage.CHANGE_FAILED, viewModel.state.value.message)
    }

    @Test
    fun `lists the programs of the member and tells which one is active`() {
        load(program("a"), program("b", ProgramSource.TRAINER, active = true))

        val state = viewModel().state.value

        assertEquals(ProgramsStatus.READY, state.status)
        assertEquals(listOf("a", "b"), state.programs.map { it.id })
        assertEquals("b", state.activeId)
    }

    @Test
    fun `a failed first load shows the error and retry recovers`() {
        repository.list = DataResult.Failure(FailureReason.NETWORK)
        val viewModel = viewModel()
        assertEquals(ProgramsStatus.FAILED, viewModel.state.value.status)

        load(program("a"))
        viewModel.refresh()

        assertEquals(ProgramsStatus.READY, viewModel.state.value.status)
    }

    @Test
    fun `choosing a program when none is active needs no confirmation and refreshes what the session knows`() {
        load(program("a"), program("b"))
        val viewModel = viewModel()

        viewModel.activate("a")

        assertEquals(listOf<String?>("a"), repository.activations)
        assertEquals("a", viewModel.state.value.activeId)
        assertNull(viewModel.state.value.confirm)
        assertEquals(1, profileRefreshes)
    }

    @Test
    fun `switching the active program asks first because progress is recomputed`() {
        load(program("a", active = true), program("b"))
        val viewModel = viewModel()

        viewModel.activate("b")

        assertEquals(ProgramsConfirm.Activate(program("b")), viewModel.state.value.confirm)
        assertTrue(repository.activations.isEmpty())

        viewModel.confirm()

        assertEquals(listOf<String?>("b"), repository.activations)
        assertEquals("b", viewModel.state.value.activeId)
        assertEquals(listOf(false, true), viewModel.state.value.programs.map { it.active })
        assertNull(viewModel.state.value.confirm)
    }

    @Test
    fun `cancelling the confirmation changes nothing`() {
        load(program("a", active = true), program("b"))
        val viewModel = viewModel()
        viewModel.activate("b")

        viewModel.cancelConfirm()

        assertNull(viewModel.state.value.confirm)
        assertTrue(repository.activations.isEmpty())
        assertEquals("a", viewModel.state.value.activeId)
    }

    @Test
    fun `choosing the program that is already active does nothing`() {
        load(program("a", active = true))
        val viewModel = viewModel()

        viewModel.activate("a")

        assertTrue(repository.activations.isEmpty())
        assertNull(viewModel.state.value.confirm)
    }

    @Test
    fun `clearing the active program is confirmed and sends no program`() {
        load(program("a", active = true))
        val viewModel = viewModel()

        viewModel.clearActive()
        assertEquals(ProgramsConfirm.Clear, viewModel.state.value.confirm)
        viewModel.confirm()

        assertEquals(listOf<String?>(null), repository.activations)
        assertNull(viewModel.state.value.activeId)
        assertEquals(1, profileRefreshes)
    }

    @Test
    fun `a trainer program can be chosen but never deleted`() {
        load(program("t", ProgramSource.TRAINER))
        val viewModel = viewModel()

        viewModel.delete("t")
        viewModel.activate("t")

        assertNull(viewModel.state.value.confirm)
        assertTrue(repository.deleted.isEmpty())
        assertEquals("t", viewModel.state.value.activeId)
    }

    @Test
    fun `deleting a program of their own is confirmed and removes it`() {
        load(program("a"), program("b"))
        val viewModel = viewModel()

        viewModel.delete("a")
        assertEquals(ProgramsConfirm.Delete(program("a")), viewModel.state.value.confirm)
        viewModel.confirm()

        assertEquals(listOf("a"), repository.deleted)
        assertEquals(listOf("b"), viewModel.state.value.programs.map { it.id })
        assertEquals(0, profileRefreshes)
    }

    @Test
    fun `deleting the active program leaves the member without one`() {
        load(program("a", active = true), program("b"))
        val viewModel = viewModel()

        viewModel.delete("a")
        viewModel.confirm()

        assertNull(viewModel.state.value.activeId)
        assertEquals(1, profileRefreshes)
    }

    @Test
    fun `an expired membership undoes nothing it did not do, shows the banner and keeps the list`() {
        load(program("a"))
        val viewModel = viewModel()
        repository.setActive = DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED)

        viewModel.activate("a")

        assertTrue(viewModel.state.value.readOnly)
        assertNull(viewModel.state.value.activeId)
        assertNull(viewModel.state.value.message)
        assertEquals(0, profileRefreshes)
    }

    @Test
    fun `a read-only screen still sends the attempt because the server decides`() {
        load(program("a"))
        membership.markExpired(member)
        val viewModel = viewModel()

        viewModel.activate("a")

        assertEquals(listOf<String?>("a"), repository.activations)
    }

    @Test
    fun `a failed change is reported and the list stays as it was`() {
        load(program("a", active = true), program("b"))
        val viewModel = viewModel()
        repository.delete = DataResult.Failure(FailureReason.NETWORK)

        viewModel.delete("b")
        viewModel.confirm()

        assertEquals(ProgramsMessage.CHANGE_FAILED, viewModel.state.value.message)
        assertEquals(listOf("a", "b"), viewModel.state.value.programs.map { it.id })
        viewModel.dismissMessage()
        assertNull(viewModel.state.value.message)
        assertFalse(viewModel.state.value.busy)
    }
}
