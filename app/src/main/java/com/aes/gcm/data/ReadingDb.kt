package com.aes.gcm.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Small SQLite store for readings. Time is the primary key, so re-imports don't duplicate. */
internal class ReadingDb(context: Context) :
    SQLiteOpenHelper(context, "readings.db", null, 1), ReadingStore {

    private companion object {
        const val DAY_MS = 86_400_000L
    }

    // Added without a new version number, so that an older build can still open the file.
    override fun onOpen(db: SQLiteDatabase) {
        if (!db.isReadOnly) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS set_aside (" +
                    "time_ms INTEGER PRIMARY KEY, mgdl REAL NOT NULL, trend TEXT, source TEXT NOT NULL DEFAULT '', clock_ms INTEGER NOT NULL DEFAULT 0)"
            )
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE readings (" +
                "time_ms INTEGER PRIMARY KEY, " +
                "mgdl REAL NOT NULL, " +
                "trend TEXT, " +
                "source TEXT NOT NULL DEFAULT '')"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun insert(readings: List<Reading>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (r in readings) {
                val values = ContentValues().apply {
                    put("time_ms", r.timeMs)
                    put("mgdl", r.mgdl)
                    put("trend", r.trend)
                    put("source", r.source)
                }
                db.insertWithOnConflict("readings", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun since(fromMs: Long): List<Reading> {
        val out = ArrayList<Reading>()
        readableDatabase.query(
            "readings", arrayOf("time_ms", "mgdl", "trend", "source"),
            "time_ms >= ?", arrayOf(fromMs.toString()), null, null, "time_ms ASC",
        ).use { c ->
            while (c.moveToNext()) {
                out += Reading(
                    timeMs = c.getLong(0),
                    mgdl = c.getDouble(1),
                    trend = if (c.isNull(2)) null else c.getString(2),
                    source = c.getString(3),
                )
            }
        }
        return out
    }

    override fun deleteOlderThan(cutoffMs: Long) {
        writableDatabase.delete("readings", "time_ms < ?", arrayOf(cutoffMs.toString()))
    }

    override fun delete(timesMs: List<Long>) {
        for (t in timesMs) writableDatabase.delete("readings", "time_ms = ?", arrayOf(t.toString()))
    }

    override fun newestUpTo(limitMs: Long): Long? =
        readableDatabase.rawQuery("SELECT MAX(time_ms) FROM readings WHERE time_ms <= ?", arrayOf(limitMs.toString()))
            .use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    override fun startOfNthNewestDay(n: Int, limitMs: Long): Long? =
        readableDatabase.rawQuery(
            "SELECT DISTINCT time_ms / $DAY_MS AS d FROM readings WHERE time_ms <= ? ORDER BY d DESC LIMIT 1 OFFSET ${n - 1}",
            arrayOf(limitMs.toString()),
        ).use { if (it.moveToFirst()) it.getLong(0) * DAY_MS else null }

    override fun setAsideLaterThan(limitMs: Long, clockMs: Long) = inOneStep { db ->
        db.execSQL(
            "INSERT OR IGNORE INTO set_aside (time_ms, mgdl, trend, source, clock_ms) SELECT time_ms, mgdl, trend, source, ? FROM readings WHERE time_ms > ?",
            arrayOf<Any>(clockMs, limitMs),
        )
        db.execSQL("DELETE FROM readings WHERE time_ms > ?", arrayOf<Any>(limitMs))
    }

    override fun putBack(limitMs: Long) = inOneStep { db ->
        db.execSQL(
            "INSERT OR IGNORE INTO readings (time_ms, mgdl, trend, source) SELECT time_ms, mgdl, trend, source FROM set_aside WHERE time_ms <= ?",
            arrayOf<Any>(limitMs),
        )
        db.execSQL("DELETE FROM set_aside WHERE time_ms <= ?", arrayOf<Any>(limitMs))
    }

    override fun setAside(): List<SetAside> {
        val out = ArrayList<SetAside>()
        writableDatabase.query("set_aside", arrayOf("time_ms", "mgdl", "trend", "source", "clock_ms"), null, null, null, null, "time_ms").use { c ->
            while (c.moveToNext()) {
                out += SetAside(Reading(c.getLong(0), c.getDouble(1), if (c.isNull(2)) null else c.getString(2), c.getString(3)), c.getLong(4))
            }
        }
        return out
    }

    /** Copies and deletes in one step, so a reading is never lost between the two tables. */
    private fun inOneStep(work: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            work(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
