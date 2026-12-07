package com.example.periodwidget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Prediction arithmetic.
 *
 * These tests exist because the whole feature is a claim about dates: "the next
 * period is here", "this one lasted six days". Every assertion pins a concrete
 * date instead of a relative offset, so an off-by-one in the inclusive end-date
 * convention shows up as a failure rather than as a slightly wrong app.
 */
class CycleCalculatorTest {

    private fun p(start: String, end: String? = null, legacyLength: Int = 0) =
        PeriodEntity(startDate = start, endDate = end, length = legacyLength)

    @Test
    fun `empty history falls back to the default cycle`() {
        val stats = CycleCalculator.computeStats(emptyList())
        assertEquals(28, stats.cycleLength)
        assertTrue(stats.usingDefaultCycle)
        assertNull(stats.nextPredicted)
    }

    @Test
    fun `two starts 30 days apart predict the next one 30 days later`() {
        val periods = listOf(p("2024-01-01", "2024-01-05"), p("2024-01-31", "2024-02-04"))
        val stats = CycleCalculator.computeStats(periods, LocalDate.of(2024, 2, 10))
        assertEquals(30, stats.cycleLength)
        assertEquals("2024-03-01", stats.nextPredicted)
    }

    @Test
    fun `a single record cannot produce a cycle, so the default is used`() {
        val periods = listOf(p("2024-01-01", "2024-01-05"))
        val stats = CycleCalculator.computeStats(periods, LocalDate.of(2024, 1, 20))
        assertEquals(28, stats.cycleLength)
        assertEquals(0, stats.cycleSamples)
        assertEquals("2024-01-29", stats.nextPredicted)
    }

    @Test
    fun `implausible long gaps are excluded from the average`() {
        val periods = listOf(
            p("2024-01-01", "2024-01-05"),
            p("2024-01-29", "2024-02-02"),   // 28 days
            p("2024-04-30", "2024-05-04")    // 91 days, a missed record
        )
        val stats = CycleCalculator.computeStats(periods, LocalDate.of(2024, 5, 10))
        assertEquals(28, stats.cycleLength)
        assertEquals(1, stats.cycleSamples)
    }

    @Test
    fun `an ongoing period does not contribute a length`() {
        val periods = listOf(
            PeriodEntity(startDate = "2024-01-01", endDate = "2024-01-06"), // 6 days
            PeriodEntity(startDate = "2024-01-29", endDate = null)          // open
        )
        val stats = CycleCalculator.computeStats(periods, LocalDate.of(2024, 2, 1))
        assertEquals(6, stats.periodLength)
        assertTrue(stats.ongoing)
    }

    @Test
    fun `a completed record derives its length from start and end`() {
        assertEquals(6, p("2024-01-01", "2024-01-06").resolvedLength())
        assertEquals(1, p("2024-01-01", "2024-01-01").resolvedLength())
        assertNull(p("2024-01-01", null).resolvedLength())
    }

    @Test
    fun `recording a new start immediately moves the prediction`() {
        val history = listOf(p("2024-01-01", "2024-01-05"), p("2024-01-29", "2024-02-02"))
        val before = CycleCalculator.computeStats(history, LocalDate.of(2024, 2, 20))
        // 29 Jan + 28 days = 26 Feb (2024 is a leap year, but February is not
        // reached from January by 28 days).
        assertEquals("2024-02-26", before.nextPredicted)

        // The user marks 2024-02-26 as the day it arrived: the forecast must not
        // stay stuck on 26 Feb, it has to follow the new data.
        val updated = history + p("2024-02-26", null)
        val after = CycleCalculator.computeStats(updated, LocalDate.of(2024, 2, 27))
        assertEquals(28, after.cycleLength)
        assertEquals("2024-03-25", after.nextPredicted)
        assertTrue(after.ongoing)
    }

    @Test
    fun `marking the departure feeds the length back into the forecast`() {
        val open = listOf(p("2024-01-01", "2024-01-05"), p("2024-02-01", null))
        val before = CycleCalculator.computeStats(open, LocalDate.of(2024, 2, 3))
        assertEquals(5, before.periodLength) // only the finished record counts

        // Closed after 8 days: the average period now includes it.
        val closed = listOf(p("2024-01-01", "2024-01-05"), p("2024-02-01", "2024-02-08"))
        val after = CycleCalculator.computeStats(closed, LocalDate.of(2024, 2, 9))
        assertEquals(7, after.periodLength) // (5 + 8) / 2, rounded up
        // 1 Jan -> 1 Feb is 31 days, so the next start is 3 Mar (2024 leap year).
        assertEquals(31, after.cycleLength)
        assertEquals("2024-03-03", after.nextPredicted)
        assertFalse(after.ongoing)
    }

    @Test
    fun `recent cycles outweigh older ones`() {
        // Intervals oldest-first: 40 then 24. A plain mean gives 32; weighting the
        // newest one fully and the older one at 0.8 gives 31, so the two methods
        // are distinguishable here by exactly the point being tested.
        val drift = listOf(
            p("2024-01-01", "2024-01-05"),
            p("2024-02-10", "2024-02-14"),   // 01-01 -> 02-10 = 40 days
            p("2024-03-05", "2024-03-09")    // 02-10 -> 03-05 = 24 days
        )
        val stats = CycleCalculator.computeStats(drift, LocalDate.of(2024, 3, 20))
        assertEquals(2, stats.cycleSamples)
        assertEquals(31, stats.cycleLength)
        assertEquals("2024-04-05", stats.nextPredicted)
    }

    @Test
    fun `an overdue forecast reports how late it is`() {
        val periods = listOf(p("2024-01-01", "2024-01-05"), p("2024-01-29", "2024-02-02"))
        val stats = CycleCalculator.computeStats(periods, LocalDate.of(2024, 3, 5))
        assertEquals("2024-02-26", stats.nextPredicted)
        assertEquals(8, stats.overdueDays)
    }

    @Test
    fun `marking a future day as arrived still paints that day`() {
        val today = LocalDate.of(2024, 1, 10)
        val record = PeriodEntity(startDate = "2024-01-15", endDate = null)
        // Tapping a day ahead of today is legal (people pre-log), and the calendar
        // must show the day they picked, not silently nothing.
        assertTrue(record.covers(LocalDate.of(2024, 1, 15), today))
        assertFalse(record.covers(LocalDate.of(2024, 1, 16), today))
        val stats = CycleCalculator.computeStats(listOf(record), today)
        assertTrue(stats.ongoing)
        assertEquals("2024-02-12", stats.nextPredicted) // 15 Jan + 28
    }

    @Test
    fun `an open record longer than any real period is flagged instead of inflating the calendar`() {
        val today = LocalDate.of(2024, 2, 5)
        val stale = listOf(
            PeriodEntity(startDate = "2024-01-01", endDate = "2024-01-05"),
            PeriodEntity(startDate = "2024-01-02", endDate = null) // left open 35 days
        )
        // The open record must stop being painted after the plausible maximum, so
        // one forgotten "it left" cannot turn a whole month red.
        assertFalse(stale[1].covers(today, today))
        assertFalse(stale[1].covers(LocalDate.of(2024, 1, 20), today))
        assertTrue(stale[1].covers(LocalDate.of(2024, 1, 11), today)) // day 10, still plausible

        val stats = CycleCalculator.computeStats(stale, today)
        assertEquals(35, stats.staleOpenDays)
        assertTrue(CycleCalculator.describeToday(stale, stats, today).contains("没标结束"))
    }

    @Test
    fun `a normal open record is not flagged`() {
        val today = LocalDate.of(2024, 1, 31)
        val periods = listOf(PeriodEntity(startDate = "2024-01-29", endDate = null))
        val stats = CycleCalculator.computeStats(periods, today)
        assertEquals(0, stats.staleOpenDays)
        assertTrue(stats.ongoing)
    }

    @Test
    fun `a covered day is a period day and carries today's flag independently`() {
        val periods = listOf(p("2024-01-01", "2024-01-06"))
        val stats = CycleCalculator.computeStats(periods, LocalDate.of(2024, 1, 3))
        val status = CycleCalculator.getDayStatus(
            LocalDate.of(2024, 1, 3), periods, stats, LocalDate.of(2024, 1, 3)
        )
        assertEquals(DayKind.PERIOD, status.kind)
        assertTrue(status.isToday)
    }

    @Test
    fun `an ongoing period paints through today but predicts from the usual length`() {
        val periods = listOf(
            PeriodEntity(startDate = "2024-01-01", endDate = "2024-01-06"),
            PeriodEntity(startDate = "2024-01-29", endDate = null)
        )
        val today = LocalDate.of(2024, 1, 31)
        assertTrue(periods[1].covers(today, today))
        assertFalse(periods[1].covers(today.plusDays(1), today))
        // Length stays at the finished record's 6, not at "3 days so far".
        val stats = CycleCalculator.computeStats(periods, today)
        assertEquals(6, stats.periodLength)
    }

    @Test
    fun `predicted periods repeat forward instead of marking one block only`() {
        val periods = listOf(p("2024-01-01", "2024-01-05"), p("2024-01-29", "2024-02-02"))
        val stats = CycleCalculator.computeStats(periods, LocalDate.of(2024, 2, 20))
        // Next start 26 Feb, length 5 -> 26,27,28,29 Feb + 1 Mar.
        val march = CycleCalculator.generateCalendarMatrix(2024, 3, periods, stats, LocalDate.of(2024, 3, 1))
        val marchDays = march.flatten().filterNotNull()
        assertTrue(marchDays.any { it.kind == DayKind.PREDICTED_PERIOD && it.dayOfMonth == 1 })
        // The following block (25-29 Mar) must show too, so the month is not half empty.
        assertTrue(marchDays.any { it.kind == DayKind.PREDICTED_PERIOD && it.dayOfMonth == 25 })
        // And looking one month ahead still works.
        val april = CycleCalculator.generateCalendarMatrix(2024, 4, periods, stats, LocalDate.of(2024, 3, 1))
        assertTrue(april.flatten().filterNotNull().any { it.kind == DayKind.PREDICTED_PERIOD })
    }

    @Test
    fun `regularity is null until there are at least two intervals`() {
        assertNull(CycleCalculator.regularity(listOf(p("2024-01-01", "2024-01-05"))))
        val stable = listOf(
            p("2024-01-01", "2024-01-05"),
            p("2024-01-29", "2024-02-02"),
            p("2024-02-26", "2024-03-01")
        )
        val value = CycleCalculator.regularity(stable)
        assertTrue(value != null && value < 0.1)
    }
}
