package com.stratai.gym.saas.programs.domain

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The shape of a program: its days, their distinct ISO weekdays and the exercises with sets and reps (training-programs: Program structure, Weekly schedule mapping). */
class ProgramDomainTest {
    private val squat = UUID.randomUUID()
    private val press = UUID.randomUUID()

    private fun exercise(exerciseId: UUID = squat, sets: Int? = 3, reps: Int? = 10, id: UUID? = null) = ExerciseDraft(id, exerciseId, sets, reps)

    private fun day(weekday: Int?, vararg exercises: ExerciseDraft, label: String? = "Day") = DayDraft(weekday, label, exercises.toList())

    private fun draft(vararg days: DayDraft, name: String? = "Hypertrophy", daysPerWeek: Int? = days.size) = ProgramDraft(name, daysPerWeek, days.toList())

    private fun rejected(draft: ProgramDraft): String = assertFailsWith<IllegalArgumentException> { draft.validated() }.message.orEmpty()

    @Test
    fun `a valid program keeps its days and exercises and cleans the name and labels`() {
        val valid = draft(day(1, exercise(), label = " Push "), day(3, exercise(press, 4, 8)), name = "  Hypertrophy ").validated()

        assertEquals("Hypertrophy", valid.name)
        assertEquals(listOf(1, 3), valid.days.map { it.weekday })
        assertEquals("Push", valid.days[0].label)
        assertEquals(listOf(4 to 8), valid.days[1].exercises.map { it.sets to it.reps })
    }

    @Test
    fun `sets and reps start at 1, the days per week are 1 to 7 and a program needs a name and an exercise`() {
        assertTrue(rejected(draft(day(1, exercise(sets = 0)))).contains("sets"))
        assertTrue(rejected(draft(day(1, exercise(reps = 0)))).contains("reps"))
        assertTrue(rejected(draft(day(1, exercise(sets = null)))).contains("sets"))
        assertTrue(rejected(draft(day(1, exercise()), daysPerWeek = 8)).contains("daysPerWeek"))
        assertTrue(rejected(draft(day(1, exercise()), name = " ")).contains("name"))
        assertTrue(rejected(draft(day(1))).contains("at least one exercise"))
        assertTrue(rejected(draft(daysPerWeek = 1)).contains("days"))
    }

    @Test
    fun `a program with more than 7 days is refused before any day is looked at`() {
        // Days without a weekday would each fail on their own; the count must be what is reported.
        val tooMany = ProgramDraft("Hypertrophy", 7, List(8) { DayDraft(null, null, null) })
        assertTrue(rejected(tooMany).contains("at most 7 days"))
    }

    @Test
    fun `weekdays are required, between 1 and 7 and distinct, and as many as the days per week`() {
        assertTrue(rejected(draft(day(1, exercise()), day(1, exercise()))).contains("distinct"))
        assertTrue(rejected(draft(day(null, exercise()))).contains("weekday"))
        assertTrue(rejected(draft(day(0, exercise()))).contains("weekday"))
        assertTrue(rejected(draft(day(8, exercise()))).contains("weekday"))
        assertTrue(rejected(draft(day(1, exercise()), day(2, exercise()), day(3, exercise()), day(4, exercise()), daysPerWeek = 3)).contains("daysPerWeek"))
        assertTrue(rejected(draft(day(1, exercise()), day(2, exercise()), daysPerWeek = 3)).contains("daysPerWeek"))
    }

    private fun program(vararg days: DayDraft): Program = Program.create(
        id = UUID.randomUUID(), gymId = GymId(UUID.randomUUID()), memberId = UserId(UUID.randomUUID()), createdBy = null,
        source = ProgramSource.TRAINER, content = draft(*days).validated(),
    )

    @Test
    fun `editing keeps the ids of the days by weekday and of the exercises that name them, and gives new ones to the rest`() {
        val original = program(day(1, exercise(squat)), day(3, exercise(press)))
        val monday = original.days[0]
        val kept = monday.exercises[0]

        val edited = original.withContent(
            draft(day(1, exercise(squat, 5, 5, id = kept.id), exercise(press)), day(5, exercise(press))).validated(),
        )

        assertEquals(monday.id, edited.days[0].id, "same weekday, same day")
        assertEquals(kept.id, edited.days[0].exercises[0].id)
        assertEquals(5, edited.days[0].exercises[0].sets)
        assertNotEquals(kept.id, edited.days[0].exercises[1].id, "a new exercise gets a new id")
        assertTrue(original.days.map { it.id }.none { it == edited.days[1].id }, "a new weekday is a new day")
        assertEquals(original.id, edited.id)
    }

    @Test
    fun `an edit cannot claim an exercise of another day, change what an exercise is, or repeat an id`() {
        val original = program(day(1, exercise(squat)), day(3, exercise(press)))
        val mondayExercise = original.days[0].exercises[0]
        val wednesdayExercise = original.days[1].exercises[0]

        listOf(
            draft(day(1, exercise(squat), exercise(press, id = wednesdayExercise.id)), day(3, exercise())),
            draft(day(1, exercise(press, id = mondayExercise.id)), day(3, exercise())),
            draft(day(1, exercise(squat, id = mondayExercise.id), exercise(squat, id = mondayExercise.id)), day(3, exercise())),
            draft(day(1, exercise(squat, id = UUID.randomUUID())), day(3, exercise())),
        ).forEach { assertFailsWith<IllegalArgumentException> { original.withContent(it.validated()) } }
    }
}
