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
    }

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
    }

    /** Most recent first, which is the order the UI and predictions want. */
    fun all(): List<PeriodEntity> {
        val out = ArrayList<PeriodEntity>()
        readableDatabase.query(
            TABLE, null, null, null, null, null, "$COL_START DESC"
        ).use { c ->
            val iId = c.getColumnIndexOrThrow(COL_ID)
            val iStart = c.getColumnIndexOrThrow(COL_START)
            val iEnd = c.getColumnIndexOrThrow(COL_END)
            val iLen = c.getColumnIndexOrThrow(COL_LENGTH)
            val iTs = c.getColumnIndexOrThrow(COL_TS)
            while (c.moveToNext()) {
                out.add(
                    PeriodEntity(
                        id = c.getLong(iId),
                        startDate = c.getString(iStart),
                        endDate = if (c.isNull(iEnd)) null else c.getString(iEnd),
                        length = c.getInt(iLen),
                        timestamp = c.getLong(iTs)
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

    fun delete(startDate: String): Int =
        writableDatabase.delete(TABLE, "$COL_START = ?", arrayOf(startDate))

    fun clear(): Int = writableDatabase.delete(TABLE, null, null)

    private companion object {
        const val DB_NAME = "period_store.db"
        const val DB_VERSION = 2
        const val TABLE = "periods"
        const val COL_ID = "id"
        const val COL_START = "start_date"
        const val COL_END = "end_date"
        const val COL_LENGTH = "length"
        const val COL_TS = "recorded_at"
    }
}
