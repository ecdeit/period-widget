package com.example.periodwidget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Symptom storage format and pattern detection.
 *
 * The storage is a comma-separated key list, which means the parser is the part most
 * likely to break silently: a renamed label or an unknown key would otherwise drop
 * data without any error. The analysed pattern is the only user-visible output of the
 * whole feature, so it is pinned to concrete counts.
 */
class SymptomsTest {

    private fun p(start: String, end: String? = null) =
        PeriodEntity(startDate = start, endDate = end)

    private fun s(
        start: String,
        pain: PainLevel = PainLevel.NONE,
        tags: Set<Symptom> = emptySet(),
        note: String = ""
    ) = PeriodSymptom(start, pain, tags, note)

    @Test
    fun `csv round-trips a tag set`() {
        val tags = setOf(Symptom.CRAMP, Symptom.MOOD)
        val csv = Symptom.toCsv(tags)
        assertEquals(tags, Symptom.parseCsv(csv))
    }

    @Test
    fun `csv is written in catalogue order, not set order`() {
        // Set iteration order is not guaranteed; the stored string must be stable so
        // identical selections are byte-identical in the database.
        val a = Symptom.toCsv(setOf(Symptom.MOOD, Symptom.CRAMP))
        val b = Symptom.toCsv(setOf(Symptom.CRAMP, Symptom.MOOD))
        assertEquals(a, b)
        assertEquals("cramp,mood", a)
    }

    @Test
    fun `unknown keys are ignored instead of breaking the whole row`() {
        // An old row written by a previous version may name a tag that no longer
        // exists; the rest of the row must still load.
        val parsed = Symptom.parseCsv("cramp,deleted_tag,mood")
        assertEquals(setOf(Symptom.CRAMP, Symptom.MOOD), parsed)
    }

    @Test
    fun `blank csv parses to empty`() {
        assertTrue(Symptom.parseCsv(null).isEmpty())
        assertTrue(Symptom.parseCsv("").isEmpty())
        assertTrue(Symptom.parseCsv("   ").isEmpty())
    }

    @Test
    fun `an entry with nothing filled in counts as empty`() {
        assertTrue(s("2024-01-01").isEmpty)
        assertFalse(s("2024-01-01", pain = PainLevel.MILD).isEmpty)
        assertFalse(s("2024-01-01", tags = setOf(Symptom.CRAMP)).isEmpty)
        assertFalse(s("2024-01-01", note = "很累").isEmpty)
    }

    @Test
    fun `describe lists pain before tags`() {
        val entry = s("2024-01-01", PainLevel.MODERATE, setOf(Symptom.CRAMP, Symptom.BACK_PAIN))
        assertEquals("痛感明显 · 痛经·腰酸", entry.describe())
    }

    @Test
    fun `no insight until something is recorded`() {
        val periods = listOf(p("2024-01-01", "2024-01-05"))
        assertNull(SymptomAnalyzer.analyze(periods, emptyMap()))
        // A row that exists but says nothing must not count as data.
        assertNull(
            SymptomAnalyzer.analyze(periods, mapOf("2024-01-01" to s("2024-01-01")))
        )
    }

    @Test
    fun `repeating symptom becomes a pattern`() {
        val periods = listOf(
            p("2024-01-01", "2024-01-05"),
            p("2024-01-29", "2024-02-02"),
            p("2024-02-26", "2024-03-01")
        )
        val map = mapOf(
            "2024-01-01" to s("2024-01-01", tags = setOf(Symptom.CRAMP)),
            "2024-01-29" to s("2024-01-29", tags = setOf(Symptom.CRAMP, Symptom.MOOD)),
            "2024-02-26" to s("2024-02-26", tags = setOf(Symptom.MOOD))
        )
        val insight = SymptomAnalyzer.analyze(periods, map)!!
        assertEquals(3, insight.sampled)
        // Both have 2 votes; whichever wins, it must be one of the two tied tags.
        assertTrue(insight.topSymptom == Symptom.CRAMP || insight.topSymptom == Symptom.MOOD)
        assertEquals(2, insight.topCount)
        assertTrue(insight.hasPattern)
        assertTrue(SymptomAnalyzer.describe(insight)!!.contains("最近 3 次"))
    }

    @Test
    fun `a one-off symptom is not reported as a pattern`() {
        val periods = listOf(p("2024-01-01"), p("2024-01-29"), p("2024-02-26"))
        val map = mapOf("2024-01-01" to s("2024-01-01", tags = setOf(Symptom.HEADACHE)))
        val insight = SymptomAnalyzer.analyze(periods, map)!!
        assertEquals(1, insight.topCount)
        assertFalse(insight.hasPattern)
        // Nothing worth saying yet, so the card falls back to its empty sentence.
        assertNull(SymptomAnalyzer.describe(insight))
    }

    @Test
    fun `only the most recent periods are sampled`() {
        // Six consecutive months, newest first after reverse(). Symptom recorded on
        // the oldest (Jan) and the second oldest (Feb); with sampleSize=3 only the
        // newest three (Apr/May/Jun) are considered, so Feb also drops out.
        val periods = listOf(
            "2024-01-01", "2024-02-01", "2024-03-01",
            "2024-04-01", "2024-05-01", "2024-06-01"
        ).map { p(it) }.reversed()
        val map = mapOf(
            "2024-01-01" to s("2024-01-01", tags = setOf(Symptom.CRAMP)),
            "2024-02-01" to s("2024-02-01", tags = setOf(Symptom.CRAMP)),
            "2024-05-01" to s("2024-05-01", tags = setOf(Symptom.HEADACHE))
        )
        val insight = SymptomAnalyzer.analyze(periods, map, sampleSize = 3)!!
        // Only May is inside the newest three rows (Apr/May/Jun).
        assertEquals(1, insight.sampled)
        assertEquals(1, insight.topCount)
        assertEquals(Symptom.HEADACHE, insight.topSymptom)
    }

    @Test
    fun `pain average ignores entries with no pain`() {
        val periods = listOf(p("2024-01-01"), p("2024-01-29"), p("2024-02-26"))
        val map = mapOf(
            "2024-01-01" to s("2024-01-01", PainLevel.SEVERE),
            "2024-01-29" to s("2024-01-29", PainLevel.MILD)
        )
        val insight = SymptomAnalyzer.analyze(periods, map)!!
        assertEquals(2, insight.painSamples)
        assertEquals(2.0, insight.averagePain, 0.001) // (3 + 1) / 2
        assertEquals(1, insight.severeCount)
    }

    @Test
    fun `two severe episodes trigger the see-a-doctor line`() {
        val periods = listOf(p("2024-01-01"), p("2024-01-29"), p("2024-02-26"))
        val map = mapOf(
            "2024-01-01" to s("2024-01-01", PainLevel.SEVERE),
            "2024-01-29" to s("2024-01-29", PainLevel.SEVERE)
        )
        val insight = SymptomAnalyzer.analyze(periods, map)!!
        assertEquals(2, insight.severeCount)
        val text = SymptomAnalyzer.describe(insight)!!
        assertTrue(text.contains("痛感严重"))
    }

    @Test
    fun `pain level survives the integer round trip`() {
        PainLevel.values().forEach { level ->
            assertEquals(level, PainLevel.fromLevel(level.level))
        }
        // Out-of-range values fall back rather than throwing on an old database.
        assertEquals(PainLevel.NONE, PainLevel.fromLevel(99))
        assertEquals(PainLevel.NONE, PainLevel.fromLevel(-1))
    }
}
