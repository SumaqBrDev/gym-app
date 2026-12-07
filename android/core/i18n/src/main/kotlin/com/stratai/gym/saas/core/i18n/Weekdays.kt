package com.stratai.gym.saas.core.i18n

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Weekday names in the gym's language. The week is ISO: Monday = 1 through Sunday = 7, whatever the device region. */
object Weekdays {
    /** The ISO weekdays in display order, Monday first. */
    val MONDAY_FIRST: IntRange = 1..7

    /** The capitalised full name of [isoDay]; a value outside 1..7 is clamped instead of throwing. */
    fun name(isoDay: Int, locale: Locale): String =
        DayOfWeek.of(isoDay.coerceIn(MONDAY_FIRST)).getDisplayName(TextStyle.FULL, locale).replaceFirstChar { it.titlecase(locale) }

    fun name(date: LocalDate, locale: Locale): String = name(date.dayOfWeek.value, locale)
}
