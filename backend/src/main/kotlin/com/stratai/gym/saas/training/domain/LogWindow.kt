package com.stratai.gym.saas.training.domain

import java.time.LocalDate

/**
 * Which scheduled dates a member may still record (workout-tracking: Log date rules): today's, and yesterday's as a
 * make-up. Nothing older and nothing in the future. [today] is the date on the calendar of the member's gym.
 */
object LogWindow {

    /** Whether [scheduledDate] may be logged, un-logged or marked as attended when it is [today] on the gym's calendar. */
    fun allows(scheduledDate: LocalDate, today: LocalDate): Boolean = scheduledDate == today || scheduledDate == today.minusDays(1)

    /** The date a weekday-based schedule uses for [date]: ISO weekday, Monday = 1. */
    fun weekdayOf(date: LocalDate): Int = date.dayOfWeek.value
}
