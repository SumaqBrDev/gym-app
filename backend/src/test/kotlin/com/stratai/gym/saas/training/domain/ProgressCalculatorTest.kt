package com.stratai.gym.saas.training.domain

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** progress-metrics: Planned count, Percentage and cap, No-program and zero-plan states, Attendance metric. */
class ProgressCalculatorTest {

    private val week = PeriodResolver.resolve(PeriodKind.WEEK, LocalDate.parse("2027-03-10"))
    private val march = PeriodResolver.resolve(PeriodKind.MONTH, LocalDate.parse("2027-03-10"))
    private val february = PeriodResolver.resolve(PeriodKind.MONTH, LocalDate.parse("2027-02-15"))

    /** Monday 4 exercises, Wednesday 5, Friday 4. */
    private val threeDays = mapOf(1 to 4, 3 to 5, 5 to 4)

    @Test
    fun `a full week plans every exercise of the schedule`() {
        val result = ProgressCalculator.compute(week, threeDays, executed = 9, attendedDays = 2)
        assertEquals(ProgressState.OK, result.state)
        assertEquals(13, result.planned)
        assertEquals(9, result.executed)
        assertEquals(69, result.percent)
    }

    @Test
    fun `a month with five Mondays plans five times the Monday exercises`() {
        // March 2027 has 5 Mondays, 4 Wednesdays... Mondays: 1, 8, 15, 22, 29.
        val result = ProgressCalculator.compute(march, mapOf(1 to 4), executed = 0, attendedDays = 0)
        assertEquals(20, result.planned)
        assertEquals(0, result.percent)
    }

    @Test
    fun `a month of four weeks plans each weekday four times`() {
        val result = ProgressCalculator.compute(february, threeDays, executed = 26, attendedDays = 0)
        assertEquals(52, result.planned)
        assertEquals(50, result.percent)
    }

    @Test
    fun `over-execution is capped at 100 and the executed count is reported as it is`() {
        val result = ProgressCalculator.compute(week, mapOf(1 to 5, 3 to 5), executed = 12, attendedDays = 2)
        assertEquals(10, result.planned)
        assertEquals(12, result.executed)
        assertEquals(100, result.percent)
    }

    @Test
    fun `a percentage rounds half up`() {
        // 1 of 8 is 12.5, 3 of 8 is 37.5, 1 of 3 is 33.33.
        val eight = mapOf(1 to 8)
        assertEquals(13, ProgressCalculator.compute(week, eight, executed = 1, attendedDays = 0).percent)
        assertEquals(38, ProgressCalculator.compute(week, eight, executed = 3, attendedDays = 0).percent)
        assertEquals(33, ProgressCalculator.compute(week, mapOf(1 to 3), executed = 1, attendedDays = 0).percent)
        assertEquals(67, ProgressCalculator.compute(week, mapOf(1 to 3), executed = 2, attendedDays = 0).percent)
    }

    @Test
    fun `no active program is a state with no percentage`() {
        val result = ProgressCalculator.compute(week, null, executed = 0, attendedDays = 0)
        assertEquals(ProgressState.NO_PROGRAM, result.state)
        assertNull(result.percent)
        assertEquals(0, result.planned)
    }

    @Test
    fun `a program with no scheduled day in the period is a state with no percentage and no division`() {
        // A program whose only day holds no exercise plans nothing, whatever the period.
        val result = ProgressCalculator.compute(week, mapOf(2 to 0), executed = 0, attendedDays = 0)
        assertEquals(ProgressState.NO_PLAN, result.state)
        assertNull(result.percent)
        assertEquals(0, result.planned)
    }

    @Test
    fun `the attendance metric counts the dates of the period whose weekday has a program day`() {
        val result = ProgressCalculator.compute(week, threeDays, executed = 0, attendedDays = 2)
        assertEquals(3, result.plannedDays)
        assertEquals(2, result.attendedDays)
        // March 2027 has five Mondays, five Wednesdays and four Fridays.
        assertEquals(14, ProgressCalculator.compute(march, threeDays, executed = 0, attendedDays = 0).plannedDays)
    }

    @Test
    fun `a day with no exercise still counts as a planned training day`() {
        val result = ProgressCalculator.compute(week, mapOf(1 to 2, 4 to 0), executed = 1, attendedDays = 1)
        assertEquals(2, result.plannedDays)
        assertEquals(2, result.planned)
        assertEquals(50, result.percent)
    }
}
