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
    /** Days of readings kept on the phone. */
    internal const val KEEP_DAYS = 90
    /** So many days more before anything is deleted, for days that got a wrong date from a wrong clock. */
    private const val SPARE_DAYS = 7
    /** Two readings closer than this are the same reading arriving twice (e.g. broadcast + history). */
    private val SAME_READING_MS = TimeUnit.SECONDS.toMillis(30)

    /** What was kept off the screen because its time is later than the phone's clock. */
    data class Ahead(
        /** Not accepted since the app started. */
        val refused: Int = 0,
        /** Stored earlier, now set aside, oldest first. */
        val list: List<SetAside> = emptyList(),
        /** Of those, the ones whose time has come (after a clock was corrected, for example). */
        val canPutBack: Int = 0,
        /** From the sensor, stored, and later than the clock: kept, and shown again once the clock is right. */
        val waiting: Int = 0,
        /** The phone's clock minus the sensor's time, at the last live reading. */
        val clockOffMs: Long = 0L,
    ) {
        val setAside: Int get() = list.size
    }

    private var store: ReadingStore? = null
    private var clock: () -> Long = System::currentTimeMillis
    private var elapsed: () -> Long = SystemClock::elapsedRealtime
    private var io: (() -> Unit) -> Unit = Executors.newSingleThreadExecutor().let { ex -> { job -> ex.execute(job) } }

    private var lookedAtMs = 0L
    private var lookedAtElapsedMs = 0L
    private val refusedTimes = HashSet<Long>()
    private var clockOffMs = 0L

    private val _readings = MutableStateFlow<List<Reading>>(emptyList())
    val readings: StateFlow<List<Reading>> = _readings.asStateFlow()
    private val _ahead = MutableStateFlow(Ahead())
    val ahead: StateFlow<Ahead> = _ahead.asStateFlow()
    private val _currentFrom = MutableStateFlow(0L)

    /** Only readings dated from here on may be the current one. 0 unless the clock seems to have been set back. */
    val currentFrom: StateFlow<Long> = _currentFrom.asStateFlow()

    private val _lastSensor = MutableStateFlow<LastSensor?>(null)

    /** The last reading from the directly connected sensor, or null when there never was one. */
    val lastSensor: StateFlow<LastSensor?> = _lastSensor.asStateFlow()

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
        lookedAtMs = 0L
        clockOffMs = 0L
        open(store)
    }

    private fun open(s: ReadingStore) {
        store = s
        io { load(s) }
    }

    /**
     * Reads the stored readings. The ones later than the clock are set aside first, and never reach the screen.
     *
     * A reading later than the clock can also mean that the clock is behind: it was set back while the app ran, or
     * before it started. Then a reading from yesterday at this hour would pass for the current one. So nothing
     * stored counts as current until a new reading has come, and everything later than now stays off the screen.
     * What the sensor gave stays where it is, and is back when the clock is right. What other apps sent is set aside
     * when it is later than the tolerance allows, never for less.
     *
     * A clock set back by no more than the tolerance is an ordinary correction. See [correct].
     */
    private fun load(s: ReadingStore) {
        val now = clock()
        // After a restart of the app the last look is read back. After a restart of the phone the count since its
        // start is lower than the time that passed, which never looks like a clock set back.
        if (lookedAtMs == 0L) s.lastLook()?.let { lookedAtMs = it.first; lookedAtElapsedMs = it.second }
        val backBy = if (lookedAtMs > 0L) ReadingTime.setBackBy(lookedAtMs, lookedAtElapsedMs, now, elapsed()) else 0L
        val small = backBy in 1..(ReadingTime.TOLERANCE_MS + ReadingTime.JITTER_MS)
        if (small) correct(s, now, backBy)
        val setBack = backBy > 0L && !small
        val stored = s.newestUpTo(Long.MAX_VALUE) ?: 0L
        val aside = s.setAside().maxOfOrNull { it.reading.timeMs } ?: 0L
        val waiting = s.sensorLaterThan(now + ReadingTime.JITTER_MS)
        val behind = waiting.isNotEmpty() || stored > (if (setBack) now - 1 else now + ReadingTime.TOLERANCE_MS) || ReadingTime.isAhead(aside, now)
        _currentFrom.value = if (behind) now - 1_000L else 0L
        lookedAtMs = now
        lookedAtElapsedMs = elapsed()
        s.noteLook(lookedAtMs, lookedAtElapsedMs)
        s.setAsideLaterThan(now + ReadingTime.TOLERANCE_MS, now)
        if (behind) s.markDoubtful(s.since(_currentFrom.value).map { it.timeMs })
        cleanUp(s, now)
        _readings.value = s.since(now - WINDOW_MS).filter { !behind || it.timeMs <= now }
        publishAhead(s, now)
        publishLastSensor(s, now)
    }

    /**
     * Looked up in all that is stored, so a sensor that stopped days ago, or before a restart, is still known. When
     * the clock was set back and nothing came from the sensor since, its last time cannot be told.
     */
    private fun publishLastSensor(s: ReadingStore, now: Long) {
        val any = s.newestSensor(now, sureOnly = false)
        val sure = s.newestSensor(now, sureOnly = true)?.takeIf { it >= _currentFrom.value }
        _lastSensor.value = when {
            // Taken since the clock was set back, or fresh, or with no doubtful one after it.
            sure != null && (_currentFrom.value > 0L || now - sure <= Glucose.STALE_MS || sure == any) -> LastSensor(sure)
            any != null || s.sensorLaterThan(now).isNotEmpty() -> LastSensor(now, timeIsSure = false)
            else -> null
        }
    }

    /**
     * The clock was set back a little. What was taken in the last minutes by the clock as it was then is now dated
     * later than now, although it is older than now. For each source with such a reading, the readings since the
     * last look at the clock move back by the same amount. So the last one stays the current one, at its true age,
     * and a new one is newer. A source that dates its readings by a clock of its own has none later than now, and
     * keeps its times.
     */
    private fun correct(s: ReadingStore, now: Long, backBy: Long) {
        for ((source, later) in s.since(now).filterNot { it.doubtfulTime }.groupBy { it.source }) {
            if (later.all { ReadingTime.isAhead(it.timeMs, now + ReadingTime.JITTER_MS) }) continue
            s.moveBack(source, minOf(lookedAtMs, now - backBy), backBy)
        }
    }

    /**
     * Deletes readings older than 90 days, but never by the clock alone. A clock that jumps ahead leaves a gap: many
     * days pass on the calendar without a reading. So the days that hold readings are counted. A reading is deleted
     * only when 97 later days hold readings, and it is also more than 90 days older than the newest one.
     */
    private fun cleanUp(s: ReadingStore, now: Long) {
        val newest = s.newestUpTo(now) ?: return
        val keepFrom = s.startOfNthNewestDay(KEEP_DAYS + SPARE_DAYS + 1, now) ?: return
        s.deleteOlderThan(minOf(keepFrom, newest - TimeUnit.DAYS.toMillis(KEEP_DAYS.toLong())))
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
        val aside = s.setAside()
        _ahead.value = Ahead(
            refusedTimes.size, aside, aside.count { it.reading.timeMs <= now }, s.sensorLaterThan(now + ReadingTime.JITTER_MS).size, clockOffMs,
        )
    }

    /** Notes how far the phone's clock and the sensor's own time disagree: [offMs] below 0 means the phone is behind. */
    fun noteClockOff(offMs: Long) {
        val s = store ?: return
        io {
            clockOffMs = offMs
            publishAhead(s, clock())
        }
    }

    /** Two minutes or less is normal: the sensor counts from the minute it was started. */
    fun clockDisagrees(offMs: Long): Boolean = kotlin.math.abs(offMs) > 2 * 60_000L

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
                val (sensor, others) = incoming.partition { it.source == ReadingSource.SENSOR }
                var merged = merge(before, ReadingTime.notLaterThan(now, sensor) + others, now - WINDOW_MS, now, _currentFrom.value)
                val old = identitySet(before)
                val kept = identitySet(merged)
                val replaced = before.filter { it !in kept && it.timeMs >= now - WINDOW_MS }
                if (replaced.isNotEmpty()) s.delete(replaced.map { it.timeMs })
                merged = onFreeTimes(merged, old, s)
                val fresh = merged.filter { it !in old }
                if (fresh.isNotEmpty()) s.insert(fresh)
                _readings.value = merged
                if (sensor.isNotEmpty()) publishLastSensor(s, now)
                val late = others.filter { ReadingTime.isAhead(it.timeMs, now) }
                if (late.isNotEmpty()) {
                    refusedTimes += late.map { it.timeMs }
                    publishAhead(s, now)
                }
            } finally {
                onDone()
            }
        }
    }

    /** Storage holds one reading for each millisecond. After a clock change a new one can meet an old one there. */
    private fun onFreeTimes(merged: List<Reading>, old: Set<Reading>, s: ReadingStore): List<Reading> {
        val first = merged.filter { it !in old }.minOfOrNull { it.timeMs } ?: return merged
        val taken = s.since(first - 1_000L).mapTo(HashSet()) { it.timeMs }
        return merged.map { r ->
            var t = r.timeMs
            if (r in old || t !in taken) r else {
                while (t in taken) t--
                taken += t
                r.copy(timeMs = t)
            }
        }
    }

    private fun identitySet(list: List<Reading>): Set<Reading> =
        java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Reading, Boolean>()).apply { addAll(list) }

    /**
     * Merge [incoming] into the sorted list [current], dropping near-duplicates, old readings and readings later
     * than [nowMs]. When two readings are close together the first one stays, except that a reading from the
     * directly connected sensor takes the place of one that came through another app, and two sensor readings are
     * the same only when their values are. After the clock was set
     * back ([fromMs]), a new reading is not taken for the same one as a reading stored before that.
     */
    internal fun merge(current: List<Reading>, incoming: List<Reading>, cutoffMs: Long, nowMs: Long, fromMs: Long = 0L): List<Reading> {
        val out = current.filter { it.timeMs >= cutoffMs }.toMutableList()
        for (r in incoming.sortedBy { it.timeMs }) {
            if (r.timeMs < cutoffMs || r.mgdl.isNaN() || r.mgdl <= 0.0 || ReadingTime.isAhead(r.timeMs, nowMs)) continue
            val near = out.filter {
                kotlin.math.abs(it.timeMs - r.timeMs) < SAME_READING_MS && !it.doubtfulTime && (it.timeMs >= fromMs || r.timeMs < fromMs)
            }
            if (r.source != ReadingSource.SENSOR) {
                if (near.isNotEmpty()) continue
            } else if (near.any { it.source == ReadingSource.SENSOR && it.mgdl == r.mgdl }) {
                continue
            }
            out.removeAll { n -> n.source != ReadingSource.SENSOR && near.any { it === n } }
            out += r
        }
        out.sortBy { it.timeMs }
        return out
    }
}
