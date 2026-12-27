package com.aes.gcm.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Small SQLite store for readings. Time is the primary key, so re-imports don't duplicate. */
internal class ReadingDb(context: Context) :
    SQLiteOpenHelper(context, FILE, null, 1), ReadingStore {

    internal companion object {
        const val FILE = "readings.db"
        private const val DAY_MS = 86_400_000L
    }

    // Added without a new version number, so that an older build can still open the file.
    override fun onOpen(db: SQLiteDatabase) {
        if (!db.isReadOnly) {
            onCreate(db) // also for a file that was damaged in such a way that only this table is gone
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS set_aside (" +
                    "time_ms INTEGER PRIMARY KEY, mgdl REAL NOT NULL, trend TEXT, source TEXT NOT NULL DEFAULT '', clock_ms INTEGER NOT NULL DEFAULT 0)"
            )
            // One test build made this table without the last column. Without it nothing could be set aside.
            val columns = db.rawQuery("SELECT * FROM set_aside LIMIT 0", null).use { it.columnNames.toList() }
            if ("clock_ms" !in columns) db.execSQL("ALTER TABLE set_aside ADD COLUMN clock_ms INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE TABLE IF NOT EXISTS doubtful (time_ms INTEGER PRIMARY KEY)")
            db.execSQL("CREATE TABLE IF NOT EXISTS notice_hidden (time_ms INTEGER PRIMARY KEY)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS clock_look (id INTEGER PRIMARY KEY, clock_ms INTEGER NOT NULL, elapsed_ms INTEGER NOT NULL, " +
                    "boot INTEGER NOT NULL, from_ms INTEGER NOT NULL, until_ms INTEGER NOT NULL, changed INTEGER NOT NULL, no_sensor INTEGER NOT NULL)"
            )
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS readings (" +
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
                db.execSQL(
                    if (r.doubtfulTime) "INSERT OR IGNORE INTO doubtful (time_ms) VALUES (?)" else "DELETE FROM doubtful WHERE time_ms = ?",
                    arrayOf<Any>(r.timeMs),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun since(fromMs: Long): List<Reading> {
        val out = ArrayList<Reading>()
        readableDatabase.query(
            "readings",
            arrayOf("time_ms", "mgdl", "trend", "source", "EXISTS (SELECT 1 FROM doubtful d WHERE d.time_ms = readings.time_ms)"),
            "time_ms >= ?", arrayOf(fromMs.toString()), null, null, "time_ms ASC",
        ).use { c ->
            while (c.moveToNext()) {
                out += Reading(
                    timeMs = c.getLong(0),
                    mgdl = c.getDouble(1),
                    trend = if (c.isNull(2)) null else c.getString(2),
                    source = c.getString(3),
                    doubtfulTime = c.getInt(4) != 0,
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

    override fun newestSensor(limitMs: Long, sureOnly: Boolean): Long? =
        readableDatabase.rawQuery(
            "SELECT MAX(time_ms) FROM readings WHERE source = '${ReadingSource.SENSOR}' AND time_ms <= ?" +
                if (sureOnly) " AND time_ms NOT IN (SELECT time_ms FROM doubtful)" else "",
            arrayOf(limitMs.toString()),
        ).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    override fun moveBack(fromMs: Long, byMs: Long) = inOneStep { db ->
        val times = ArrayList<Long>()
        db.rawQuery("SELECT time_ms FROM readings WHERE time_ms >= ? AND time_ms NOT IN (SELECT time_ms FROM doubtful) ORDER BY time_ms", arrayOf(fromMs.toString()))
            .use { while (it.moveToNext()) times += it.getLong(0) }
        for (t in times) {
            var to = t - byMs
            while (db.rawQuery("SELECT 1 FROM readings WHERE time_ms = ?", arrayOf(to.toString())).use { it.moveToFirst() }) to++
            db.execSQL("DELETE FROM doubtful WHERE time_ms = ?", arrayOf<Any>(to))
            db.execSQL("UPDATE readings SET time_ms = ? WHERE time_ms = ?", arrayOf<Any>(to, t))
        }
    }

    override fun moveBack(timesMs: List<Long>, byMs: Long) = inOneStep { db ->
        for (t in timesMs.sorted()) {
            var to = t - byMs
            while (db.rawQuery("SELECT 1 FROM readings WHERE time_ms = ?", arrayOf(to.toString())).use { it.moveToFirst() }) to--
            db.execSQL("DELETE FROM doubtful WHERE time_ms = ?", arrayOf<Any>(to))
            db.execSQL("UPDATE doubtful SET time_ms = ? WHERE time_ms = ?", arrayOf<Any>(to, t))
            db.execSQL("UPDATE readings SET time_ms = ? WHERE time_ms = ?", arrayOf<Any>(to, t))
        }
    }

    override fun newestUpTo(limitMs: Long): Long? =
        readableDatabase.rawQuery("SELECT MAX(time_ms) FROM readings WHERE time_ms <= ?", arrayOf(limitMs.toString()))
            .use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    override fun startOfNthNewestDay(n: Int, limitMs: Long): Long? =
        readableDatabase.rawQuery(
            "SELECT DISTINCT time_ms / $DAY_MS AS d FROM readings WHERE time_ms <= ? ORDER BY d DESC LIMIT 1 OFFSET ${n - 1}",
            arrayOf(limitMs.toString()),
        ).use { if (it.moveToFirst()) it.getLong(0) * DAY_MS else null }

    override fun sensorLaterThan(limitMs: Long): List<Long> {
        val out = ArrayList<Long>()
        readableDatabase.rawQuery(
            "SELECT time_ms FROM readings WHERE time_ms > ? AND source = '${ReadingSource.SENSOR}' ORDER BY time_ms", arrayOf(limitMs.toString()),
        ).use { while (it.moveToNext()) out += it.getLong(0) }
        return out
    }

    override fun markDoubtful(timesMs: List<Long>) = inOneStep { db ->
        for (t in timesMs) db.execSQL("INSERT OR IGNORE INTO doubtful (time_ms) VALUES (?)", arrayOf<Any>(t))
    }

    override fun setAsideLaterThan(limitMs: Long, clockMs: Long) = inOneStep { db ->
        db.execSQL(
            "INSERT OR IGNORE INTO set_aside (time_ms, mgdl, trend, source, clock_ms) SELECT time_ms, mgdl, trend, source, ? FROM readings WHERE time_ms > ? AND source <> '${ReadingSource.SENSOR}'",
            arrayOf<Any>(clockMs, limitMs),
        )
        db.execSQL("DELETE FROM readings WHERE time_ms > ? AND source <> '${ReadingSource.SENSOR}'", arrayOf<Any>(limitMs))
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

    override fun hideNotice(timesMs: List<Long>) = inOneStep { db ->
        for (t in timesMs) db.execSQL("INSERT OR IGNORE INTO notice_hidden (time_ms) VALUES (?)", arrayOf<Any>(t))
    }

    override fun noticeHidden(): Set<Long> {
        val out = HashSet<Long>()
        readableDatabase.rawQuery("SELECT time_ms FROM notice_hidden", null).use { while (it.moveToNext()) out += it.getLong(0) }
        return out
    }

    override fun lastLook(): Look? =
        readableDatabase.rawQuery("SELECT clock_ms, elapsed_ms, boot, from_ms, until_ms, changed, no_sensor FROM clock_look WHERE id = 1", null).use {
            if (!it.moveToFirst()) null
            else Look(it.getLong(0), it.getLong(1), it.getInt(2), it.getLong(3), it.getLong(4), it.getInt(5) != 0, it.getInt(6) != 0)
        }

    override fun noteLook(look: Look) =
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO clock_look (id, clock_ms, elapsed_ms, boot, from_ms, until_ms, changed, no_sensor) VALUES (1, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf<Any>(look.clockMs, look.elapsedMs, look.boot, look.fromMs, look.untilMs, if (look.changed) 1 else 0, if (look.noSensor) 1 else 0),
        )

    /** All or nothing, so a reading is never lost between two tables. */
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
