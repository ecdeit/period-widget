package com.example.periodwidget

import java.time.LocalDate

/**
 * One recorded period.
 *
 * startDate is ISO text rather than an epoch value so the record is stable
 * across timezone changes: a period day is a calendar day, not an instant.
 *
 * [endDate] is null while a period is still running ("这天来了" has been marked
 * but "这天走了" has not). That is a real state, not missing data: a period that
 * started three days ago and is still going must not be predicted as if it had
 * already lasted its usual length. Once the end is marked, [length] is derived
 * from the two dates; for rows written before end dates existed, the old
 * [length] column is the only source and is still honoured.
 */
data class PeriodEntity(
    val id: Long = 0,
    val startDate: String,   // ISO_LOCAL_DATE, e.g. 2024-01-01
    val endDate: String? = null, // ISO_LOCAL_DATE; null = still ongoing
    val length: Int = 0,     // legacy column; used when endDate is null
    val timestamp: Long = System.currentTimeMillis()
) {

    val start: LocalDate? get() = CycleCalculator.parseDate(startDate)

    /** Last day covered, or null when the period is still ongoing. */
    val end: LocalDate? get() = CycleCalculator.parseDate(endDate)

    val isOngoing: Boolean get() = endDate == null

    /**
     * Last day this record covers. An ongoing period covers through today, which
     * is what the calendar has to paint; forecasts use [length] instead so a
     * 1-day-old period does not look like a 2-day-long one.
     */
    fun coveredEnd(today: LocalDate = LocalDate.now()): LocalDate? {
        val s = start ?: return null
        return end ?: if (length in 1..CycleCalculator.MAX_SAFE_LENGTH) {
            s.plusDays((length - 1).toLong())
        } else {
            today.coerceAtLeast(s)
        }
    }

    /**
     * Covers [date]?
     *
     * An ongoing period is capped at the plausible maximum length rather than
     * running to today. Without the cap a single forgotten "it left" turns an
     * entire month red and reports "day 36", which is not a thing — and it is the
     * likeliest way for a record to go stale, since the user has no reason to
     * remember that they never closed it.
     *
     * The start day itself always counts, even if it is in the future: a record
     * whose start the user has just marked must appear as a period day, otherwise
     * the tap looks like it did nothing.
     */
    fun covers(date: LocalDate, today: LocalDate = LocalDate.now()): Boolean {
        val s = start ?: return false
        if (date.isBefore(s)) return false
        val e = end
        if (e != null) return !date.isAfter(e)
        val capped = minOf(today, s.plusDays((CycleCalculator.MAX_PLAUSIBLE_PERIOD - 1).toLong()))
        return !date.isAfter(maxOf(capped, s))
    }

    /**
     * Day index of [date] inside this record (1-based), or null when the date is
     * outside it. Used for "经期中 · 第 N 天".
     */
    fun dayIndex(date: LocalDate, today: LocalDate = LocalDate.now()): Int? {
        val s = start ?: return null
        if (!covers(date, today)) return null
        return (date.toEpochDay() - s.toEpochDay()).toInt() + 1
    }

    /**
     * Length as a number of days, or null when it cannot be known yet (an
     * ongoing period has not produced a length).
     */
    fun resolvedLength(): Int? {
        val s = start ?: return null
        val e = end ?: return null
        return (e.toEpochDay() - s.toEpochDay() + 1).toInt()
    }
}
