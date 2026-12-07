package com.stratai.gym.saas.feature.programs

import com.stratai.gym.saas.core.data.CatalogExercise
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeProgramsRepository
import com.stratai.gym.saas.core.data.MainDispatcherRule
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.ProgramDay
import com.stratai.gym.saas.core.data.ProgramExercise
import com.stratai.gym.saas.core.data.ProgramSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** The builder serving a trainer: it targets an assigned member and may only touch TRAINER programs. */
class BuilderTargetTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeProgramsRepository()
    private val membership = MembershipStatus()
    private val assigned = BuilderTarget("member-9", ProgramSource.TRAINER)
    private val row = CatalogExercise("cat-row", "Row", "back", "barbell")

    // A trainer session has no current member.
    private fun viewModel() = ProgramBuilderViewModel(repository, { null }, membership)

    private fun program(source: ProgramSource) = Program(
        id = "p1", name = "Plan", daysPerWeek = 1, source = source,
        days = listOf(ProgramDay("d1", 2, "Pull", listOf(ProgramExercise("pe1", "Row", false, 3, 10, "cat-row")))),
    )

    private fun filled(): ProgramBuilderViewModel {
        val viewModel = viewModel()
        viewModel.start(null, assigned)
        viewModel.setName("Strength")
        viewModel.addDay(1)
        viewModel.setLabel(1, "Push")
        viewModel.openPicker(1)
        viewModel.pick(row)
        return viewModel
    }

    @Test
    fun `a trainer creates a program for the target member`() {
        val viewModel = filled()
        repository.create = DataResult.Success(program(ProgramSource.TRAINER))

        viewModel.save()

        assertEquals(listOf("create" to "member-9"), repository.calls.filter { it.first == "create" })
        assertEquals(BuilderStatus.CLOSED, viewModel.state.value.status)
    }

    @Test
    fun `the exercise search of a trainer goes out for the target member`() {
        filled()

        assertEquals(listOf("exercises" to "member-9"), repository.calls.filter { it.first == "exercises" })
    }

    @Test
    fun `a trainer edits a trainer program`() {
        repository.get = DataResult.Success(program(ProgramSource.TRAINER))
        val viewModel = viewModel()

        viewModel.start("p1", assigned)

        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)
        assertEquals("Plan", viewModel.state.value.draft.name)
    }

    @Test
    fun `a trainer cannot edit a program the member made`() {
        repository.get = DataResult.Success(program(ProgramSource.SELF))
        val viewModel = viewModel()

        viewModel.start("p1", assigned)

        assertEquals(BuilderStatus.FAILED, viewModel.state.value.status)
    }

    @Test
    fun `the own member can still not edit a trainer program`() {
        repository.get = DataResult.Success(program(ProgramSource.TRAINER))
        val viewModel = ProgramBuilderViewModel(repository, { "me" }, membership)

        viewModel.start("p1")

        assertEquals(BuilderStatus.FAILED, viewModel.state.value.status)
    }

    @Test
    fun `the 20 program cap and a lost answer use the wording for a member`() {
        val viewModel = filled()
        repository.create = DataResult.Failure(FailureReason.TOO_MANY_PROGRAMS)
        viewModel.save()
        assertEquals(BuilderMessage.MEMBER_TOO_MANY_PROGRAMS, viewModel.state.value.message)

        repository.create = DataResult.Failure(FailureReason.NETWORK)
        viewModel.save()
        assertEquals(BuilderMessage.MEMBER_MAYBE_CREATED, viewModel.state.value.message)
    }

    @Test
    fun `a refused write never marks anything for the signed in trainer`() {
        val viewModel = filled()
        repository.create = DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED)

        viewModel.save()

        assertEquals(BuilderMessage.SAVE_FAILED, viewModel.state.value.message)
        assertFalse(viewModel.state.value.readOnly)
    }

    @Test
    fun `a trainer save asks the repository not to track the membership`() {
        val viewModel = filled()
        repository.create = DataResult.Success(program(ProgramSource.TRAINER))

        viewModel.save()

        assertEquals(false, repository.tracking["create"])
    }

    @Test
    fun `a member own save lets the repository track the membership`() {
        val viewModel = ProgramBuilderViewModel(repository, { "me" }, membership)
        viewModel.start(null)
        viewModel.setName("Mine")
        viewModel.addDay(1)
        viewModel.setLabel(1, "Push")
        viewModel.openPicker(1)
        viewModel.pick(row)
        repository.create = DataResult.Success(program(ProgramSource.SELF))

        viewModel.save()

        assertEquals(true, repository.tracking["create"])
    }

    @Test
    fun `reopening for another member never keeps the first draft`() {
        val viewModel = filled()

        viewModel.start(null, BuilderTarget("member-10", ProgramSource.TRAINER))

        assertEquals("", viewModel.state.value.draft.name)
        assertEquals("member-10", viewModel.state.value.target?.memberId)
    }

    @Test
    fun `no target means the member builds their own`() {
        val viewModel = viewModel()

        viewModel.start(null)

        assertNull(viewModel.state.value.target)
    }
}
