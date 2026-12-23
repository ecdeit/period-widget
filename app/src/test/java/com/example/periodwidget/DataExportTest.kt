package com.example.periodwidget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Backup round-trip.
 *
 * A backup file is the only copy of the user's history in the one scenario where it
 * matters (reinstall, new phone), so the encoder and decoder are tested as a pair:
 * anything that does not survive encode->decode is data loss that only shows up
 * after it is too late to fix.
 */
class DataExportTest {

    private fun p(start: String, end: String? = null, len: Int = 0) =
        PeriodEntity(startDate = start, endDate = end, length = len)

    @Test
    fun `periods and symptoms round-trip exactly`() {
        val periods = listOf(
            p("2024-01-01", "2024-01-05"),
            p("2024-01-29", null),
            p("2024-02-26", "2024-03-02")
        )
        val symptoms = mapOf(
            "2024-01-01" to PeriodSymptom(
                "2024-01-01", PainLevel.MODERATE, setOf(Symptom.CRAMP, Symptom.BACK_PAIN), "腰特别酸"
            )
        )
        val payload = DataExport.decode(DataExport.encode(periods, symptoms))

        assertEquals(3, payload.periods.size)
        assertEquals("2024-01-01", payload.periods[0].startDate)
        assertEquals("2024-01-05", payload.periods[0].endDate)
        // The open period must stay open, not turn into an empty end date.
        assertNull(payload.periods[1].endDate)

        assertEquals(1, payload.symptoms.size)
        val s = payload.symptoms[0]
        assertEquals(PainLevel.MODERATE, s.pain)
        assertEquals(setOf(Symptom.CRAMP, Symptom.BACK_PAIN), s.symptoms)
        assertEquals("腰特别酸", s.note)
    }

    @Test
    fun `an open period survives the round trip as open`() {
        val payload = DataExport.decode(
            DataExport.encode(listOf(p("2024-01-29", null)), emptyMap())
        )
        assertTrue(payload.periods[0].isOngoing)
    }

    @Test
    fun `empty symptom rows are not written`() {
        val symptoms = mapOf("2024-01-01" to PeriodSymptom("2024-01-01"))
        val text = DataExport.encode(listOf(p("2024-01-01")), symptoms)
        assertFalse(text.contains("\"symptoms\": [{"))
    }

    @Test
    fun `unknown symptom key is skipped, not fatal`() {
        // A file written by a future version may name a tag this build lacks.
        val text = """
            {"format":"period-widget-backup","formatVersion":1,
             "periods":[{"startDate":"2024-01-01","endDate":null,"length":0,"timestamp":0}],
             "symptoms":[{"startDate":"2024-01-01","pain":3,
                          "symptoms":["cramp","invented_tag"],"note":""}]}
        """.trimIndent()
        val payload = DataExport.decode(text)
        assertEquals(1, payload.symptoms.size)
        assertEquals(setOf(Symptom.CRAMP), payload.symptoms[0].symptoms)
        assertEquals(PainLevel.SEVERE, payload.symptoms[0].pain)
    }

    @Test
    fun `rows with an unparseable start date are dropped, the rest still loads`() {
        val text = """
            {"format":"period-widget-backup","formatVersion":1,
             "periods":[
               {"startDate":"not-a-date","endDate":null,"length":0,"timestamp":0},
               {"startDate":"2024-01-01","endDate":"2024-01-05","length":5,"timestamp":0}],
             "symptoms":[]}
        """.trimIndent()
        val payload = DataExport.decode(text)
        assertEquals(1, payload.periods.size)
        assertEquals("2024-01-01", payload.periods[0].startDate)
    }

    @Test
    fun `an unparseable end date makes the period open rather than dropping it`() {
        val text = """
            {"format":"period-widget-backup","formatVersion":1,
             "periods":[{"startDate":"2024-01-01","endDate":"garbage","length":5,"timestamp":0}],
             "symptoms":[]}
        """.trimIndent()
        val payload = DataExport.decode(text)
        assertEquals(1, payload.periods.size)
        assertNull(payload.periods[0].endDate)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a foreign json file is rejected`() {
        DataExport.decode("""{"hello":"world"}""")
    }

    @Test
    fun `export is deterministic for the same data`() {
        // Sorting on export means two backups of unchanged data compare equal, which
        // makes "did anything change" answerable by diffing.
        val periods = listOf(p("2024-02-26"), p("2024-01-01"), p("2024-01-29"))
        val a = DataExport.encode(periods, emptyMap())
        val b = DataExport.encode(periods.reversed(), emptyMap())
        // exportedAt differs, so compare only the periods array.
        fun periodsPart(s: String) = s.substringAfter("\"periods\"").substringBefore("\"symptoms\"")
        assertEquals(periodsPart(a), periodsPart(b))
    }

    @Test
    fun `suggested file name carries the date`() {
        val name = DataExport.suggestedFileName("2024-01-05")
        assertTrue(name.contains("2024-01-05"))
        assertTrue(name.endsWith(".json"))
    }
}
