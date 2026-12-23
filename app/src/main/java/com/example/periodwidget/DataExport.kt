package com.example.periodwidget

import org.json.JSONArray
import org.json.JSONObject

/**
 * Plain-text backup of everything the user typed in.
 *
 * This exists because the app cannot promise that every future update installs over
 * the old one: a change of signing certificate forces an uninstall, and uninstalling
 * deletes the database. A JSON file the user controls is the one copy that survives
 * that, a phone swap, and a mistake.
 *
 * JSON rather than a database dump: it is readable, it survives schema changes
 * (unknown fields are ignored on import), and it can be inspected or hand-edited.
 * The format carries a version number so a future change can migrate rather than
 * guess.
 */
object DataExport {

    private const val FORMAT_VERSION = 1

    data class Payload(
        val periods: List<PeriodEntity>,
        val symptoms: List<PeriodSymptom>
    ) {
        val isEmpty: Boolean get() = periods.isEmpty() && symptoms.isEmpty()
    }

    fun encode(periods: List<PeriodEntity>, symptoms: Map<String, PeriodSymptom>): String {
        val root = JSONObject()
        root.put("format", "period-widget-backup")
        root.put("formatVersion", FORMAT_VERSION)
        root.put("exportedAt", System.currentTimeMillis())

        val periodArray = JSONArray()
        for (p in periods.sortedBy { it.startDate }) {
            periodArray.put(
                JSONObject().apply {
                    put("startDate", p.startDate)
                    // Null rather than omitting the key: an open period is meaningful
                    // data, not a missing field.
                    put("endDate", p.endDate ?: JSONObject.NULL)
                    put("length", p.length)
                    put("timestamp", p.timestamp)
                }
            )
        }
        root.put("periods", periodArray)

        val symptomArray = JSONArray()
        for (s in symptoms.values.sortedBy { it.startDate }) {
            if (s.isEmpty) continue
            symptomArray.put(
                JSONObject().apply {
                    put("startDate", s.startDate)
                    put("pain", s.pain.level)
                    put("symptoms", JSONArray(Symptom.values().filter { it in s.symptoms }.map { it.key }))
                    put("note", s.note)
                }
            )
        }
        root.put("symptoms", symptomArray)
        return root.toString(2)
    }

    /**
     * Parse a backup file.
     *
     * Tolerant by design: an unknown symptom key is skipped, a missing optional field
     * falls back, and rows without a usable start date are dropped rather than
     * aborting the whole import. A half-readable backup is still worth restoring.
     * Throws only when the file is not this app's backup at all.
     */
    fun decode(text: String): Payload {
        val root = JSONObject(text)
        require(root.optString("format") == "period-widget-backup") {
            "这不是经期助手的备份文件"
        }

        val periods = ArrayList<PeriodEntity>()
        val periodArray = root.optJSONArray("periods") ?: JSONArray()
        for (i in 0 until periodArray.length()) {
            val o = periodArray.optJSONObject(i) ?: continue
            val start = o.optString("startDate")
            if (start.isBlank() || CycleCalculator.parseDate(start) == null) continue
            val endRaw = if (o.isNull("endDate")) null else o.optString("endDate")
            // An end date that cannot be parsed would produce a nonsense length; treat
            // the period as open instead of dropping the whole entry.
            val end = endRaw?.takeIf { CycleCalculator.parseDate(it) != null }
            periods.add(
                PeriodEntity(
                    startDate = start,
                    endDate = end,
                    length = o.optInt("length", 0),
                    timestamp = o.optLong("timestamp", 0L)
                )
            )
        }

        val symptoms = ArrayList<PeriodSymptom>()
        val symptomArray = root.optJSONArray("symptoms") ?: JSONArray()
        for (i in 0 until symptomArray.length()) {
            val o = symptomArray.optJSONObject(i) ?: continue
            val start = o.optString("startDate")
            if (start.isBlank()) continue
            val tags = HashSet<Symptom>()
            o.optJSONArray("symptoms")?.let { arr ->
                for (j in 0 until arr.length()) {
                    Symptom.fromKey(arr.optString(j))?.let { tags.add(it) }
                }
            }
            symptoms.add(
                PeriodSymptom(
                    startDate = start,
                    pain = PainLevel.fromLevel(o.optInt("pain", 0)),
                    symptoms = tags,
                    note = o.optString("note", "")
                )
            )
        }
        return Payload(periods, symptoms)
    }

    /** File name that sorts chronologically and says what it is. */
    fun suggestedFileName(stamp: String = CycleCalculator.formatDate(java.time.LocalDate.now())!!): String =
        "经期助手备份-$stamp.json"
}
