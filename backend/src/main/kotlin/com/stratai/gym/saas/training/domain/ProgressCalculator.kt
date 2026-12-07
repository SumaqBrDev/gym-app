package com.stratai.gym.saas.training.domain

/** What a period of progress says (progress-metrics: No-program and zero-plan states). */
enum class ProgressState { OK, NO_PROGRAM, NO_PLAN }

/**
 * Progress over one period. [percent] is only there when [state] is [ProgressState.OK]; [executed] is reported as it was
 * counted even when it is more than [planned].
 */
data class Progress(val state: ProgressState, val planned: Int, val executed: Int, val percent: Int?, val plannedDays: Int, val attendedDays: Int)

/** Executed against planned for the active program over a period (progress-metrics). Pure: the counts come from the read model. */
object ProgressCalculator {

    /**
     * [exercisesByWeekday] is what the active program schedules: for each ISO weekday that has a program day, how many
     * exercises it holds; null when the member follows no program. The whole period counts, future dates included, and the
     * program is the one active now (assumption A1), whatever it was earlier in the period. [executed] and [attendedDays]
     * are the counts of that same program, attributed by scheduled date.
     */
    fun compute(period: Period, exercisesByWeekday: Map<Int, Int>?, executed: Int, attendedDays: Int): Progress {
        if (exercisesByWeekday == null) return Progress(ProgressState.NO_PROGRAM, planned = 0, executed = 0, percent = null, plannedDays = 0, attendedDays = 0)
        val scheduled = period.dates().mapNotNull { exercisesByWeekday[it.dayOfWeek.value] }.toList()
        val planned = scheduled.sum()
        val percent = if (planned > 0) minOf(MAX_PERCENT, roundHalfUp(executed, planned)) else null
        return Progress(if (percent != null) ProgressState.OK else ProgressState.NO_PLAN, planned, executed, percent, scheduled.size, attendedDays)
    }

    /** `round(part / whole x 100)` to the nearest integer, halves up, in integers so no float can tip a half. */
    private fun roundHalfUp(part: Int, whole: Int): Int = ((part.toLong() * 2 * MAX_PERCENT + whole) / (2L * whole)).toInt()

    private const val MAX_PERCENT = 100
}
