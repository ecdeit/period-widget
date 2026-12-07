package com.example.periodwidget

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class CycleStats(
    val cycleLength: Int = 28,
    val periodLength: Int = 5,
    val lastPeriodStart: String? = null,      // ISO date
    val nextPredicted: String? = null,        // ISO date
    val ovulationDay: String? = null,         // ISO date
    val fertileWindowStart: String? = null,   // ISO date
    val fertileWindowEnd: String? = null,     // ISO date
    /** How many usable cycles went into [cycleLength]; 0 means the default. */
    val cycleSamples: Int = 0,
    /** True while the newest record has no end date yet. */
    val ongoing: Boolean = false,
    /** Days by which [nextPredicted] is already in the past; 0 when on time. */
    val overdueDays: Int = 0,
    /**
     * Set when the newest record is still open and already longer than any
     * plausible period. The user almost certainly forgot to mark the end, and the
     * forecast cannot be trusted until they do.
     */
    val staleOpenDays: Int = 0
) {
    /** True when the forecast comes from the default, not from the user's data. */
    val usingDefaultCycle: Boolean get() = cycleSamples == 0
}

/**
 * What kind of day a calendar cell is.
 *
 * "Today" is deliberately not a kind: a day can be today *and* a period day, so
 * today is a flag on [DayStatus] that draws a ring around whatever fill applies.
 * The same applies to past/future, which carried no visual meaning.
 */
enum class DayKind { PERIOD, PREDICTED_PERIOD, OVULATION, FERTILE, ORDINARY }

data class DayStatus(
    val date: String,
    val kind: DayKind,
    val isToday: Boolean,
    val dayOfMonth: Int
)

object CycleCalculator {

    const val DEFAULT_CYCLE = 28
    const val DEFAULT_PERIOD = 5
    private const val OVULATION_OFFSET = 14
    private const val FERTILE_START_OFFSET = 5
    private const val FERTILE_END_OFFSET = 1
    const val MIN_PLAUSIBLE_CYCLE = 21
    const val MAX_PLAUSIBLE_CYCLE = 45
    const val MIN_PLAUSIBLE_PERIOD = 2
    const val MAX_PLAUSIBLE_PERIOD = 10

    /** Upper bound used when an ongoing record has no length to fall back on. */
    const val MAX_SAFE_LENGTH = 10

    /** How many upcoming cycles the calendar is allowed to annotate. */
    private const val FORECAST_SPAN = 12

    /** Weight ratio between consecutive cycles when averaging, newest first. */
    private const val RECENCY_DECAY = 0.8

    /** How many recent lengths may feed the average period. */
    private const val LENGTH_WINDOW = 8

    private val formatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun parseDate(str: String?): LocalDate? =
        try {
            str?.let { LocalDate.parse(it, formatter) }
        } catch (e: Exception) {
            null
        }

    fun formatDate(date: LocalDate?): String? = date?.format(formatter)

    fun daysBetween(a: LocalDate?, b: LocalDate?): Int {
        if (a == null || b == null) return 0
        return abs(ChronoUnit.DAYS.between(a, b)).toInt()
    }

    /**
     * Build the forecast.
     *
     * Two things here differ from a plain average:
     *
     * 1. Only *complete* records contribute a length, and only intervals between
     *    consecutive *starts* contribute a cycle. An ongoing period therefore
     *    cannot skew the average length with a half-finished number.
     * 2. Recent cycles outweigh older ones. Bodies drift, and a cycle from two
     *    years ago should not have the same vote as last month's. The weight is
     *    a geometric series with ratio [RECENCY_DECAY], so the newest cycle has
     *    roughly four times the say of one six cycles back.
     */
    fun computeStats(periods: List<PeriodEntity>, today: LocalDate = LocalDate.now()): CycleStats {
        if (periods.isEmpty()) return CycleStats()

        val sorted = periods
            .filter { parseDate(it.startDate) != null }
            .sortedBy { parseDate(it.startDate)!! }
        if (sorted.isEmpty()) return CycleStats()

        val lastStart = parseDate(sorted.last().startDate)!!

        // Intervals between consecutive starts, oldest first.
        val cycleLengths = ArrayList<Int>()
        for (i in 1 until sorted.size) {
            val prev = parseDate(sorted[i - 1].startDate) ?: continue
            val curr = parseDate(sorted[i].startDate) ?: continue
            val diff = daysBetween(prev, curr)
            if (diff in MIN_PLAUSIBLE_CYCLE..MAX_PLAUSIBLE_CYCLE) cycleLengths.add(diff)
        }

        // Lengths from finished records only.
        val periodLengths = ArrayList<Int>()
        for (p in sorted) {
            val len = p.resolvedLength() ?: continue
            if (len in MIN_PLAUSIBLE_PERIOD..MAX_PLAUSIBLE_PERIOD) periodLengths.add(len)
        }

        val avgCycle = weightedAverage(cycleLengths) ?: DEFAULT_CYCLE
        val avgPeriod = if (periodLengths.isNotEmpty()) {
            periodLengths.takeLast(LENGTH_WINDOW).average().roundToInt()
        } else DEFAULT_PERIOD

        val nextStart = lastStart.plusDays(avgCycle.toLong())
        val overdue = if (nextStart.isBefore(today)) {
            ChronoUnit.DAYS.between(nextStart, today).toInt()
        } else 0

        val ovulation = lastStart.plusDays((avgCycle - OVULATION_OFFSET).toLong())

        // A record left open far past the plausible maximum is a data problem, not
        // a long period. Surfacing it lets the UI ask for the missing end date
        // instead of quietly predicting nonsense from it.
        val newest = sorted.last()
        val staleOpen = if (newest.isOngoing) {
            val elapsed = ChronoUnit.DAYS.between(lastStart, today).toInt() + 1
            if (elapsed > MAX_PLAUSIBLE_PERIOD) elapsed else 0
        } else 0

        return CycleStats(
            cycleLength = avgCycle,
            periodLength = avgPeriod,
            lastPeriodStart = formatDate(lastStart),
            nextPredicted = formatDate(nextStart),
            ovulationDay = formatDate(ovulation),
            fertileWindowStart = formatDate(ovulation.minusDays(FERTILE_START_OFFSET.toLong())),
            fertileWindowEnd = formatDate(ovulation.plusDays(FERTILE_END_OFFSET.toLong())),
            cycleSamples = cycleLengths.size,
            ongoing = newest.isOngoing,
            overdueDays = overdue,
            staleOpenDays = staleOpen
        )
    }

    /**
     * Mean with recency weights: the newest value gets weight 1, the one before
     * it [RECENCY_DECAY], and so on. Falls back to null for an empty list.
     */
    private fun weightedAverage(values: List<Int>): Int? {
        if (values.isEmpty()) return null
        if (values.size == 1) return values[0]
        var weight = 1.0
        var sum = 0.0
        var totalWeight = 0.0
        for (i in values.indices.reversed()) {
            sum += values[i] * weight
            totalWeight += weight
            weight *= RECENCY_DECAY
        }
        return (sum / totalWeight).roundToInt()
    }

    /** The recorded period covering [date], if any. */
    private fun coveringPeriod(
        date: LocalDate,
        periods: List<PeriodEntity>,
        today: LocalDate
    ): PeriodEntity? = periods.firstOrNull { it.covers(date, today) }

    /** Forecast start dates, oldest first, spanning enough cycles to fill a calendar. */
    fun predictedStarts(stats: CycleStats): List<LocalDate> {
        val base = parseDate(stats.nextPredicted) ?: return emptyList()
        return (0 until FORECAST_SPAN).map { base.plusDays(stats.cycleLength.toLong() * it) }
    }

    private fun isPredictedPeriodDay(date: LocalDate, stats: CycleStats): Boolean {
        val lastDay = (stats.periodLength - 1).toLong()
        return predictedStarts(stats).any { start ->
            !date.isBefore(start) && !date.isAfter(start.plusDays(lastDay))
        }
    }

    /**
     * Classify one day.
     *
     * Every recorded period is checked, not just the most recent one, so earlier
     * months show their real period days. Precedence follows what the day means
     * clinically: a recorded period outranks everything, then the single
     * ovulation day, then the fertile window, then the predicted period.
     *
     * The fertile/ovulation marks are only drawn from the *current* cycle: past
     * ones are history, and stamping last year's ovulation onto the calendar
     * every 28 days would be invention rather than prediction.
     */
    private fun classify(
        date: LocalDate,
        periods: List<PeriodEntity>,
        stats: CycleStats,
        today: LocalDate
    ): DayKind {
        if (coveringPeriod(date, periods, today) != null) return DayKind.PERIOD

        val ovulation = parseDate(stats.ovulationDay)
        if (ovulation != null && date == ovulation) return DayKind.OVULATION

        val fertileStart = parseDate(stats.fertileWindowStart)
        val fertileEnd = parseDate(stats.fertileWindowEnd)
        if (fertileStart != null && fertileEnd != null &&
            !date.isBefore(fertileStart) && !date.isAfter(fertileEnd)
        ) {
            return DayKind.FERTILE
        }

        if (isPredictedPeriodDay(date, stats)) return DayKind.PREDICTED_PERIOD

        return DayKind.ORDINARY
    }

    fun getDayStatus(
        date: LocalDate,
        periods: List<PeriodEntity>,
        stats: CycleStats,
        today: LocalDate = LocalDate.now()
    ): DayStatus =
        DayStatus(
            date = formatDate(date)!!,
            kind = classify(date, periods, stats, today),
            isToday = date == today,
            dayOfMonth = date.dayOfMonth
        )

    fun generateCalendarMatrix(
        year: Int,
        month: Int,
        periods: List<PeriodEntity>,
        stats: CycleStats,
        today: LocalDate = LocalDate.now()
    ): List<List<DayStatus?>> {
        val firstDay = LocalDate.of(year, month, 1)
        val daysInMonth = firstDay.lengthOfMonth()
        val startOffset = firstDay.dayOfWeek.value % 7  // 0 = Sunday

        val matrix = mutableListOf<List<DayStatus?>>()
        var week = mutableListOf<DayStatus?>()

        repeat(startOffset) { week.add(null) }

        for (day in 1..daysInMonth) {
            week.add(getDayStatus(LocalDate.of(year, month, day), periods, stats, today))
            if (week.size == 7) {
                matrix.add(week)
                week = mutableListOf()
            }
        }
        if (week.isNotEmpty()) {
            while (week.size < 7) week.add(null)
            matrix.add(week)
        }
        return matrix
    }

    /**
     * Short form of [describeToday], for the 2x1 widget.
     *
     * A home-screen cell is about 110dp wide: at 14sp that fits roughly eight CJK
     * characters next to the icon and the date, so the full sentence is truncated
     * into "距下次经期 3…". The long form is fine in the app, so it stays; this is
     * only the compressed rendering.
     */
    fun describeTodayCompact(
        periods: List<PeriodEntity>,
        stats: CycleStats,
        today: LocalDate = LocalDate.now()
    ): String {
        return when (classify(today, periods, stats, today)) {
            DayKind.PERIOD -> {
                val record = coveringPeriod(today, periods, today)
                val idx = record?.dayIndex(today, today)
                if (idx != null) "经期第 $idx 天" else "经期中"
            }
            DayKind.OVULATION -> "排卵日"
            DayKind.FERTILE -> {
                val ovulation = parseDate(stats.ovulationDay)
                val left = ovulation?.let { daysBetween(today, it) } ?: 0
                if (left > 0) "易孕 剩 $left 天" else "易孕期"
            }
            DayKind.PREDICTED_PERIOD -> "预计经期"
            DayKind.ORDINARY -> {
                val next = parseDate(stats.nextPredicted)
                when {
                    stats.staleOpenDays > 0 -> "忘了标结束"
                    next == null -> "暂无数据"
                    stats.overdueDays > 0 -> "推迟 ${stats.overdueDays} 天"
                    else -> {
                        val d = daysBetween(today, next)
                        if (d > 0) "还有 $d 天" else "周期正常"
                    }
                }
            }
        }
    }

    /** One-line description of today, used by both the widget and the app header. */
    fun describeToday(
        periods: List<PeriodEntity>,
        stats: CycleStats,
        today: LocalDate = LocalDate.now()
    ): String {
        return when (classify(today, periods, stats, today)) {
            DayKind.PERIOD -> {
                val record = coveringPeriod(today, periods, today)
                val dayIndex = record?.dayIndex(today, today)
                when {
                    record == null -> "经期中"
                    !record.isOngoing -> "经期中 · 第 $dayIndex 天"
                    else -> "经期中 · 第 $dayIndex 天 · 还没结束"
                }
            }
            DayKind.OVULATION -> "排卵日 · 易孕期高峰"
            DayKind.FERTILE -> {
                val ovulation = parseDate(stats.ovulationDay)
                val daysToOvulation = ovulation?.let { daysBetween(today, it) } ?: 0
                if (daysToOvulation > 0) "易孕期 · 距排卵 $daysToOvulation 天" else "易孕期 · 即将结束"
            }
            DayKind.PREDICTED_PERIOD -> "预计经期 · 按周期推算"
            DayKind.ORDINARY -> {
                val next = parseDate(stats.nextPredicted)
                when {
                    stats.staleOpenDays > 0 ->
                        "上次经期没标结束 · 已 ${stats.staleOpenDays} 天"
                    next == null -> "暂无数据，请记录经期"
                    stats.overdueDays > 0 -> "预计已推迟 ${stats.overdueDays} 天，记一下就会重算"
                    daysBetween(today, next) > 0 -> "距下次经期 ${daysBetween(today, next)} 天"
                    else -> "周期正常"
                }
            }
        }
    }

    /**
     * How much the recent intervals disagree with their own mean, as a fraction.
     * Null until there are at least two intervals to compare.
     */
    fun regularity(periods: List<PeriodEntity>): Double? {
        val starts = periods.mapNotNull { parseDate(it.startDate) }.sorted()
        val diffs = (1 until starts.size).mapNotNull { i ->
            daysBetween(starts[i - 1], starts[i])
                .takeIf { it in MIN_PLAUSIBLE_CYCLE..MAX_PLAUSIBLE_CYCLE }
        }
        if (diffs.size < 2) return null
        val mean = diffs.average()
        if (mean == 0.0) return null
        val variance = diffs.sumOf { (it - mean) * (it - mean) } / diffs.size
        return sqrt(variance) / mean
    }
}
