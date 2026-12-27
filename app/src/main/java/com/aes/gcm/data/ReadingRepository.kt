package com.aes.gcm.data

import android.content.Context
import android.database.SQLException
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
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
    /** One app may round where another does not. */
    private const val SAME_VALUE_MGDL = 0.5

    /** What was kept off the screen because its time is later than the phone's clock. */
    data class Ahead(
        /** Not accepted since the app started. */
        val refused: Int = 0,
        /** Stored earlier, now set aside, oldest first. */
        val list: List<SetAside> = emptyList(),
        /** Of those, the ones whose time has come (after a clock was corrected, for example). */
        val canPutBack: Int = 0,
        /** From the sensor, stored, and later than the clock: kept, and shown again once the clock is right. */
        val waitingList: List<Reading> = emptyList(),
        /** The phone's clock minus the sensor's time, at the last live reading. */
        val clockOffMs: Long = 0L,
        /** The times of those whose notice the user has hidden. They stay in the two lists. */
        val hidden: Set<Long> = emptySet(),
    ) {
        val setAside: Int get() = list.size
        val waiting: Int get() = waitingList.size
    }

    private var store: ReadingStore? = null
    private var note: SensorNote? = null
    private var clock: () -> Long = System::currentTimeMillis
    private var elapsed: () -> Long = SystemClock::elapsedRealtime
    private var io: (() -> Unit) -> Unit = Executors.newSingleThreadExecutor().let { ex -> { job -> ex.execute(job) } }

    private var boot: () -> Int = { 0 }

    @Volatile private var look: Look? = null
    private val refusedTimes = HashSet<Long>()
    private var clockOffMs = 0L

    private val _readings = MutableStateFlow<List<Reading>>(emptyList())
    val readings: StateFlow<List<Reading>> = _readings.asStateFlow()
    private val _ahead = MutableStateFlow(Ahead())
    val ahead: StateFlow<Ahead> = _ahead.asStateFlow()
    private val _currentFrom = MutableStateFlow(0L)

    /** Only readings dated from here on may be the current one. 0 unless the clock seems to have been set back. */
    val currentFrom: StateFlow<Long> = _currentFrom.asStateFlow()

    private val _lastIsInReadings = MutableStateFlow(false)

    /**
     * After a restart of the phone: the newest of [readings] is the last one that came in before it. False when the
     * clock is known to have been set back, because the last one may then be dated later than now.
     */
    val lastIsInReadings: StateFlow<Boolean> = _lastIsInReadings.asStateFlow()

    private val _lastSensor = MutableStateFlow<LastSensor?>(null)

    /** The last reading from the directly connected sensor, or null when there never was one. */
    val lastSensor: StateFlow<LastSensor?> = _lastSensor.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (store != null) return
        val app = context.applicationContext
        boot = { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0) }
        note = SensorNote(app)
        open(ReadingDb(app))
    }

    /** For the tests: the same repository on storage in memory, with a clock they can set. */
    internal fun useForTest(store: ReadingStore, clock: () -> Long, elapsed: () -> Long, boot: () -> Int = { 1 }, note: SensorNote? = null) {
        this.clock = clock
        this.elapsed = elapsed
        this.boot = boot
        this.note = note
        io = { it() }
        refusedTimes.clear()
        look = null
        clockOffMs = 0L
        open(store)
    }

    private fun open(s: ReadingStore) {
        store = s
        inStore(s) { load(s) }
    }

    /**
     * Does [job] on the background thread. When Android finds the storage file damaged, it deletes it and the job
     * fails. The storage is empty then, and works: so everything is gone through again, and the job done once more.
     */
    private fun inStore(s: ReadingStore, onDone: () -> Unit = {}, job: () -> Unit) = io {
        try {
            job()
        } catch (e: SQLException) {
            Log.w("GcmReadings", "storage failed, trying once more: ${e.javaClass.simpleName}")
            load(s)
            job()
        } finally {
            onDone()
        }
    }

    /**
     * Reads the stored readings, and first settles which of them can still be the current one.
     *
     * A reading is dated no later than the moment it came in, see [dated]. So its age is right for as long as the
     * clock runs on, and the newest that came in is the newest by its date. Two things end that:
     *
     *  - **The clock was set back by no more than the tolerance**, and this phone measured by how much. All readings
     *    that could be current move back by as much. Their ages and their order stay right, none is lost.
     *  - **It was set back further, or the phone was restarted**, and nobody can tell what the clock did meanwhile.
     *    Then no stored reading counts as current any more, only what comes in from now on.
     *
     * What the sensor gave always stays stored. What other apps sent is set aside when it is later than the clock by
     * more than the tolerance, never for less.
     */
    private fun load(s: ReadingStore) {
        val now = clock()
        cameIn.clear()
        val was = look ?: s.lastLook()
        val sameStart = was != null && was.boot == boot() && was.elapsedMs <= elapsed()
        val backBy = if (was != null && sameStart) ReadingTime.setBackBy(was.clockMs, was.elapsedMs, now, elapsed()) else 0L
        val small = backBy in 1..(ReadingTime.TOLERANCE_MS + ReadingTime.JITTER_MS)
        var from = minOf(was?.fromMs ?: 0L, now)
        var until = was?.untilMs ?: 0L
        var changed = was?.changed ?: false
        if (was != null && small) {
            s.moveBack(minOf(was.clockMs, now - Glucose.STALE_MS - ReadingTime.TOLERANCE_MS), backBy)
            from = if (was.fromMs > 0L) was.fromMs - backBy else 0L
            until = maxOf(until, now + backBy)
        } else {
            val newest = maxOf(s.newestUpTo(Long.MAX_VALUE) ?: 0L, s.setAside().maxOfOrNull { it.reading.timeMs } ?: 0L)
            val later = newest > now + ReadingTime.JITTER_MS
            // Without a last look (the first start of this version) only a later reading tells that the clock is behind.
            if (backBy > 0L || newest > 0L && if (was == null) later else !sameStart) {
                from = now - 1_000L
                until = maxOf(until, newest, now + backBy) + ReadingTime.TOLERANCE_MS
                changed = backBy > 0L || later
                s.setAsideLaterThan(now + ReadingTime.TOLERANCE_MS, now)
                s.markDoubtful(s.since(from).map { it.timeMs })
            }
        }
        note(s, Look(now, elapsed(), boot(), from, until, changed, was?.noSensor ?: false))
        s.setAsideLaterThan(now + ReadingTime.TOLERANCE_MS, now)
        cleanUp(s, now)
        // Before the readings: a number from another app must not be on the screen for a moment without its mark.
        publishLastSensor(s, now)
        _lastIsInReadings.value = from > 0L && !changed && (s.newestUpTo(Long.MAX_VALUE) ?: 0L) <= now
        _readings.value = inWindow(s, now)
        publishAhead(s, now)
    }

    private fun note(s: ReadingStore, l: Look) {
        look = l
        _currentFrom.value = l.fromMs
        s.noteLook(l)
    }

    private fun inWindow(s: ReadingStore, now: Long) = s.since(now - WINDOW_MS).filter { it.timeMs <= now }

    /**
     * True from the moment the clock was changed until the readings have been gone through again. The screen then
     * shows no reading as current.
     */
    fun clockMoved(): Boolean = look?.let { ReadingTime.clockWasChanged(it.clockMs, it.elapsedMs, clock(), elapsed()) } ?: false

    /**
     * Looked up in all that is stored, so a sensor that stopped days ago, or before a restart, is still known. When
     * the clock was set back and nothing came from the sensor since, its last time cannot be told. When the phone was
     * restarted and nothing came from the sensor since, its last reading does not count, however young it looks.
     */
    private fun publishLastSensor(s: ReadingStore, now: Long) {
        val l = look
        val any = s.newestSensor(now, sureOnly = false)
        val anySensor = any != null || s.sensorLaterThan(now).isNotEmpty()
        val use = note?.settle(anySensor, s.newestUpTo(Long.MAX_VALUE) != null, l?.noSensor == true)
        val sure = s.newestSensor(now, sureOnly = true)
        _lastSensor.value = when {
            l == null || use == null && l.noSensor || use == SensorUse.SAID_NONE || use == SensorUse.NONE -> null
            sure != null && (!l.changed || sure >= l.fromMs) -> LastSensor(sure, beforeRestart = sure < l.fromMs)
            anySensor -> LastSensor(now, timeIsSure = false)
            // The readings do not tell. Then the note does, see [SensorNote].
            use == SensorUse.SENSOR -> LastSensor(0L, lost = LastSensor.Lost.ITS_READINGS)
            use == SensorUse.SET_UP -> LastSensor(0L, lost = LastSensor.Lost.NONE_YET)
            use == SensorUse.NOT_SURE -> LastSensor(0L, lost = LastSensor.Lost.USER_NOT_SURE)
            use == SensorUse.CANNOT_TELL -> LastSensor(0L, lost = LastSensor.Lost.WHETHER_THERE_IS_ONE)
            use == SensorUse.NOT_ASKED -> LastSensor(0L, lost = LastSensor.Lost.USER_NOT_ASKED)
            else -> null
        }
    }

    /**
     * The user no longer uses a sensor on this phone. The screen stops saying that it has stopped. The next reading
     * from a sensor takes this back by itself. No reading is deleted, and none is refused.
     */
    fun noSensorAnyMore() {
        val s = store ?: return
        inStore(s) {
            note?.write(SensorUse.SAID_NONE)
            look?.let { note(s, it.copy(noSensor = true)) }
            publishLastSensor(s, clock())
        }
    }

    /** The answer to "Does this phone read a glucose sensor directly?". True for yes, null for not sure. */
    fun readsSensor(yes: Boolean?) {
        val s = store ?: return
        if (yes == false) return noSensorAnyMore()
        inStore(s) {
            note?.write(if (yes == true) SensorUse.SET_UP else SensorUse.NOT_SURE)
            publishLastSensor(s, clock())
        }
    }

    /** A sensor was set up on this phone. It counts at once, not only from its first reading. */
    fun sensorWasSetUp() {
        val s = store ?: return
        inStore(s) { publishLastSensor(s, clock()) }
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
        inStore(s) { if (clockMoved()) load(s) else publishAhead(s, clock()) }
    }

    /**
     * Puts back the readings that were set aside and are no longer later than the clock. The user asks for this.
     * They are in the chart again. Their dates are in doubt, so none is ever the current one.
     */
    fun putBack() {
        val s = store ?: return
        inStore(s) {
            val now = clock()
            s.markDoubtful(s.setAside().map { it.reading.timeMs }.filter { it <= now })
            s.putBack(now)
            load(s)
        }
    }

    /**
     * Counts readings that a source left out itself because they are later than now. [justCame]: another app has just
     * sent it as its newest. What came from other apps before is then not the newest any more, and stops counting.
     */
    fun noteRefused(timesMs: List<Long>, justCame: Boolean = false) {
        val s = store ?: return
        if (timesMs.isEmpty()) return
        inStore(s) {
            refusedTimes += timesMs
            if (justCame) othersNoLongerCount(s, clock())
            publishAhead(s, clock())
        }
    }

    private fun publishAhead(s: ReadingStore, now: Long) {
        val aside = s.setAside()
        _ahead.value = Ahead(
            refusedTimes.size, aside, aside.count { it.reading.timeMs <= now },
            s.since(now + ReadingTime.JITTER_MS + 1).filter { it.source == ReadingSource.SENSOR }, clockOffMs, s.noticeHidden(),
        )
    }

    /**
     * The user has read the notice about the readings that are dated later than the clock. It goes, for those
     * readings only: another one brings it back. No reading is deleted, and all stay in the list on the screen.
     */
    fun hideWronglyDated() {
        val s = store ?: return
        inStore(s) {
            val a = _ahead.value
            s.hideNotice(a.list.map { it.reading.timeMs } + a.waitingList.map { it.timeMs })
            publishAhead(s, clock())
        }
    }

    /** Notes how far the phone's clock and the sensor's own time disagree: [offMs] below 0 means the phone is behind. */
    fun noteClockOff(offMs: Long) {
        val s = store ?: return
        inStore(s) {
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
        inStore(s, onDone) {
            if (clockMoved()) load(s)
            val now = clock()
            val (sensor, rest) = incoming.partition { it.source == ReadingSource.SENSOR }
            val (late, others) = rest.partition { ReadingTime.isAhead(it.timeMs, now) }
            val taken = inOrder(s, sensor, now) + others.groupBy { it.source }.flatMap { (_, l) -> dated(s, l, now) }
            reachBackTo(s, taken)
            if (sensor.isNotEmpty()) note?.write(SensorUse.SENSOR)
            if (sensor.isNotEmpty() && look?.noSensor == true) note(s, look!!.copy(noSensor = false))
            makeRoom(s, taken)
            val before = inWindow(s, now)
            var merged = merge(before, taken, now - WINDOW_MS, now, _currentFrom.value)
            val old = identitySet(before)
            val kept = identitySet(merged)
            val replaced = before.filter { it !in kept && it.timeMs >= now - WINDOW_MS }
            if (replaced.isNotEmpty()) s.delete(replaced.map { it.timeMs })
            merged = onFreeTimes(merged, old, s)
            val fresh = merged.filter { it !in old }
            if (fresh.isNotEmpty()) s.insert(fresh)
            _readings.value = merged.filter { it.timeMs <= now }
            if (sensor.isNotEmpty()) publishLastSensor(s, now)
            if (late.isNotEmpty()) {
                if (late.any { it.source == ReadingSource.ANOTHER_APP }) othersNoLongerCount(s, now)
                refusedTimes += late.map { it.timeMs }
                publishAhead(s, now)
            }
        }
    }

    /**
     * Readings of one source from outside, none more than the tolerance later than now. They came in now, so they
     * were taken by now: when the newest is dated later, all move back by as much.
     *
     * After a clock was set back, or a restart of the phone, the other app may still hold readings dated by the clock
     * as it was. An imported one from that time, or any that is later than now, is kept for the chart only.
     */
    private fun dated(s: ReadingStore, readings: List<Reading>, now: Long): List<Reading> {
        val until = look?.untilMs ?: 0L
        val (old, sound) = readings.partition {
            it.timeMs <= until && (it.timeMs > now + ReadingTime.JITTER_MS || it.source != ReadingSource.ANOTHER_APP && it.timeMs > now - Glucose.STALE_MS)
        }
        return old.map { it.copy(doubtfulTime = true) } + inOrder(s, sound, now)
    }

    /** The date and value of the reading that came in last from a source, as the source gave them. */
    private val cameIn = HashMap<String, Reading>()

    /**
     * Dates [incoming], all from one source, no later than now, and keeps the newest on top of what that source gave
     * before. Several in a row, dated ahead of the clock, would otherwise all be dated now. When a source says that
     * two readings are a minute apart, they stay a minute apart: the earlier ones move back as far as that needs.
     */
    private fun inOrder(s: ReadingStore, incoming: List<Reading>, now: Long): List<Reading> {
        val time = incoming.maxOfOrNull { it.timeMs } ?: return incoming
        val newest = incoming.last { it.timeMs == time }
        val last = cameIn[newest.source]
        // The very same one again. Its date is no reason to show it as new.
        if (incoming.size == 1 && last != null && last.timeMs == time && last.mgdl == newest.mgdl) return emptyList()
        if (last == null || time >= last.timeMs) cameIn[newest.source] = newest
        if (last != null && time > last.timeMs) {
            val before = s.since(now - Glucose.STALE_MS - ReadingTime.TOLERANCE_MS).filter { it.source == newest.source && !it.doubtfulTime && it.timeMs <= now }
            val previous = before.maxOfOrNull { it.timeMs } ?: 0L
            val over = previous + (time - last.timeMs) - minOf(time, now)
            // Only when they came in a row. Readings that arrive at their usual pace keep the time they arrived.
            if (over > 0L && minOf(time, now) - previous < SAME_READING_MS) s.moveBack(before.map { it.timeMs }, over)
        }
        return ReadingTime.notLaterThan(now, incoming)
    }

    /** Storage holds one reading for each millisecond. The last to come in keeps its own, those that are there move back by one. */
    private fun makeRoom(s: ReadingStore, taken: List<Reading>) {
        val time = taken.filter { !it.doubtfulTime }.maxOfOrNull { it.timeMs } ?: return
        val newest = taken.last { it.timeMs == time && !it.doubtfulTime }
        val stored = s.since(time - SAME_READING_MS).filter { it.timeMs <= time }
        val there = stored.firstOrNull { it.timeMs == time } ?: return
        if (newest.source != ReadingSource.SENSOR && stored.any { it.source == ReadingSource.SENSOR && !it.doubtfulTime }) return
        if (there.source == newest.source && there.mgdl == newest.mgdl && !there.doubtfulTime) return
        val times = stored.mapTo(HashSet()) { it.timeMs }
        s.moveBack(generateSequence(time) { it - 1 }.takeWhile { it in times }.toList(), 1L)
    }

    /** They stay in the chart. The sensor's are not touched. */
    private fun othersNoLongerCount(s: ReadingStore, now: Long) {
        s.markDoubtful(s.since(now - Glucose.STALE_MS).filter { it.source != ReadingSource.SENSOR && it.timeMs <= now }.map { it.timeMs })
        _readings.value = inWindow(s, now)
    }

    /**
     * After a restart of the phone the first reading can start the app, and is then dated a little before the app
     * looked at the clock. It did come in last, so it counts, and what was stored from its time on does not. The time
     * the sensor itself counts can differ from the clock by the tolerance. For the sensor's first reading it does not
     * matter that another app was quicker.
     */
    private fun reachBackTo(s: ReadingStore, taken: List<Reading>) {
        val l = look ?: return
        val newest = taken.filter { !it.doubtfulTime && it.source != ReadingSource.IMPORTED }.maxByOrNull { it.timeMs } ?: return
        val reach = if (newest.source == ReadingSource.SENSOR) ReadingTime.TOLERANCE_MS + ReadingTime.JITTER_MS else 60_000L
        if (newest.timeMs >= l.fromMs || newest.timeMs < l.fromMs - reach) return
        val stored = s.since(newest.timeMs)
        val since = stored.filter { it.timeMs >= l.fromMs && !it.doubtfulTime }
        if (since.any { newest.source != ReadingSource.SENSOR || it.source == ReadingSource.SENSOR }) return
        s.markDoubtful(stored.filter { it.timeMs < l.fromMs }.map { it.timeMs })
        note(s, l.copy(fromMs = newest.timeMs))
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
                kotlin.math.abs(it.timeMs - r.timeMs) < SAME_READING_MS && (r.doubtfulTime || !it.doubtfulTime && (it.timeMs >= fromMs || r.timeMs < fromMs))
            }
            if (r.source != ReadingSource.SENSOR) {
                // What an app has just sent is newer than what is there from other apps, when it is later and says something else.
                val last = near.maxByOrNull { it.timeMs }
                val news = r.source == ReadingSource.ANOTHER_APP && !r.doubtfulTime && near.none { it.source == ReadingSource.SENSOR } &&
                    last != null && last.timeMs < r.timeMs && kotlin.math.abs(last.mgdl - r.mgdl) > SAME_VALUE_MGDL
                if (last != null && !news) continue
            } else {
                val same = near.filter { it.source == ReadingSource.SENSOR }
                val last = same.maxByOrNull { it.timeMs }
                if (same.any { it.mgdl == r.mgdl } && !(last!!.timeMs < r.timeMs && last.mgdl != r.mgdl)) continue
            }
            if (r.source == ReadingSource.SENSOR) out.removeAll { n -> n.source != ReadingSource.SENSOR && near.any { it === n } }
            out += r
        }
        out.sortBy { it.timeMs }
        return out
    }
}
