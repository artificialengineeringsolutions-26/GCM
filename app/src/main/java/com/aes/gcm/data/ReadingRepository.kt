package com.aes.gcm.data

import android.content.Context
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the readings the screens show. Every source (another app, history import, the sensor over Bluetooth)
 * writes through [addAll], so the rule for time-stamps later than now is applied to all of them, see [ReadingTime].
 */
object ReadingRepository {

    /** Readings kept in memory and shown on the screen. */
    internal val WINDOW_MS = TimeUnit.DAYS.toMillis(3)
    /** Readings kept on the phone. */
    internal val KEEP_MS = TimeUnit.DAYS.toMillis(90)
    /** Two readings closer than this are the same reading arriving twice (e.g. broadcast + history). */
    private val SAME_READING_MS = TimeUnit.SECONDS.toMillis(30)

    /** What was kept off the screen because its time is later than the phone's clock. */
    data class Ahead(
        /** Not accepted since the app started. */
        val refused: Int = 0,
        /** Stored earlier, now set aside. */
        val setAside: Int = 0,
        /** Of those, the ones whose time has come (after a clock was corrected, for example). */
        val canPutBack: Int = 0,
    )

    private var store: ReadingStore? = null
    private var clock: () -> Long = System::currentTimeMillis
    private var elapsed: () -> Long = SystemClock::elapsedRealtime
    private var io: (() -> Unit) -> Unit = Executors.newSingleThreadExecutor().let { ex -> { job -> ex.execute(job) } }

    private var lookedAtMs = 0L
    private var lookedAtElapsedMs = 0L
    private val refusedTimes = HashSet<Long>()

    private val _readings = MutableStateFlow<List<Reading>>(emptyList())
    val readings: StateFlow<List<Reading>> = _readings.asStateFlow()
    private val _ahead = MutableStateFlow(Ahead())
    val ahead: StateFlow<Ahead> = _ahead.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (store == null) open(ReadingDb(context.applicationContext))
    }

    /** For the tests: the same repository on storage in memory, with a clock they can set. */
    internal fun useForTest(store: ReadingStore, clock: () -> Long, elapsed: () -> Long) {
        this.clock = clock
        this.elapsed = elapsed
        io = { it() }
        refusedTimes.clear()
        open(store)
    }

    private fun open(s: ReadingStore) {
        store = s
        io { load(s) }
    }

    /** Reads the stored readings. The ones later than the clock are set aside first, and never reach the screen. */
    private fun load(s: ReadingStore) {
        val now = clock()
        lookedAtMs = now
        lookedAtElapsedMs = elapsed()
        s.setAsideLaterThan(now + ReadingTime.TOLERANCE_MS)
        // Counted back from the newest reading, so a clock that runs ahead cannot delete everything.
        s.newestUpTo(now)?.let { s.deleteOlderThan(it - KEEP_MS) }
        _readings.value = s.since(now - WINDOW_MS)
        publishAhead(s, now)
    }

    /** Looks at the clock again. Call it now and then while the screen is open. */
    fun checkClock() {
        val s = store ?: return
        io { if (clockChanged()) load(s) else publishAhead(s, clock()) }
    }

    private fun clockChanged() = ReadingTime.clockWasChanged(lookedAtMs, lookedAtElapsedMs, clock(), elapsed())

    /** Puts back the readings that were set aside and are no longer later than the clock. The user asks for this. */
    fun putBack() {
        val s = store ?: return
        io {
            s.putBack(clock())
            load(s)
        }
    }

    /** Counts readings that a source left out itself because they are later than now. */
    fun noteRefused(timesMs: List<Long>) {
        val s = store ?: return
        if (timesMs.isEmpty()) return
        io {
            refusedTimes += timesMs
            publishAhead(s, clock())
        }
    }

    private fun publishAhead(s: ReadingStore, now: Long) {
        val aside = s.setAsideTimes()
        _ahead.value = Ahead(refusedTimes.size, aside.size, aside.count { it <= now })
    }

    fun add(reading: Reading, onDone: () -> Unit = {}) = addAll(listOf(reading), onDone)

    /** Saves [incoming] on a background thread, then calls [onDone] (also on that thread). */
    fun addAll(incoming: List<Reading>, onDone: () -> Unit = {}) {
        val s = store
        if (incoming.isEmpty() || s == null) {
            onDone()
            return
        }
        io {
            try {
                if (clockChanged()) load(s)
                val now = clock()
                val before = _readings.value
                val merged = merge(before, incoming, now - WINDOW_MS, now)
                val old = identitySet(before)
                val kept = identitySet(merged)
                val replaced = before.filter { it !in kept && it.timeMs >= now - WINDOW_MS }
                val fresh = merged.filter { it !in old }
                if (replaced.isNotEmpty()) s.delete(replaced.map { it.timeMs })
                if (fresh.isNotEmpty()) s.insert(fresh)
                _readings.value = merged
                val late = incoming.filter { ReadingTime.isAhead(it.timeMs, now) }
                if (late.isNotEmpty()) {
                    refusedTimes += late.map { it.timeMs }
                    publishAhead(s, now)
                }
            } finally {
                onDone()
            }
        }
    }

    private fun identitySet(list: List<Reading>): Set<Reading> =
        java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Reading, Boolean>()).apply { addAll(list) }

    /**
     * Merge [incoming] into the sorted list [current], dropping near-duplicates, old readings and readings later
     * than [nowMs]. When two readings are close together the first one stays, except that a reading from the
     * directly connected sensor takes the place of one that came through another app.
     */
    internal fun merge(current: List<Reading>, incoming: List<Reading>, cutoffMs: Long, nowMs: Long): List<Reading> {
        val out = current.filter { it.timeMs >= cutoffMs }.toMutableList()
        for (r in incoming.sortedBy { it.timeMs }) {
            if (r.timeMs < cutoffMs || r.mgdl.isNaN() || r.mgdl <= 0.0 || ReadingTime.isAhead(r.timeMs, nowMs)) continue
            val near = out.filter { kotlin.math.abs(it.timeMs - r.timeMs) < SAME_READING_MS }
            if (near.isNotEmpty() && (r.source != ReadingSource.SENSOR || near.any { it.source == ReadingSource.SENSOR })) continue
            out.removeAll { n -> near.any { it === n } }
            out += r
        }
        out.sortBy { it.timeMs }
        return out
    }
}
