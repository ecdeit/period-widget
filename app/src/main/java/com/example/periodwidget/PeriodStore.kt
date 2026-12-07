package com.example.periodwidget

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Local storage for period records.
 *
 * A hand-written SQLiteOpenHelper rather than Room: the schema is a single
 * table, and Room would pull in an annotation processor (kapt/KSP) whose plugin
 * resolution and Kotlin-version alignment are extra build failure modes for no
 * benefit at this size.
 *
 * startDate carries a UNIQUE constraint so recording the same start date twice
 * updates that row instead of creating a duplicate.
 *
 * Version 2 adds end_date (nullable: NULL means "marked as arrived, not yet
 * marked as gone"). The migration keeps every existing row and back-fills the
 * old length into end dates, so a v1 install upgrades without losing history.
 */
class PeriodStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                $COL_ID      INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_START   TEXT    NOT NULL UNIQUE,
                $COL_END     TEXT,
                $COL_LENGTH  INTEGER NOT NULL DEFAULT 0,
                $COL_TS      INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(symptomTableSql())
    }

    /**
     * Symptoms live in their own table rather than as columns on `periods`.
     *
     * A period row is written the moment the start is marked, but symptoms are
     * usually filled in afterwards (or days later). Keeping them separate means
     * recording a symptom never has to rewrite the period, and a symptom row for a
     * period that gets deleted can simply be left behind harmlessly.
     */
    private fun symptomTableSql() =
        """
        CREATE TABLE IF NOT EXISTS $SYMPTOM_TABLE (
            $COL_S_START  TEXT    PRIMARY KEY,
            $COL_S_PAIN   INTEGER NOT NULL DEFAULT 0,
            $COL_S_TAGS   TEXT    NOT NULL DEFAULT '',
            $COL_S_NOTE   TEXT    NOT NULL DEFAULT '',
            $COL_S_TS     INTEGER NOT NULL DEFAULT 0
        )
        """.trimIndent()

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // v1 stored a length but no end date. Back-filling the end date from
            // that length keeps finished history intact and leaves only genuinely
            // open records as NULL.
            db.execSQL("ALTER TABLE $TABLE ADD COLUMN $COL_END TEXT")
            db.execSQL(
                """
                UPDATE $TABLE
                   SET $COL_END = date($COL_START, '+' || ($COL_LENGTH - 1) || ' day')
                 WHERE $COL_END IS NULL AND $COL_LENGTH > 0
                """.trimIndent()
            )
        }
        if (oldVersion < 3) {
            // Additive only: existing periods simply have no symptom row, which is
            // the same state as "not filled in yet".
            db.execSQL(symptomTableSql())
        }
    }

    /**
     * Downgrade handling.
     *
     * Without this, installing an older APK over a newer one crashes on first open
     * with "Can't downgrade database from version N to M" — SQLiteOpenHelper's
     * default behaviour is to throw. That turns "reinstall the previous version"
     * into a data-loss incident, which is exactly what a user trying to roll back
     * does not need.
     *
     * Every migration so far has been additive (a new optional column, a new table),
     * so the newer schema is a superset of what this build reads. There is nothing
     * to do but declare the version compatible: keep the file and let the older code
     * read the columns it knows about. A future destructive migration would have to
     * drop or rebuild here instead.
     */
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Deliberately empty: the extra columns/tables are simply ignored by the
        // older code. The user's periods and symptoms survive the rollback.
    }

    /**
     * Most recent first, which is the order the UI and predictions want.
     *
     * Column lookups tolerate a missing column: a database written by a newer
     * build may carry extras, and one written by an older build may lack one this
     * build expects. Losing a whole history to a schema mismatch is far worse than
     * defaulting a single field, so each column falls back rather than throwing.
     */
    fun all(): List<PeriodEntity> {
        val out = ArrayList<PeriodEntity>()
        readableDatabase.query(
            TABLE, null, null, null, null, null, "$COL_START DESC"
        ).use { c ->
            val iId = c.getColumnIndex(COL_ID)
            val iStart = c.getColumnIndex(COL_START)
            val iEnd = c.getColumnIndex(COL_END)
            val iLen = c.getColumnIndex(COL_LENGTH)
            val iTs = c.getColumnIndex(COL_TS)
            while (c.moveToNext()) {
                val start = if (iStart >= 0) c.getString(iStart) else continue
                out.add(
                    PeriodEntity(
                        id = if (iId >= 0) c.getLong(iId) else 0,
                        startDate = start,
                        endDate = if (iEnd >= 0 && !c.isNull(iEnd)) c.getString(iEnd) else null,
                        length = if (iLen >= 0) c.getInt(iLen) else 0,
                        timestamp = if (iTs >= 0) c.getLong(iTs) else 0
                    )
                )
            }
        }
        return out
    }

    /** Insert or update a full record. Used by the legacy quick-add path. */
    fun upsert(startDate: String, endDate: String?, length: Int) {
        val values = ContentValues().apply {
            put(COL_START, startDate)
            put(COL_END, endDate)
            put(COL_LENGTH, length)
            put(COL_TS, System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            TABLE, null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    /**
     * Mark a day as "this is when it arrived".
     *
     * Normal case: the day is outside every existing record, so a new open record
     * is inserted. If the day already starts a record, nothing changes (tapping
     * twice is harmless).
     *
     * Overlap case: the day falls *inside* an existing record. The user is telling
     * us the real start was later than what was recorded, so the older record is
     * trimmed to end the day before. Leaving both would produce two overlapping
     * periods, and the second one's length would then be silently wrong.
     */
    fun markStart(startDate: String) {
        val db = writableDatabase
        val newStart = CycleCalculator.parseDate(startDate)
        if (newStart == null) return

        var hostStart: String? = null
        db.query(
            TABLE, arrayOf(COL_START, COL_END), "$COL_START < ?", arrayOf(startDate),
            null, null, "$COL_START DESC"
        ).use { c ->
            while (c.moveToNext()) {
                val s = c.getString(0)
                val e = if (c.isNull(1)) null else c.getString(1)
                // An open record always reaches today; a closed one must reach this day.
                val covers = e == null || e >= startDate
                if (covers) {
                    hostStart = s
                    break
                }
            }
        }

        val host = hostStart
        if (host != null) {
            val trimmedEnd = newStart.minusDays(1).toString()
            if (trimmedEnd < host) {
                // The whole old record collapses: the "real" start replaces it.
                db.delete(TABLE, "$COL_START = ?", arrayOf(host))
            } else {
                val values = ContentValues().apply {
                    put(COL_END, trimmedEnd)
                    put(COL_TS, System.currentTimeMillis())
                }
                db.update(TABLE, values, "$COL_START = ?", arrayOf(host))
            }
        }

        val values = ContentValues().apply {
            put(COL_START, startDate)
            put(COL_TS, System.currentTimeMillis())
        }
        // IGNORE: a record already starting on this exact day keeps its own end.
        db.insertWithOnConflict(TABLE, null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    /**
     * Mark a day as "this is when it left".
     *
     * [endDate] belongs to the period that contains it: the closest start on or
     * before that day. If no such record exists the request makes no sense (a
     * period cannot end before it began) and nothing is written.
     *
     * If another period starts after [endDate]'s period, the end is clamped to the
     * day before that start: two records may not overlap, and an overlap would make
     * the derived lengths wrong.
     *
     * The stored end date is replaced outright, not just extended. "This is the day
     * it left" is a correction whenever it disagrees with the stored value; refusing
     * to shorten would leave a mistyped end date impossible to fix without deleting
     * the whole record.
     *
     * Returns the start date of the record that was updated, or null.
     */
    fun markEnd(endDate: String): String? {
        val db = writableDatabase
        var target: String? = null
        db.query(
            TABLE, arrayOf(COL_START), "$COL_START <= ?", arrayOf(endDate),
            null, null, "$COL_START DESC", "1"
        ).use { c ->
            if (c.moveToFirst()) target = c.getString(0)
        }
        val start = target ?: return null
        if (endDate < start) return null

        // Stop at the day before the next record starts, if there is one.
        var nextStart: String? = null
        db.query(
            TABLE, arrayOf(COL_START), "$COL_START > ?", arrayOf(start),
            null, null, "$COL_START ASC", "1"
        ).use { c ->
            if (c.moveToFirst()) nextStart = c.getString(0)
        }
        val next = nextStart
        val clamped = if (next != null && next <= endDate) {
            CycleCalculator.parseDate(next)?.minusDays(1)?.toString() ?: endDate
        } else endDate
        if (clamped < start) return null

        val values = ContentValues().apply {
            put(COL_END, clamped)
            put(COL_TS, System.currentTimeMillis())
        }
        db.update(TABLE, values, "$COL_START = ?", arrayOf(start))
        return start
    }

    /** Remove only the end date, returning the record to "ongoing". */
    fun clearEnd(startDate: String) {
        val values = ContentValues().apply {
            putNull(COL_END)
            put(COL_TS, System.currentTimeMillis())
        }
        writableDatabase.update(TABLE, values, "$COL_START = ?", arrayOf(startDate))
    }

    fun delete(startDate: String): Int {
        // The symptom row is tied to the period by date, so removing the period must
        // remove it too; otherwise a later period reusing the same start date would
        // silently inherit the old symptoms.
        runCatching {
            writableDatabase.delete(SYMPTOM_TABLE, "$COL_S_START = ?", arrayOf(startDate))
        }
        return writableDatabase.delete(TABLE, "$COL_START = ?", arrayOf(startDate))
    }

    fun clear(): Int {
        runCatching { writableDatabase.delete(SYMPTOM_TABLE, null, null) }
        return writableDatabase.delete(TABLE, null, null)
    }

    /**
     * All symptom rows, keyed by the period's start date.
     *
     * The table may not exist at all (a database written before v2 and never
     * upgraded because a downgrade happened first, or a partially migrated file);
     * that must read as "no symptoms recorded" rather than crash the app.
     */
    fun allSymptoms(): Map<String, PeriodSymptom> {
        val out = LinkedHashMap<String, PeriodSymptom>()
        try {
            readableDatabase.query(
                SYMPTOM_TABLE, null, null, null, null, null, "$COL_S_START DESC"
            ).use { c ->
                val iStart = c.getColumnIndex(COL_S_START)
                val iPain = c.getColumnIndex(COL_S_PAIN)
                val iTags = c.getColumnIndex(COL_S_TAGS)
                val iNote = c.getColumnIndex(COL_S_NOTE)
                if (iStart < 0) return out
                while (c.moveToNext()) {
                    val start = c.getString(iStart)
                    out[start] = PeriodSymptom(
                        startDate = start,
                        pain = PainLevel.fromLevel(if (iPain >= 0) c.getInt(iPain) else 0),
                        symptoms = Symptom.parseCsv(if (iTags >= 0) c.getString(iTags) else null),
                        note = if (iNote >= 0) c.getString(iNote).orEmpty() else ""
                    )
                }
            }
        } catch (e: android.database.sqlite.SQLiteException) {
            // No such table: nothing has been recorded yet in this build.
            return emptyMap()
        }
        return out
    }

    /**
     * Write the symptom row for one period.
     *
     * An entry that says nothing is deleted rather than stored, so "empty" has a
     * single representation and the insight sampler does not have to filter rows
     * that are merely blank.
     */
    fun upsertSymptom(symptom: PeriodSymptom) {
        if (symptom.isEmpty) {
            runCatching {
                writableDatabase.delete(
                    SYMPTOM_TABLE, "$COL_S_START = ?", arrayOf(symptom.startDate)
                )
            }
            return
        }
        val values = ContentValues().apply {
            put(COL_S_START, symptom.startDate)
            put(COL_S_PAIN, symptom.pain.level)
            put(COL_S_TAGS, Symptom.toCsv(symptom.symptoms))
            put(COL_S_NOTE, symptom.note.trim())
            put(COL_S_TS, System.currentTimeMillis())
        }
        // The table is created on open; creating it again here covers the path where
        // an older file was opened by a newer build without going through onUpgrade.
        runCatching { writableDatabase.execSQL(symptomTableSql()) }
        runCatching {
            writableDatabase.insertWithOnConflict(
                SYMPTOM_TABLE, null, values, SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    private companion object {
        const val DB_NAME = "period_store.db"
        const val DB_VERSION = 3
        const val TABLE = "periods"
        const val COL_ID = "id"
        const val COL_START = "start_date"
        const val COL_END = "end_date"
        const val COL_LENGTH = "length"
        const val COL_TS = "recorded_at"

        const val SYMPTOM_TABLE = "period_symptoms"
        const val COL_S_START = "start_date"
        const val COL_S_PAIN = "pain"
        const val COL_S_TAGS = "tags"
        const val COL_S_NOTE = "note"
        const val COL_S_TS = "recorded_at"
    }
}
