package com.stratai.gym.saas.feature.programs

import com.stratai.gym.saas.core.data.CatalogExercise
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.DraftError
import com.stratai.gym.saas.core.data.DraftField
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeProgramsRepository
import com.stratai.gym.saas.core.data.MainDispatcherRule
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.ProgramDay
import com.stratai.gym.saas.core.data.ProgramDraft
import com.stratai.gym.saas.core.data.ProgramExercise
import com.stratai.gym.saas.core.data.ProgramSource
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProgramBuilderViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeProgramsRepository()
    private val membership = MembershipStatus()
    private val member = "m-1"
    private val row = CatalogExercise("cat-row", "Row", "back", "barbell")
    private val squat = CatalogExercise("cat-squat", "Squat", "quadriceps", "barbell")

    private var current: String? = member

    private fun viewModel() = ProgramBuilderViewModel(repository, { current }, membership)

    private fun existing(source: ProgramSource = ProgramSource.SELF) = Program(
        id = "p1", name = "Plan", daysPerWeek = 1, source = source,
        days = listOf(ProgramDay("d1", 2, "Pull", listOf(ProgramExercise("pe1", "Row", false, 3, 10, "cat-row"), ProgramExercise("pe2", "Curl", false, 4, 8, "cat-curl")))),
    )

    /** A builder in create mode with a valid draft: Monday "Push" with one exercise. */
    private fun filled(): ProgramBuilderViewModel {
        val viewModel = viewModel()
        viewModel.start(null)
        viewModel.setName("Strength")
        viewModel.addDay(1)
        viewModel.setLabel(1, "Push")
        viewModel.openPicker(1)
        viewModel.pick(row)
        return viewModel
    }

    @Test
    fun `a new program starts empty and clean`() {
        val viewModel = viewModel()

        viewModel.start(null)

        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)
        assertFalse(viewModel.state.value.dirty)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7), viewModel.state.value.draft.unusedWeekdays())
    }

    @Test
    fun `saving a valid draft creates the program and closes the builder`() {
        val viewModel = filled()
        repository.create = DataResult.Success(existing())

        viewModel.save()

        assertEquals(1, repository.created.size)
        assertEquals("Strength", repository.created.single().name)
        assertEquals("cat-row", repository.created.single().days.single().exercises.single().exerciseId)
        assertNull(repository.created.single().days.single().exercises.single().id)
        assertEquals(BuilderStatus.CLOSED, viewModel.state.value.status)
    }

    @Test
    fun `an invalid draft is not sent and shows its errors next to the fields`() {
        val viewModel = viewModel()
        viewModel.start(null)
        viewModel.addDay(3)
        assertTrue(viewModel.state.value.errors.isEmpty())

        viewModel.save()

        assertTrue(repository.created.isEmpty())
        val errors = viewModel.state.value.errors
        assertEquals(DraftError.NAME_REQUIRED, errors[DraftField.Name])
        assertEquals(DraftError.LABEL_REQUIRED, errors[DraftField.Label(3)])
        assertEquals(DraftError.EXERCISES_REQUIRED, errors[DraftField.Exercises(3)])
        viewModel.setName("Plan")
        assertNull(viewModel.state.value.errors[DraftField.Name])
    }

    @Test
    fun `sets and reps come from typed text and bad text is an error not a crash`() {
        val viewModel = filled()
        val key = viewModel.state.value.draft.days.single().exercises.single().key

        viewModel.setSets(1, key, "4")
        viewModel.setReps(1, key, "")
        viewModel.save()

        assertEquals(4, viewModel.state.value.draft.days.single().exercises.single().sets)
        assertNull(viewModel.state.value.draft.days.single().exercises.single().reps)
        assertEquals(DraftError.REPS_INVALID, viewModel.state.value.errors[DraftField.Reps(key)])
        assertTrue(repository.created.isEmpty())
        viewModel.setSets(1, key, "99999999999")
        assertEquals(DraftError.SETS_INVALID, viewModel.state.value.errors[DraftField.Sets(key)])
    }

    @Test
    fun `the cap of programs is reported and the draft is kept`() {
        val viewModel = filled()
        repository.create = DataResult.Failure(FailureReason.TOO_MANY_PROGRAMS)

        viewModel.save()

        assertEquals(BuilderMessage.TOO_MANY_PROGRAMS, viewModel.state.value.message)
        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)
        assertTrue(viewModel.state.value.dirty)
        assertFalse(viewModel.state.value.saving)
    }

    @Test
    fun `a network failure on create warns that it may exist and the member can try again`() {
        val viewModel = filled()
        repository.create = DataResult.Failure(FailureReason.NETWORK)

        viewModel.save()

        assertEquals(BuilderMessage.MAYBE_CREATED, viewModel.state.value.message)
        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)
        repository.create = DataResult.Failure(FailureReason.SERVER)
        viewModel.dismissMessage()
        viewModel.save()
        assertEquals(2, repository.created.size)
        assertEquals(BuilderMessage.MAYBE_CREATED, viewModel.state.value.message)
    }

    @Test
    fun `a failed edit is a plain failure because replacing twice is harmless`() {
        repository.get = DataResult.Success(existing())
        val viewModel = viewModel()
        viewModel.start("p1")
        viewModel.setName("Other")
        repository.replace = DataResult.Failure(FailureReason.NETWORK)

        viewModel.save()

        assertEquals(BuilderMessage.SAVE_FAILED, viewModel.state.value.message)
    }

    @Test
    fun `an expired membership keeps the draft and shows the banner`() {
        val viewModel = filled()
        repository.create = DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED)
        // The repository marks the flag on a refused member write (RetrofitProgramsRepository, tested there).
        membership.markExpired(member)

        viewModel.save()

        assertTrue(viewModel.state.value.readOnly)
        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)
        assertTrue(viewModel.state.value.dirty)
        assertNull(viewModel.state.value.message)
    }

    @Test
    fun `editing keeps the ids of untouched exercises and drops the removed one`() {
        repository.get = DataResult.Success(existing())
        val viewModel = viewModel()
        viewModel.start("p1")
        repository.replace = DataResult.Success(existing())

        viewModel.setSets(2, "pe1", "5")
        viewModel.removeExercise(2, "pe2")
        viewModel.save()

        val (id, draft) = repository.replaced.single()
        assertEquals("p1", id)
        val exercises = draft.days.single().exercises
        assertEquals(listOf("pe1"), exercises.map { it.id })
        assertEquals(5, exercises.single().sets)
        assertEquals(BuilderStatus.CLOSED, viewModel.state.value.status)
    }

    @Test
    fun `moving an exercise to another day is a removal plus a new row without id`() {
        val program = existing().let { it.copy(days = it.days + ProgramDay("d2", 4, "Legs", listOf(ProgramExercise("pe3", "Squat", false, 5, 5, "cat-squat")))) }
        repository.get = DataResult.Success(program)
        val viewModel = viewModel()
        viewModel.start("p1")

        viewModel.removeExercise(2, "pe1")
        viewModel.openPicker(4)
        viewModel.pick(row)

        val draft = viewModel.state.value.draft
        assertEquals(listOf("pe3", null), draft.days.single { it.weekday == 4 }.exercises.map { it.id })
    }

    @Test
    fun `a program a trainer made cannot be edited`() {
        repository.get = DataResult.Success(existing(ProgramSource.TRAINER))
        val viewModel = viewModel()

        viewModel.start("p1")

        assertEquals(BuilderStatus.FAILED, viewModel.state.value.status)
    }

    @Test
    fun `a failed load can be retried`() {
        repository.get = DataResult.Failure(FailureReason.NETWORK)
        val viewModel = viewModel()
        viewModel.start("p1")
        assertEquals(BuilderStatus.FAILED, viewModel.state.value.status)

        repository.get = DataResult.Success(existing())
        viewModel.retry()

        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)
        assertEquals("Plan", viewModel.state.value.draft.name)
    }

    @Test
    fun `starting again with the same program keeps the draft the member is working on`() {
        repository.get = DataResult.Success(existing())
        val viewModel = viewModel()
        viewModel.start("p1")
        viewModel.setName("Changed")

        viewModel.start("p1")

        assertEquals("Changed", viewModel.state.value.draft.name)
    }

    @Test
    fun `back leaves at once when nothing changed`() {
        val viewModel = viewModel()
        viewModel.start(null)

        viewModel.back()

        assertEquals(BuilderStatus.CLOSED, viewModel.state.value.status)
    }

    @Test
    fun `back with changes asks first and the member can stay or discard`() {
        val viewModel = filled()

        viewModel.back()
        assertTrue(viewModel.state.value.confirmDiscard)
        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)

        viewModel.keepEditing()
        assertFalse(viewModel.state.value.confirmDiscard)

        viewModel.back()
        viewModel.discard()
        assertEquals(BuilderStatus.CLOSED, viewModel.state.value.status)
    }

    @Test
    fun `changes that are undone are not unsaved changes`() {
        val viewModel = viewModel()
        viewModel.start(null)

        viewModel.addDay(2)
        assertTrue(viewModel.state.value.dirty)
        viewModel.removeDay(2)

        assertFalse(viewModel.state.value.dirty)
    }

    @Test
    fun `a load that finishes after the member left and reset does not bring the old program back`() {
        repository.get = DataResult.Success(existing())
        val gate = CompletableDeferred<Unit>()
        repository.getGate = gate
        val viewModel = viewModel()
        viewModel.start("p1")
        assertEquals(BuilderStatus.LOADING, viewModel.state.value.status)

        viewModel.back()
        viewModel.reset()
        gate.complete(Unit)

        assertEquals(BuilderStatus.IDLE, viewModel.state.value.status)
        assertNull(viewModel.state.value.programId)
        viewModel.start(null)
        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)
        assertNull(viewModel.state.value.programId)
        assertEquals(ProgramDraft.Empty, viewModel.state.value.draft)
    }

    @Test
    fun `a new program started while another one is loading never carries its ids`() {
        repository.get = DataResult.Success(existing())
        val gate = CompletableDeferred<Unit>()
        repository.getGate = gate
        val viewModel = viewModel()
        viewModel.start("p1")

        viewModel.start(null)
        gate.complete(Unit)

        assertNull(viewModel.state.value.programId)
        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)
        assertEquals(ProgramDraft.Empty, viewModel.state.value.draft)
        assertFalse(viewModel.state.value.dirty)
    }

    @Test
    fun `starting a new program after editing one begins an empty draft without ids`() {
        repository.get = DataResult.Success(existing())
        val viewModel = viewModel()
        viewModel.start("p1")

        viewModel.start(null)

        assertNull(viewModel.state.value.programId)
        assertEquals(ProgramDraft.Empty, viewModel.state.value.draft)
    }

    @Test
    fun `the builder stays open across a tab switch with its draft and closes only after reset`() {
        val viewModel = filled()

        assertTrue(viewModel.state.value.building)
        assertTrue(viewModel.state.value.dirty)
        viewModel.back()
        assertTrue(viewModel.state.value.confirmDiscard)
        viewModel.discard()
        assertTrue(viewModel.state.value.building)
        viewModel.reset()
        assertFalse(viewModel.state.value.building)
    }

    @Test
    fun `a closed builder starts fresh the next time`() {
        val viewModel = filled()
        viewModel.back()
        viewModel.discard()

        viewModel.start(null)

        assertEquals(BuilderStatus.EDITING, viewModel.state.value.status)
        assertEquals("", viewModel.state.value.draft.name)
    }

    @Test
    fun `resetting after the screen left forgets the draft and the closed state`() {
        val viewModel = filled()
        viewModel.back()
        viewModel.discard()

        viewModel.reset()

        assertEquals(BuilderStatus.IDLE, viewModel.state.value.status)
        assertEquals("", viewModel.state.value.draft.name)
    }

    @Test
    fun `the picker searches after the typing pauses and only for the last text`() {
        repository.catalog = DataResult.Success(listOf(row, squat))
        val viewModel = viewModel()
        viewModel.start(null)
        viewModel.addDay(1)
        viewModel.openPicker(1)
        assertEquals(listOf(""), repository.searches)

        viewModel.search("s")
        viewModel.search("sq")
        main.scheduler.advanceTimeBy(100)
        viewModel.search("squ")
        main.scheduler.advanceTimeBy(299)
        assertEquals(listOf(""), repository.searches)
        main.scheduler.advanceTimeBy(2)
        main.scheduler.runCurrent()

        assertEquals(listOf("", "squ"), repository.searches)
        assertEquals("squ", viewModel.state.value.picker?.query)
    }

    @Test
    fun `the picker keeps the previous results while the next ones load`() {
        repository.catalog = DataResult.Success(listOf(row))
        val viewModel = viewModel()
        viewModel.start(null)
        viewModel.addDay(1)
        viewModel.openPicker(1)
        val gate = CompletableDeferred<Unit>()
        repository.searchGate = gate
        repository.catalog = DataResult.Success(listOf(squat))

        viewModel.search("sq")
        main.scheduler.advanceTimeBy(301)
        main.scheduler.runCurrent()

        assertTrue(viewModel.state.value.picker!!.loading)
        assertEquals(listOf(row), viewModel.state.value.picker!!.results)
        gate.complete(Unit)
        assertFalse(viewModel.state.value.picker!!.loading)
        assertEquals(listOf(squat), viewModel.state.value.picker!!.results)
    }

    @Test
    fun `a failed search keeps the old results and can be retried`() {
        repository.catalog = DataResult.Success(listOf(row))
        val viewModel = viewModel()
        viewModel.start(null)
        viewModel.addDay(1)
        viewModel.openPicker(1)
        repository.catalog = DataResult.Failure(FailureReason.NETWORK)

        viewModel.retrySearch()

        assertTrue(viewModel.state.value.picker!!.failed)
        assertEquals(listOf(row), viewModel.state.value.picker!!.results)
    }

    @Test
    fun `a search without a signed-in member stops loading and offers a retry`() {
        val viewModel = viewModel()
        viewModel.start(null)
        viewModel.addDay(1)
        current = null

        viewModel.openPicker(1)

        assertFalse(viewModel.state.value.picker!!.loading)
        assertTrue(viewModel.state.value.picker!!.failed)
        viewModel.search("sq")
        main.scheduler.advanceTimeBy(301)
        main.scheduler.runCurrent()
        assertFalse(viewModel.state.value.picker!!.loading)
    }

    @Test
    fun `results that arrived before a keystroke are kept by it`() {
        repository.catalog = DataResult.Success(listOf(row))
        val viewModel = viewModel()
        viewModel.start(null)
        viewModel.addDay(1)
        viewModel.openPicker(1)
        viewModel.search("s")
        main.scheduler.advanceTimeBy(301)
        main.scheduler.runCurrent()
        assertEquals(listOf(row), viewModel.state.value.picker!!.results)

        viewModel.search("sq")

        assertEquals("sq", viewModel.state.value.picker!!.query)
        assertEquals(listOf(row), viewModel.state.value.picker!!.results)
        assertTrue(viewModel.state.value.picker!!.loading)
    }

    @Test
    fun `picking adds the exercise to the day of the picker with default sets and reps and closes it`() {
        val viewModel = viewModel()
        viewModel.start(null)
        viewModel.addDay(5)
        viewModel.openPicker(5)

        viewModel.pick(squat)

        val added = viewModel.state.value.draft.days.single().exercises.single()
        assertEquals("cat-squat", added.exerciseId)
        assertEquals("Squat", added.name)
        assertEquals(3 to 10, added.sets to added.reps)
        assertNull(added.id)
        assertNull(viewModel.state.value.picker)
    }

    @Test
    fun `two picks of the same exercise are two rows`() {
        val viewModel = viewModel()
        viewModel.start(null)
        viewModel.addDay(1)
        viewModel.openPicker(1)
        viewModel.pick(row)
        viewModel.openPicker(1)
        viewModel.pick(row)

        val keys = viewModel.state.value.draft.days.single().exercises.map { it.key }

        assertEquals(2, keys.toSet().size)
    }

    @Test
    fun `reordering moves an exercise up or down inside its day`() {
        val viewModel = filled()
        viewModel.openPicker(1)
        viewModel.pick(squat)
        val (first, second) = viewModel.state.value.draft.days.single().exercises.map { it.key }

        viewModel.moveExercise(1, first, +1)
        assertEquals(listOf(second, first), viewModel.state.value.draft.days.single().exercises.map { it.key })
        viewModel.moveExercise(1, first, +1)
        assertEquals(listOf(second, first), viewModel.state.value.draft.days.single().exercises.map { it.key })
        viewModel.moveExercise(1, first, -1)
        assertEquals(listOf(first, second), viewModel.state.value.draft.days.single().exercises.map { it.key })
    }

    @Test
    fun `a second save while one is in flight is ignored`() {
        val viewModel = filled()
        val gate = CompletableDeferred<Unit>()
        repository.createGate = gate
        repository.create = DataResult.Success(existing())

        viewModel.save()
        viewModel.save()

        assertTrue(viewModel.state.value.saving)
        assertEquals(1, repository.created.size)
        gate.complete(Unit)
        assertEquals(BuilderStatus.CLOSED, viewModel.state.value.status)
    }
}
