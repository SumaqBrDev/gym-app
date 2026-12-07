package com.stratai.gym.saas.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramDraftTest {
    private val peOne = "3f2b8c1e-0000-4000-8000-0000000000e1"

    private fun exercise(key: String, id: String? = null, sets: Int? = 3, reps: Int? = 10) =
        DraftExercise(key = key, id = id, exerciseId = "3f2b8c1e-0000-4000-8000-0000000000f1", name = "Name $key", sets = sets, reps = reps)

    private fun day(weekday: Int, label: String = "Day", vararg exercises: DraftExercise) = DraftDay(weekday, label, exercises.toList())

    private fun valid() = ProgramDraft("Strength", listOf(day(1, "Push", exercise("a")), day(3, "Pull", exercise("b"))))

    @Test
    fun `a complete draft has no errors`() {
        assertTrue(valid().validate().isEmpty())
    }

    @Test
    fun `an empty draft needs a name and a day`() {
        val errors = ProgramDraft("  ", emptyList()).validate()

        assertEquals(DraftError.NAME_REQUIRED, errors[DraftField.Name])
        assertEquals(DraftError.DAYS_REQUIRED, errors[DraftField.Days])
    }

    @Test
    fun `lengths are counted after trimming and the limit is inclusive`() {
        assertNull(ProgramDraft("n".repeat(100), valid().days).validate()[DraftField.Name])
        assertEquals(DraftError.NAME_TOO_LONG, ProgramDraft("n".repeat(101), valid().days).validate()[DraftField.Name])
        assertNull(ProgramDraft(" ".repeat(5) + "n".repeat(100), valid().days).validate()[DraftField.Name])
        val days = listOf(day(1, "l".repeat(51), exercise("a")), day(2, "  ", exercise("b")), day(3, "l".repeat(50), exercise("c")))
        val errors = ProgramDraft("P", days).validate()
        assertEquals(DraftError.LABEL_TOO_LONG, errors[DraftField.Label(1)])
        assertEquals(DraftError.LABEL_REQUIRED, errors[DraftField.Label(2)])
        assertNull(errors[DraftField.Label(3)])
    }

    @Test
    fun `a day needs between one and thirty exercises`() {
        val none = ProgramDraft("P", listOf(day(1, "A")))
        assertEquals(DraftError.EXERCISES_REQUIRED, none.validate()[DraftField.Exercises(1)])
        val thirty = ProgramDraft("P", listOf(DraftDay(1, "A", (1..30).map { exercise("e$it") })))
        assertTrue(thirty.validate().isEmpty())
        val tooMany = ProgramDraft("P", listOf(DraftDay(1, "A", (1..31).map { exercise("e$it") })))
        assertEquals(DraftError.EXERCISES_TOO_MANY, tooMany.validate()[DraftField.Exercises(1)])
    }

    @Test
    fun `sets are one to twenty and reps one to one hundred`() {
        val draft = ProgramDraft(
            "P",
            listOf(day(1, "A", exercise("ok", sets = 20, reps = 100), exercise("zero", sets = 0, reps = 0), exercise("big", sets = 21, reps = 101), exercise("empty", sets = null, reps = null))),
        )

        val errors = draft.validate()

        assertNull(errors[DraftField.Sets("ok")])
        assertNull(errors[DraftField.Reps("ok")])
        for (key in listOf("zero", "big", "empty")) {
            assertEquals(DraftError.SETS_INVALID, errors[DraftField.Sets(key)])
            assertEquals(DraftError.REPS_INVALID, errors[DraftField.Reps(key)])
        }
    }

    @Test
    fun `the request has trimmed text, days by weekday and ids only for exercises the server knows`() {
        val draft = ProgramDraft(
            " Plan ",
            listOf(
                day(5, " Legs ", exercise("n1")),
                day(1, "Push", exercise("k1", id = peOne, sets = 4, reps = 8), exercise("n2")),
            ),
        )

        val request = draft.toRequest()

        assertEquals("Plan", request.name)
        assertEquals(2, request.daysPerWeek)
        assertEquals(listOf(1, 5), request.days.map { it.weekday })
        assertEquals("Legs", request.days[1].label)
        val push = request.days[0].exercises
        assertEquals(peOne, push[0].id.toString())
        assertNull(push[1].id)
        assertEquals(listOf(4, 3), push.map { it.sets })
        assertEquals(listOf(8, 10), push.map { it.reps })
    }

    @Test
    fun `editing a program keeps every id and the order of its exercises`() {
        val program = Program(
            id = "p", name = "Plan", daysPerWeek = 1, source = ProgramSource.SELF, active = false,
            days = listOf(ProgramDay("d1", 2, "Pull", listOf(ProgramExercise("e1", "Row", false, 3, 10, "cat1"), ProgramExercise("e2", null, true, 4, 6, "cat2")))),
        )

        val draft = ProgramDraft.from(program)

        assertEquals("Plan", draft.name)
        assertEquals(listOf("e1", "e2"), draft.days.single().exercises.map { it.id })
        assertEquals(listOf("cat1", "cat2"), draft.days.single().exercises.map { it.exerciseId })
        assertEquals(listOf("e1", "e2"), draft.days.single().exercises.map { it.key })
        assertEquals(listOf(3, 4), draft.days.single().exercises.map { it.sets })
    }

    @Test
    fun `days are added on unused weekdays and removed`() {
        val draft = valid()

        assertEquals(listOf(2, 4, 5, 6, 7), draft.unusedWeekdays())
        val added = draft.addDay(4)
        assertEquals(listOf(1, 3, 4), added.days.map { it.weekday })
        assertEquals(added, added.addDay(4))
        assertEquals(listOf(1, 4), added.removeDay(3).days.map { it.weekday })
    }

    @Test
    fun `exercises are added, removed and reordered inside their day`() {
        val base = ProgramDraft("P", listOf(day(1, "A", exercise("a"), exercise("b"), exercise("c"))))

        assertEquals(listOf("b", "a", "c"), base.moveExercise(1, "a", +1).days.single().exercises.map { it.key })
        assertEquals(listOf("a", "c", "b"), base.moveExercise(1, "b", +1).days.single().exercises.map { it.key })
        assertEquals(base, base.moveExercise(1, "a", -1))
        assertEquals(base, base.moveExercise(1, "c", +1))
        assertEquals(listOf("a", "c"), base.removeExercise(1, "b").days.single().exercises.map { it.key })
        val added = base.addExercise(1, exercise("d"))
        assertEquals(listOf("a", "b", "c", "d"), added.days.single().exercises.map { it.key })
        assertFalse(added.days.single().exercises.last().id != null)
    }

    @Test
    fun `an exercise the member leaves in another day is a new one without id`() {
        val base = ProgramDraft("P", listOf(day(1, "A", exercise("a", id = peOne)), day(2, "B", exercise("b"))))

        val moved = base.removeExercise(1, "a").addExercise(2, exercise("moved", id = null))

        assertNull(moved.toRequest().days[1].exercises.last().id)
    }
}
