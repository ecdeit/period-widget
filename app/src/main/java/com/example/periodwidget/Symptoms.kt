package com.example.periodwidget

/**
 * Symptoms worth tracking.
 *
 * A fixed catalogue rather than free text. The whole point of tracking symptoms is
 * comparing episodes across months, and that only works if the labels are identical
 * every time. Free text would file "腰酸" and "腰有点酸" as two different things and
 * the pattern would never surface.
 *
 * [key] is what goes into storage, so renaming a label never orphans old rows.
 */
enum class Symptom(val key: String, val label: String) {
    CRAMP("cramp", "痛经"),
    BACK_PAIN("back", "腰酸"),
    HEADACHE("headache", "头痛"),
    MOOD("mood", "情绪波动"),
    FATIGUE("fatigue", "乏力"),
    BREAST("breast", "乳房胀痛"),
    NAUSEA("nausea", "恶心"),
    INSOMNIA("insomnia", "失眠"),
    APPETITE("appetite", "食欲变化");

    companion object {
        fun fromKey(key: String): Symptom? = values().firstOrNull { it.key == key }

        /** Parse the stored comma-separated key list, ignoring anything unrecognised. */
        fun parseCsv(raw: String?): Set<Symptom> {
            if (raw.isNullOrBlank()) return emptySet()
            return raw.split(',')
                .mapNotNull { fromKey(it.trim()) }
                .toSet()
        }

        fun toCsv(tags: Set<Symptom>): String =
            values().filter { it in tags }.joinToString(",") { it.key }
    }
}

/** Pain is a separate axis from the symptom tags: "痛经 + 严重" needs both. */
enum class PainLevel(val level: Int, val label: String) {
    NONE(0, "不痛"),
    MILD(1, "轻微"),
    MODERATE(2, "明显"),
    SEVERE(3, "严重");

    companion object {
        fun fromLevel(level: Int): PainLevel =
            values().firstOrNull { it.level == level } ?: NONE
    }
}

/**
 * What one period felt like. Keyed by the period's start date, so a record and its
 * symptoms travel together without a second identity to keep in sync.
 */
data class PeriodSymptom(
    val startDate: String,
    val pain: PainLevel = PainLevel.NONE,
    val symptoms: Set<Symptom> = emptySet(),
    val note: String = ""
) {
    val isEmpty: Boolean
        get() = pain == PainLevel.NONE && symptoms.isEmpty() && note.isBlank()

    /** One-line form for history rows and summaries. */
    fun describe(): String {
        val parts = mutableListOf<String>()
        if (pain != PainLevel.NONE) parts.add("痛感${pain.label}")
        if (symptoms.isNotEmpty()) {
            parts.add(Symptom.values().filter { it in symptoms }.joinToString("·") { it.label })
        }
        return parts.joinToString(" · ").ifEmpty { "无记录" }
    }
}

/**
 * What the symptom log is actually good for: noticing a pattern.
 *
 * Only the most recent [sampleSize] periods count. A symptom that showed up once two
 * years ago is not a pattern, and averaging it in would bury the signal that matters
 * right now.
 */
data class SymptomInsight(
    val sampled: Int,
    val topSymptom: Symptom?,
    val topCount: Int,
    val painSamples: Int,
    val averagePain: Double,
    val severeCount: Int
) {
    val hasPattern: Boolean get() = topSymptom != null && topCount >= 2
}

object SymptomAnalyzer {

    private const val SAMPLE_SIZE = 6

    fun analyze(
        periods: List<PeriodEntity>,
        symptoms: Map<String, PeriodSymptom>,
        sampleSize: Int = SAMPLE_SIZE
    ): SymptomInsight? {
        val recent = periods
            .sortedByDescending { it.startDate }
            .take(sampleSize)
            .mapNotNull { symptoms[it.startDate] }
            .filter { !it.isEmpty }
        if (recent.isEmpty()) return null

        val counts = HashMap<Symptom, Int>()
        for (entry in recent) {
            for (tag in entry.symptoms) counts[tag] = (counts[tag] ?: 0) + 1
        }
        val top = counts.maxByOrNull { it.value }
            ?.let { (tag, n) -> tag to n }

        val withPain = recent.filter { it.pain != PainLevel.NONE }
        return SymptomInsight(
            sampled = recent.size,
            topSymptom = top?.first,
            topCount = top?.second ?: 0,
            painSamples = withPain.size,
            averagePain = if (withPain.isEmpty()) 0.0 else withPain.map { it.pain.level }.average(),
            severeCount = recent.count { it.pain == PainLevel.SEVERE }
        )
    }

    /** Human sentence for the summary card; null when there is nothing to say yet. */
    fun describe(insight: SymptomInsight?): String? {
        if (insight == null) return null
        val bits = mutableListOf<String>()
        if (insight.hasPattern && insight.topSymptom != null) {
            bits.add(
                "最近 ${insight.sampled} 次里有 ${insight.topCount} 次${insight.topSymptom.label}"
            )
        }
        if (insight.severeCount >= 2) {
            bits.add("有 ${insight.severeCount} 次痛感严重")
        }
        if (bits.isEmpty()) return null
        return bits.joinToString("，")
    }
}
