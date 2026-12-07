package com.stratai.gym.saas.core.i18n

import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class WeekdaysTest {
    @Test
    fun `the ISO weekday is named in the given language, Monday first`() {
        assertEquals("Monday", Weekdays.name(1, Locale.forLanguageTag("en")))
        assertEquals("lunes", Weekdays.name(1, Locale.forLanguageTag("es")).lowercase())
        assertEquals("domingo", Weekdays.name(7, Locale.forLanguageTag("pt-BR")).lowercase())
    }

    @Test
    fun `a date is named by its own weekday`() {
        assertEquals("Friday", Weekdays.name(LocalDate.of(2026, 12, 4), Locale.forLanguageTag("en")))
    }

    @Test
    fun `an out of range weekday is clamped into the week instead of crashing`() {
        assertEquals("Monday", Weekdays.name(0, Locale.forLanguageTag("en")))
        assertEquals("Sunday", Weekdays.name(9, Locale.forLanguageTag("en")))
    }
}
