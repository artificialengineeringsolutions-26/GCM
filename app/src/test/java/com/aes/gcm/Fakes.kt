package com.aes.gcm

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import com.aes.gcm.data.Look
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.data.ReadingStore
import com.aes.gcm.data.SetAside
import com.aes.gcm.source.XdripBroadcastReceiver
import java.io.File
import java.nio.file.Files

/** Stand-ins for the parts of Android the tests need. Values, times and app names are made up. */
internal class MemoryStore(stored: List<Reading> = emptyList()) : ReadingStore {
    val rows = stored.associateBy { it.timeMs }.toSortedMap()
    val aside = sortedMapOf<Long, SetAside>()
    val doubtful = HashSet<Long>()
    override fun since(fromMs: Long) = rows.values.filter { it.timeMs >= fromMs }.map { it.copy(doubtfulTime = it.timeMs in doubtful) }
    override fun newestSensor(limitMs: Long, sureOnly: Boolean) = since(0L).lastOrNull { it.source == ReadingSource.SENSOR && it.timeMs <= limitMs && !(sureOnly && it.doubtfulTime) }?.timeMs
    override fun sensorLaterThan(limitMs: Long) = rows.values.filter { it.timeMs > limitMs && it.source == ReadingSource.SENSOR }.map { it.timeMs }
    override fun markDoubtful(timesMs: List<Long>) { doubtful += timesMs }
    override fun insert(readings: List<Reading>) = readings.forEach { rows[it.timeMs] = it; if (it.doubtfulTime) doubtful += it.timeMs else doubtful -= it.timeMs }
    override fun delete(timesMs: List<Long>) = timesMs.forEach { rows.remove(it) }
    private val hidden = HashSet<Long>()
    override fun hideNotice(timesMs: List<Long>) { hidden += timesMs }
    override fun noticeHidden() = hidden.toSet()
    private var look: Look? = null
    override fun lastLook() = look
    override fun noteLook(look: Look) { this.look = look }
    override fun moveBack(fromMs: Long, byMs: Long) {
        for (r in rows.values.filter { it.timeMs >= fromMs && it.timeMs !in doubtful }) {
            var to = r.timeMs - byMs; while (to in rows) to++
            rows.remove(r.timeMs); doubtful -= to; rows[to] = r.copy(timeMs = to)
        }
    }
    override fun moveBack(timesMs: List<Long>, byMs: Long) {
        for (t in timesMs.sorted()) {
            val r = rows.remove(t) ?: continue; var to = t - byMs; while (to in rows) to--
            rows[to] = r.copy(timeMs = to); if (doubtful.remove(t)) doubtful += to else doubtful -= to
        }
    }
    override fun deleteOlderThan(cutoffMs: Long) { rows.keys.removeAll { it < cutoffMs } }
    override fun newestUpTo(limitMs: Long) = rows.keys.filter { it <= limitMs }.maxOrNull()
    override fun startOfNthNewestDay(n: Int, limitMs: Long) = rows.keys.filter { it <= limitMs }.map { it / 86_400_000L }.distinct().sortedDescending().getOrNull(n - 1)?.times(86_400_000L)
    override fun setAsideLaterThan(limitMs: Long, clockMs: Long) { rows.values.filter { it.timeMs > limitMs && it.source != ReadingSource.SENSOR }.forEach { aside.putIfAbsent(it.timeMs, SetAside(it, clockMs)); rows.remove(it.timeMs) } }
    override fun setAside() = aside.values.toList()
    override fun putBack(limitMs: Long) { aside.values.map { it.reading }.filter { it.timeMs <= limitMs }.forEach { rows.putIfAbsent(it.timeMs, it); aside.remove(it.timeMs) } }
}

internal class MemoryPrefs : SharedPreferences {
    val map = HashMap<String, Any?>()
    override fun getAll() = map
    override fun getString(key: String, defValue: String?) = map[key] as String? ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?) = map[key] as Set<String>? ?: defValues
    override fun getInt(key: String, defValue: Int) = map[key] as Int? ?: defValue
    override fun getLong(key: String, defValue: Long) = map[key] as Long? ?: defValue
    override fun getFloat(key: String, defValue: Float) = map[key] as Float? ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = map[key] as Boolean? ?: defValue
    override fun contains(key: String) = key in map
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val todo = ArrayList<() -> Unit>()
        private fun later(f: () -> Unit) = apply { todo += f }
        override fun putString(key: String, value: String?) = later { map[key] = value }
        override fun putStringSet(key: String, values: Set<String>?) = later { map[key] = values }
        override fun putInt(key: String, value: Int) = later { map[key] = value }
        override fun putLong(key: String, value: Long) = later { map[key] = value }
        override fun putFloat(key: String, value: Float) = later { map[key] = value }
        override fun putBoolean(key: String, value: Boolean) = later { map[key] = value }
        override fun remove(key: String) = later { map.remove(key) }
        override fun clear() = later { map.clear() }
        override fun commit(): Boolean { todo.forEach { it() }; return true }
        override fun apply() { commit() }
    }
}

/** A phone whose settings and files live in memory and in a temporary folder. */
internal class FakePhone : ContextWrapper(null) {
    val prefs = HashMap<String, MemoryPrefs>()
    private val dir: File = Files.createTempDirectory("gcm-test").toFile().apply { deleteOnExit() }
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs.getOrPut(name) { MemoryPrefs() }
    override fun getFilesDir(): File = dir
    override fun getDatabasePath(name: String): File = File(dir, name)
    override fun getApplicationContext(): Context = this
}

internal class FakeBroadcast(private val mgdl: Double, private val time: Long, private val action: String = XdripBroadcastReceiver.ACTION) : Intent() {
    override fun getAction() = action
    override fun getDoubleExtra(name: String?, defaultValue: Double) = if (name == XdripBroadcastReceiver.EXTRA_BG_ESTIMATE) mgdl else defaultValue
    override fun getLongExtra(name: String?, defaultValue: Long) = if (name == XdripBroadcastReceiver.EXTRA_TIMESTAMP) time else defaultValue
    override fun getStringExtra(name: String?) = when (name) {
        XdripBroadcastReceiver.EXTRA_BG_SLOPE_NAME -> "Flat"
        XdripBroadcastReceiver.EXTRA_SOURCE_INFO -> "Made-up sensor"
        else -> null
    }
}

/** The real receiver. Only the name that Android would give, and the clock, are set by the test. */
internal class ReceiverFrom(private val sender: String?, private val clock: () -> Long) : XdripBroadcastReceiver() {
    override fun nowMs() = clock()
    override fun senderNamedByAndroid() = sender
}

/**
 * Storage whose file turns out to be damaged at the [atCall]th use. As Android does, it is then deleted: that use
 * fails, and what follows works on an empty file.
 */
internal fun damagedStore(first: ReadingStore, atCall: Int): ReadingStore {
    var inner = first
    var calls = 0
    return java.lang.reflect.Proxy.newProxyInstance(ReadingStore::class.java.classLoader, arrayOf(ReadingStore::class.java)) { _, method, args ->
        if (++calls == atCall) { inner = MemoryStore(); throw android.database.SQLException("made-up damage") }
        method.invoke(inner, *(args ?: emptyArray()))
    } as ReadingStore
}
