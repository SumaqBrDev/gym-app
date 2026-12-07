package com.stratai.gym.saas.training.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/** progress-metrics: Periods. Dates are calendar dates of the gym, so no arithmetic here depends on the length of a day. */
class PeriodResolverTest {

    private fun date(value: String) = LocalDate.parse(value)

    @Test
    fun `a week runs from Monday to Sunday around a Wednesday`() {
        val week = PeriodResolver.resolve(PeriodKind.WEEK, date("2027-03-10"))
        assertEquals(date("2027-03-08") to date("2027-03-14"), week.from to week.to)
    }

    @Test
    fun `a Monday starts its week and a Sunday ends it`() {
        assertEquals(date("2027-03-08"), PeriodResolver.resolve(PeriodKind.WEEK, date("2027-03-08")).from)
        assertEquals(date("2027-03-07"), PeriodResolver.resolve(PeriodKind.WEEK, date("2027-03-07")).to)
        assertEquals(date("2027-03-01"), PeriodResolver.resolve(PeriodKind.WEEK, date("2027-03-07")).from)
    }

    @Test
    fun `a week can cross a month and a year`() {
        val week = PeriodResolver.resolve(PeriodKind.WEEK, date("2026-12-31"))
        assertEquals(date("2026-12-28") to date("2027-01-03"), week.from to week.to)
    }

    @Test
    fun `a month runs from its first to its last day, leap years included`() {
        assertEquals(date("2027-02-01") to date("2027-02-28"), PeriodResolver.resolve(PeriodKind.MONTH, date("2027-02-15")).let { it.from to it.to })
        assertEquals(date("2028-02-29"), PeriodResolver.resolve(PeriodKind.MONTH, date("2028-02-10")).to)
        assertEquals(date("2027-12-31"), PeriodResolver.resolve(PeriodKind.MONTH, date("2027-12-01")).to)
    }

    @Test
    fun `the gym timezone decides the date when the server is already on another one`() {
        val instant = Instant.parse("2027-03-08T02:00:00Z") // Monday 02:00 UTC, still Sunday 23:00 in Sao Paulo
        val saoPaulo = PeriodResolver.resolve(PeriodKind.WEEK, instant, ZoneId.of("America/Sao_Paulo"))
        val utc = PeriodResolver.resolve(PeriodKind.WEEK, instant, ZoneId.of("UTC"))
        assertEquals(date("2027-03-01") to date("2027-03-07"), saoPaulo.from to saoPaulo.to)
        assertEquals(date("2027-03-08") to date("2027-03-14"), utc.from to utc.to)
    }

    @Test
    fun `the month follows the gym timezone at midnight too`() {
        val instant = Instant.parse("2027-03-01T01:00:00Z") // 2027-02-28 22:00 in Sao Paulo
        assertEquals(date("2027-02-01"), PeriodResolver.resolve(PeriodKind.MONTH, instant, ZoneId.of("America/Sao_Paulo")).from)
        assertEquals(date("2027-03-01"), PeriodResolver.resolve(PeriodKind.MONTH, instant, ZoneId.of("UTC")).from)
    }

    @Test
    fun `a week that has a daylight saving change keeps seven calendar days`() {
        // New York springs forward on Sunday 2027-03-14 (a 23 hour day); Madrid falls back on Sunday 2027-10-31 (25 hours).
        val spring = PeriodResolver.resolve(PeriodKind.WEEK, Instant.parse("2027-03-14T12:00:00Z"), ZoneId.of("America/New_York"))
        val autumn = PeriodResolver.resolve(PeriodKind.WEEK, Instant.parse("2027-10-31T00:30:00Z"), ZoneId.of("Europe/Madrid"))
        assertEquals(date("2027-03-08") to date("2027-03-14"), spring.from to spring.to)
        assertEquals(7, spring.dates().count())
        assertEquals(date("2027-10-25") to date("2027-10-31"), autumn.from to autumn.to)
        assertEquals(7, autumn.dates().count())
    }

    @Test
    fun `an instant just after the end of a Sunday in the gym belongs to the next week`() {
        val period = PeriodResolver.resolve(PeriodKind.WEEK, Instant.parse("2027-03-08T03:00:00Z"), ZoneId.of("America/Sao_Paulo")) // Monday 00:00 there
        assertEquals(date("2027-03-08"), period.from)
    }
}
