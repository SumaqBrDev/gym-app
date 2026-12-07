package com.stratai.gym.saas.training.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** The two periods progress is measured over (progress-metrics: Periods). */
enum class PeriodKind { WEEK, MONTH }

/** A period on the calendar of a gym, both ends included. */
data class Period(val kind: PeriodKind, val from: LocalDate, val to: LocalDate) {
    /** Every date of the period, in order. */
    fun dates(): Sequence<LocalDate> = generateSequence(from) { day -> day.plusDays(1).takeIf { it <= to } }
}

/**
 * Resolves the week (Monday to Sunday) or calendar month a date belongs to. It works on calendar dates only, so a day
 * that is 23 or 25 hours long cannot move a boundary; the one place a timezone matters is turning an instant into the
 * date it is in the gym.
 */
object PeriodResolver {

    fun resolve(kind: PeriodKind, date: LocalDate): Period = when (kind) {
        PeriodKind.WEEK -> Period(kind, date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), date.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)))
        PeriodKind.MONTH -> Period(kind, date.with(TemporalAdjusters.firstDayOfMonth()), date.with(TemporalAdjusters.lastDayOfMonth()))
    }

    /** The period that contains [instant] on the calendar of [zone], never of the server or the client. */
    fun resolve(kind: PeriodKind, instant: Instant, zone: ZoneId): Period = resolve(kind, instant.atZone(zone).toLocalDate())
}
