package com.aes.gcm

import com.aes.gcm.data.Basis
import com.aes.gcm.data.Glucose
import com.aes.gcm.data.LastSensor
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.data.ReadingStore
import com.aes.gcm.data.ReadingTime
import com.aes.gcm.data.SensorNote
import com.aes.gcm.ottai.OttaiReading
import com.aes.gcm.ottai.OttaiRecord
import com.aes.gcm.ottai.OttaiRegistry
import com.aes.gcm.ottai.OttaiSample
import com.aes.gcm.ottai.SensorSamples
import com.aes.gcm.source.DirectSensor
import com.aes.gcm.source.HistoryImport
import com.aes.gcm.source.SensorNotification
import com.aes.gcm.source.JugglucoHistory
import com.aes.gcm.source.SourceCheck
import com.aes.gcm.source.XdripBroadcastReceiver
import com.aes.gcm.ui.ScreenTime
import com.aes.gcm.ui.ageText
import com.aes.gcm.ui.asideLines
import com.aes.gcm.ui.canHide
import com.aes.gcm.ui.coveredText
import com.aes.gcm.ui.keepNoPicture
import com.aes.gcm.ui.notices
import com.aes.gcm.ui.shown
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Follows made-up readings through the real ways in (the broadcast receiver, the history import, the direct
 * sensor, the stored readings at start) to what the top of the screen says.
 */
class EntryPointsTest {
    private val min = 60_000L
    private val year = 365 * 24 * 60 * min
    private var now = System.currentTimeMillis()
    private var elapsed = 1_000_000L
    private var boot = 1
    private lateinit var store: MemoryStore
    private val phone = FakePhone()
    private val settings = SourceCheck.Settings(phone)

    @Before
    fun fresh() = start()

    private fun start(vararg stored: Reading) = start(MemoryStore(stored.toList()))
    private fun start(s: MemoryStore) { store = s; ReadingRepository.useForTest(s, { now }, { elapsed }, { boot }) }
    private fun restartPhone(offFor: Long = 0L, clockBack: Long = 0L) { now += offFor + 20_000 - clockBack; elapsed = 20_000; boot++; start(store) }
    private fun pass(ms: Long) { now += ms; elapsed += ms }
    private fun screen() = shown(ReadingRepository.readings.value, now, Glucose.Unit.MGDL, ReadingRepository.currentFrom.value, ReadingRepository.lastSensor.value, ReadingRepository.lastIsInReadings.value)
    private fun sensor(mgdl: Double, time: Long = now) = DirectSensor.store(listOf(OttaiSample(time, mgdl, 1)), now)
    private fun broadcast(mgdl: Double, time: Long, sender: String? = null) = ReceiverFrom(sender) { now }.onReceive(phone, FakeBroadcast(mgdl, time))
    private fun json(vararg r: Pair<Double, Long>) = r.joinToString(",", "[", "]") { """{"date":${it.second},"sgv":${it.first},"type":"sgv"}""" }
    private fun importer(vararg r: Pair<Double, Long>) = HistoryImport({ settings.state == SourceCheck.State.OFF }) { Result.success(JugglucoHistory.read(json(*r), now)) }

    /** Real readings of 50, 49 and 48 over three hours. The made-up 100, a year ahead, must never be on screen. */
    private fun realOnesStayOnScreen(refused: Int, setAside: Int) {
        for (v in listOf(50.0, 49.0, 48.0)) {
            sensor(v)
            assertEquals(v.toInt().toString(), screen().value)
            assertEquals("just now", screen().age)
            assertEquals("From the sensor", screen().source)
            pass(60 * min)
            assertNull("an hour later it must be stale", screen().value)
        }
        assertEquals(refused, ReadingRepository.ahead.value.refused)
        assertEquals(setAside, ReadingRepository.ahead.value.setAside)
        assertFalse(store.rows.values.any { it.mgdl == 100.0 })
        assertTrue(notices(SourceCheck.State.ON, ReadingRepository.ahead.value).single().contains("later than this phone's clock"))
    }

    private fun asideIs(n: Int, canPutBack: Int) {
        assertEquals(n, ReadingRepository.ahead.value.setAside); assertEquals(canPutBack, ReadingRepository.ahead.value.canPutBack)
    }

    @Test fun setAsideList_saysWhen_howMuch_whereFrom_andWhy() {
        now = 1_798_340_400_000L // 27 Dec 2026, 3:00 UTC
        start(Reading(now + 24 * 60 * min, 100.0, null, ReadingSource.IMPORTED), Reading(now + 48 * 60 * min, 90.0, null, ReadingSource.ANOTHER_APP))
        val lines = asideLines(ReadingRepository.ahead.value, Glucose.Unit.MGDL, java.util.TimeZone.getTimeZone("UTC"))
        assertEquals(listOf("28 Dec 2026, 3:00 · 100 mg/dL · Imported", "29 Dec 2026, 3:00 · 90 mg/dL · From another app"), lines.map { it.what })
        assertEquals("Not shown: this is later than the phone's clock, which said 27 Dec 2026, 3:00.", lines[0].why)
        pass(60 * min); start(store) // the clock at the time it was set aside stays
        assertEquals(lines, asideLines(ReadingRepository.ahead.value, Glucose.Unit.MGDL, java.util.TimeZone.getTimeZone("UTC")))
    }

    // ---------- 100 over 50, 49, 48, at each way in ----------

    @Test fun futureReading_byImportWhenTheAppOpens() { importer(100.0 to now + year).whenTheAppOpens(); realOnesStayOnScreen(1, 0) }

    @Test fun futureReading_byTheImportButton() {
        val said = importer(100.0 to now + year, 90.0 to now - 5 * min).byTheButton()
        assertEquals("Imported 1 readings. 1 not accepted: their time is later than this phone's clock.", said)
        assertEquals("90", screen().value)
        pass(5 * min); realOnesStayOnScreen(1, 0)
    }

    @Test fun futureReading_byBroadcast() {
        broadcast(100.0, now + year)
        assertNull("nothing else in the message is used", phone.prefs[XdripBroadcastReceiver.SOURCE_PREFS])
        realOnesStayOnScreen(1, 0)
    }

    @Test fun futureReading_storedByAnOlderBuild() { start(Reading(now + year, 100.0, null, ReadingSource.IMPORTED)); realOnesStayOnScreen(0, 1) }

    @Test fun futureReading_straightIntoTheRepository() { ReadingRepository.add(Reading(now + year, 100.0)); realOnesStayOnScreen(1, 0) }

    // ---------- the tolerance ----------

    @Test fun tolerance_isFiveMinutes_andAReadingWaitsForItsTime() {
        assertEquals(5 * min, ReadingTime.TOLERANCE_MS)
        assertFalse(ReadingTime.isAhead(now + 5 * min, now)); assertTrue(ReadingTime.isAhead(now + 5 * min + 1, now))
        sensor(50.0)
        importer(100.0 to now + 4 * min).whenTheAppOpens()
        assertEquals("50", screen().value)
        pass(3 * min); sensor(49.0); assertEquals("49", screen().value)
        pass(min); sensor(48.0)
        assertEquals("the sensor wins over another source at the same time", "48", screen().value)
        assertFalse(store.rows.values.any { it.mgdl == 100.0 })
    }

    @Test fun sensorSampleALittleAhead_showsAtOnce_withItsValueUntouched() {
        assertTrue(sensor(123.4, now + 90_000)!!.startsWith("123 mg/dL at "))
        assertEquals("123", screen().value); assertEquals(123.4, store.rows.values.single().mgdl, 0.0)
    }

    // ---------- the sensor against a wrong phone clock: from the decoded record to the screen ----------

    /** The sensor was started 5 days ago by its own count, which is right. Only the phone's clock is wrong. */
    private inner class Sensor(private var truth: Long, private val startedAt: Long = truth - 5 * 24 * 60 * min) {
        private var anchor = 0L
        private fun record(no: Int, mmol: Double) = OttaiReading(OttaiRecord(no, 0, no * 60, 7_691, 31.0, ByteArray(12)), mmol, startedAt + no * min, true)
        fun number() = ((truth - startedAt) / min).toInt()
        fun send(live: Boolean, vararg r: Pair<Int, Double>): Int {
            val got = SensorSamples.accept(r.map { record(it.first, it.second) }, live, now, anchor, startedAt, 0L)
            anchor = got.streamStartMs; said = DirectSensor.store(got.samples, now); return got.samples.size
        }
        fun live(mmol: Double) = send(true, number() to mmol)
        fun minute() = goOn(min)
        fun goOn(ms: Long) { truth += ms; pass(ms) }
        var said: String? = null
    }

    @Test fun wrongPhoneClock_theSensorReadingAlwaysShows_withTheWarningWhereItApplies() {
        for (off in listOf(1, 3, 5, 10, 60, 24 * 60)) for (sign in listOf(-1, 1)) for (switchOn in listOf(true, false)) {
            settings.choose(switchOn)
            val truth = now; now += sign * off * min; start()
            val x = Sensor(truth)
            for (k in 0 until 20) {
                val what = "clock ${sign * off} min, minute $k"
                val mmol = 3.0 + k * 0.1
                assertEquals(what, 1, x.live(mmol))
                val want = Glucose.format(mmol.toFloat() * 18.0, Glucose.Unit.MGDL)
                assertEquals(what, want, screen().value); assertEquals(what, "From the sensor", screen().source)
                assertTrue(what, x.said!!.startsWith("$want mg/dL at ")); assertEquals(what, off > 2, x.said!!.endsWith("check the phone's clock"))
                val warned = notices(SourceCheck.State.ON, ReadingRepository.ahead.value)
                if (off <= 2) assertEquals(what, emptyList<String>(), warned)
                else { val span = when { off < 120 -> "$off minutes"; else -> "24 hours" }; assertTrue(what + warned, warned.single().startsWith("The phone's clock and the sensor disagree by about $span: the phone is ${if (sign < 0) "behind" else "ahead"}.")) }
                x.minute()
            }
            assertEquals("none was lost", 20, store.rows.size); assertEquals(0, ReadingRepository.ahead.value.refused); assertEquals(0, ReadingRepository.ahead.value.setAside)
            now = truth
        }
    }

    @Test fun disagreement_isToldAboveTwoMinutes_notAtTwo() {
        for ((off, told) in listOf(119_000L to false, 120_000L to false, 120_001L to true, 121_000L to true, 180_000L to true)) for (sign in listOf(-1, 1)) {
            start(); DirectSensor.store(listOf(OttaiSample(now, 90.0, 1, clockOffMs = sign * off)), now)
            assertEquals("$off", told, notices(SourceCheck.State.ON, ReadingRepository.ahead.value).any { "disagree by about ${if (off < 150_000) 2 else 3} minutes" in it })
        }
    }

    @Test fun clockSetWrongWhileReading_nothingIsLost_andTheWarningGoesWhenItIsRight() {
        for (off in listOf(-60, -10, -5, -3, -1, 1, 3, 5, 10, 60)) {
            start(); val x = Sensor(now)
            repeat(10) { x.live(5.0); x.minute() }
            now += off * min
            repeat(10) { x.live(3.0); assertEquals("clock $off", "54", screen().value); x.minute() }
            now -= off * min; ReadingRepository.checkClock()
            x.live(4.0); assertEquals("clock $off, corrected", "72", screen().value)
            assertFalse(notices(SourceCheck.State.ON, ReadingRepository.ahead.value).any { "disagree" in it })
            assertEquals("clock $off", 10, store.rows.values.count { it.mgdl == 90.0 }); assertEquals("clock $off", 10, store.rows.values.count { Glucose.format(it.mgdl, Glucose.Unit.MGDL) == "54" })
        }
    }

    // ---------- the sensor stops ----------

    private fun at(time: Long) = java.text.SimpleDateFormat("H:mm", java.util.Locale.ENGLISH).format(java.util.Date(time))
    private fun noon() { now = java.util.GregorianCalendar(2026, 11, 27, 12, 0).timeInMillis }

    @Test fun sensorStops_anotherAppStillSending_isSaid_inBothSwitchPositions() {
        for (switchOn in listOf(true, false)) {
            settings.choose(switchOn); noon(); start()
            val n = SensorNotification(); val last = now
            n.reading(sensor(95.0)!!)
            for (m in 1..180) {
                pass(min); broadcast(140.0, now)
                val what = "switch $switchOn, minute $m"; val top = screen()
                if (m <= 15) {
                    assertNull(what, top.stopped); assertEquals(what, "95", top.value); assertEquals(what, "From the sensor", top.source)
                    assertEquals(what, "95 mg/dL at 12:00 · from the sensor", n.text(now))
                    continue
                }
                val ago = when { m < 60 -> "$m minutes"; m < 120 -> "1 hour"; m < 180 -> "2 hours"; else -> "3 hours" }
                assertEquals(what, "No reading from the sensor since ${at(last)}, $ago ago", top.stopped)
                assertEquals("$what: the notification holds no number", top.stopped, n.text(now))
                if (switchOn) assertNull(what, top.value)
                else {
                    assertEquals(what, "140", top.value); assertEquals(what, "From another app. Not checked against the sensor.", top.source)
                    assertEquals(what, "${at(now)}, just now", top.age)
                }
            }
            // It comes back.
            n.reading(sensor(80.0)!!)
            val top = screen()
            assertNull(top.stopped); assertEquals("80", top.value); assertEquals("From the sensor", top.source); assertEquals("just now", top.age)
            assertEquals("80 mg/dL at 15:00 · from the sensor", n.text(now))
        }
    }

    @Test fun sensorStops_theWordsAreTheOnesAsked() {
        noon(); pass(125 * min); start(); sensor(95.0); pass(22 * min)
        assertEquals("No reading from the sensor since 14:05, 22 minutes ago", screen().stopped)
        pass(24 * 60 * min); assertEquals("No reading from the sensor since 27 Dec 2026, 14:05, 1 day ago", screen().stopped)
    }

    @Test fun sensorNeverSeen_saysNothingAboutASensor() {
        for (switchOn in listOf(true, false)) {
            settings.choose(false); noon(); start(); val n = SensorNotification()
            repeat(30) { broadcast(100.0, now); pass(min) }
            importer(90.0 to now - 40 * min).whenTheAppOpens()
            settings.choose(switchOn)
            for (h in 0..48) {
                assertNull(screen().stopped); assertEquals("Starting…", n.text(now))
                if (h == 0) { assertEquals("100", screen().value); assertEquals("From another app", screen().source) }
                pass(60 * min); start(store)
            }
        }
        start(); assertNull(screen().stopped)
    }

    @Test fun appRestartedWhileStopped_stillSaysIt_howeverLongAgo() {
        for (gap in listOf(16 * min, 3 * 60 * min, 24 * 60 * min, 10 * 24 * 60 * min, 80 * 24 * 60 * min)) {
            noon(); start(); val last = now; sensor(95.0); pass(gap)
            settings.choose(false); broadcast(140.0, now); start(store)
            assertTrue("$gap", screen().stopped!!.startsWith("No reading from the sensor since ")); assertTrue(at(last) in screen().stopped!!)
            assertEquals("140", screen().value); assertEquals("From another app. Not checked against the sensor.", screen().source)
            val n = SensorNotification(); assertEquals(screen().stopped + ". Starting…", n.text(now))
            n.status("Looking for the sensor…"); assertEquals(screen().stopped + ". Looking for the sensor…", n.text(now))
            n.reading(sensor(80.0)!!); assertNull(screen().stopped); assertTrue(n.text(now).startsWith("80 mg/dL"))
        }
    }

    @Test fun oldReadingsFromTheSensor_doNotHideThatItStopped() {
        noon(); start(); sensor(95.0); pass(60 * min)
        val n = SensorNotification(); n.reading(sensor(90.0, now - 30 * min)!!)
        assertEquals("No reading from the sensor since 12:30, 30 minutes ago", screen().stopped); assertEquals(screen().stopped, n.text(now))
    }

    @Test fun sensorStopped_andTheClockSetFarBack_givesNoTimeItCannotKnow() {
        noon(); start(); val x = Sensor(now); repeat(90) { x.live(4.0); x.minute() }
        now -= 60 * min; ReadingRepository.checkClock()
        assertEquals("No reading from the sensor since this phone's clock was changed", screen().stopped); assertNull(screen().value)
        start(store); assertEquals("No reading from the sensor since this phone's clock was changed", screen().stopped)
        x.minute(); x.live(5.0); assertNull(screen().stopped); assertEquals("90", screen().value)
        val last = now; pass(20 * min); ReadingRepository.checkClock()
        assertTrue(screen().stopped!!, screen().stopped!!.endsWith(", 20 minutes ago")); assertTrue(at(last) in screen().stopped!! || at(last - 1) in screen().stopped!!)
        val said = screen().stopped; start(store); assertEquals("known after a restart of the app too", said, screen().stopped)
    }

    @Test fun noSensorAnyMore_clearsTheMessage_untilTheSensorIsBack() {
        noon(); start(); val n = SensorNotification(); n.reading(sensor(95.0)!!); pass(24 * 60 * min); broadcast(140.0, now)
        assertTrue(screen().stopped != null)
        ReadingRepository.noSensorAnyMore()
        assertNull(screen().stopped); assertEquals("140", screen().value); assertEquals("From another app", screen().source)
        assertEquals("the old number does not come back", "Waiting for a reading from the sensor", n.text(now))
        for (k in 1..20) { pass(12 * 60 * min); if (k % 5 == 0) { elapsed = 20_000; boot++ }; start(store); broadcast(100.0 + k, now); assertNull("$k", screen().stopped) }
        assertTrue("no reading is deleted", store.rows.values.any { it.mgdl == 95.0 })
        n.reading(sensor(80.0)!!); assertEquals("80", screen().value); assertEquals("From the sensor", screen().source); assertEquals("80 mg/dL at 12:00 · from the sensor", n.text(now))
        pass(16 * min); assertTrue(screen().stopped!!.endsWith("16 minutes ago")); start(store); assertTrue(screen().stopped!!.endsWith("16 minutes ago"))
    }

    // ---------- the phone sleeps with the screen on this app ----------

    @Test fun afterSleep_thePictureFromBeforeIsNotDrawn_andTheNewOneIsRight() {
        for (own in listOf(true, false)) for (asleep in listOf(16 * min, 3 * 60 * min, 3 * 24 * 60 * min)) {
            noon(); start(); if (own) sensor(50.0) else broadcast(50.0, now)
            val workedOutFor = now; assertEquals("50", screen().value)
            assertTrue(ScreenTime.mayDraw(workedOutFor, now))
            pass(asleep)
            assertFalse("$asleep: no number, chart or Time in Range from before", ScreenTime.mayDraw(workedOutFor, now))
            val first = screen()
            assertNull(first.value); assertEquals("", first.arrow); assertEquals(own, first.stopped != null)
            if (own) assertTrue(first.stopped!!, first.stopped!!.startsWith("No reading from the sensor since ")) else assertEquals(ageText(asleep), first.age)
            assertEquals("the chart's 3 hours end now", if (asleep <= 3 * 60 * min) 1 else 0, period(3).used.size)
            assertEquals("a new day has no Time in Range yet", if (asleep < 12 * 60 * min) 1 else 0, today().used.size)
        }
    }

    @Test fun aPictureIsDrawnForAFewSecondsOnly() {
        assertTrue("the screen looks more often than a picture lasts", 2 * ScreenTime.LOOK_EVERY_MS < ScreenTime.GOOD_FOR_MS)
        assertTrue(ScreenTime.mayDraw(now, now)); assertTrue(ScreenTime.mayDraw(now, now + 5_000)); assertFalse(ScreenTime.mayDraw(now, now + 5_001))
        assertFalse("the clock went back", ScreenTime.mayDraw(now, now - 1_001))
    }

    @Test fun clockChangedInSleep_noNumberUntilTheReadingsWereGoneThroughAgain() {
        for (change in listOf(-60 * min, -5 * min, -11_000L, 60 * min)) {
            start(); repeat(90) { broadcast(100.0 + it, now); pass(min) }
            assertFalse(ReadingRepository.clockMoved()); now += change; assertTrue("$change", ReadingRepository.clockMoved())
            assertNull(shown(ReadingRepository.readings.value, now, Glucose.Unit.MGDL, Long.MAX_VALUE).value)
            ReadingRepository.checkClock(); assertFalse(ReadingRepository.clockMoved())
        }
    }

    // ---------- whatever the clock does: the newest on top, and no age too young ----------

    private enum class Event { NONE, APP_OPEN, APP_CLOSED, PHONE_RESTARTED }

    /** Readings fall by 1. Every 10 seconds the number on the screen is the last that came in, and never said to be younger than it is. */
    private fun life(what: String, own: Boolean, every: Long, since: Long, offFor: Long, event: Event, back: Long, jugglucoHistory: Boolean = false) {
        noon(); start(); val x = Sensor(now); var truth = 0L; var v = 180; var last = 0L
        val sent = ArrayList<Pair<Double, Long>>()
        fun receive(late: Long = 0L) {
            v--; last = truth
            if (own) x.live(v / 18.0) else { broadcast(v.toDouble(), now - late); sent += v.toDouble() to now - late }
        }
        fun go(ms: Long) { truth += ms; x.goOn(ms) }
        fun look(at: String): Boolean {
            val top = screen(); val r = ReadingTime.current(ReadingRepository.readings.value, now, ReadingRepository.currentFrom.value)
            if (jugglucoHistory) importer(*sent.map { it.first to it.second }.toTypedArray()).whenTheAppOpens()
            if (top.value == null) return false
            assertEquals("$what, $at", "$v", top.value)
            assertTrue("$what, $at: ${now - r!!.timeMs} ms is said, ${truth - last} is true", now - r.timeMs >= truth - last - 10_000)
            return true
        }
        repeat(20) { receive(); if (it < 19) go(every) }
        go(since); assertTrue(look("before"))
        when (event) {
            Event.NONE -> Unit
            Event.APP_OPEN -> { now -= back; ReadingRepository.checkClock() }
            Event.APP_CLOSED -> { go(offFor); now -= back; start(store) }
            Event.PHONE_RESTARTED -> { go(offFor); now -= back; elapsed = 20_000; boot++; start(store) }
        }
        look("at once"); assertEquals("$what: the message about the sensor", null, screen().stopped?.takeIf { "clock was changed" !in it && !(own && event == Event.PHONE_RESTARTED && it == WAITING) })
        for (k in 1..15) {
            repeat((every / 10_000).toInt()) { look("$k, step $it"); go(10_000) }
            receive(); assertTrue("$what: reading $k shows at once", look("reading $k"))
            if (k % 4 == 0) { start(store); assertTrue("$what: and after the app is opened again", look("again $k")) }
        }
        assertEquals("$what: nothing set aside for a small change", 0, if (back <= 5 * min) ReadingRepository.ahead.value.setAside else 0)
        // The app is opened again, and nothing more comes in: the last one goes stale and nothing takes its place.
        repeat(8 * 60) { go(10_000); if (it % 60 == 0) start(store); look("silence $it") }
        assertNull("$what: an hour and more later", screen().value)
    }

    @Test fun clockSetBack_theNewestReadingIsOnTop_andNoAgeIsTooYoung() {
        for (event in listOf(Event.APP_OPEN, Event.APP_CLOSED, Event.PHONE_RESTARTED)) for (back in listOf(0L, 11_000L, min, 5 * min, 10 * min, 60 * min, -5 * min))
            for (own in listOf(true, false)) for (every in listOf(min, 5 * min)) for ((since, off) in listOf(0L to 0L, 50_000L to 0L, 20_000L to 3 * min))
                life("$event, back ${back / 1000} s, sensor $own, every ${every / min} min, since ${since / 1000} s, off ${off / min} min", own, every, since, off, event, back)
    }

    @Test fun clockSetBack_theOtherAppsOldHistoryDoesNotComeBackAsCurrent() {
        for (event in listOf(Event.APP_OPEN, Event.APP_CLOSED, Event.PHONE_RESTARTED)) for (back in listOf(min, 5 * min, 10 * min))
            life("$event, back ${back / min} min, with history", false, min, 20_000L, 0L, event, back, jugglucoHistory = true)
    }

    /** The reviewer's case, as it was found. */
    @Test fun phoneRestartedFiveMinutesBack_anOld150_doesNotCoverTheSixties() {
        noon(); start(); broadcast(150.0, now); restartPhone(clockBack = 5 * min)
        assertNull(screen().value); assertTrue(screen().why!!.startsWith("The phone was restarted"))
        for (k in 0..14) { broadcast(64.0 - k % 5, now); repeat(6) { assertEquals("minute $k", "${64 - k % 5}", screen().value); pass(10_000) } }
        assertEquals("all kept", 16, store.rows.size); assertEquals(0, ReadingRepository.ahead.value.setAside)
    }

    @Test fun phoneRestarted_theReadingThatStartsTheAppCounts() {
        for (late in listOf(0L, 3_000L, 30_000L)) {
            start(); broadcast(150.0, now); pass(4 * min); now += 40_000; elapsed = 20_000; boot++; start(store); broadcast(60.0, now - late)
            assertEquals("60", screen().value); start(store); assertEquals("60", screen().value)
        }
    }

    @Test fun phoneRestarted_aStoppedSensorIsStillSaidWithItsTime() {
        noon(); start(); sensor(95.0); pass(40 * min); restartPhone(offFor = 5 * min)
        assertEquals("No reading from the sensor since 12:00, 45 minutes ago", screen().stopped)
    }

    @Test fun anotherAppALittleAhead_showsAtOnce_inTheOrderItCameIn() {
        for (ahead in listOf(30_000L, 3 * min, 5 * min)) {
            start(); for (k in 0..9) { broadcast(100.0 - k, now + ahead); assertEquals("${100 - k}", screen().value); assertEquals("just now", screen().age); pass(min) }
            assertEquals(10, store.rows.size)
        }
    }

    // ---------- several in a row, dated ahead of the phone's clock ----------

    /** Sends [values] one after another, dated a minute apart, the last one [ahead] later than now. The last to arrive must be on the screen each time. */
    private fun inARow(what: String, values: List<Double>, ahead: Long, between: Long, send: (Double, Long) -> Unit) {
        values.forEachIndexed { k, v ->
            val t = now + ahead - (values.size - 1 - k) * min; send(v, t)
            assertEquals("$what, reading ${k + 1}", "${v.toInt()}", screen().value); assertEquals(what, ageText(maxOf(0L, now - t)), screen().age)
            if (between > 0) pass(between)
        }
        assertEquals("$what: none is lost", values, store.rows.values.map { it.mgdl })
        val times = store.rows.keys.toList()
        if (between < min) assertTrue("$what: a minute apart, as they were taken", times.zipWithNext().all { (a, b) -> b - a - between in (min - 5)..(min + 5) })
        start(store); assertEquals("$what: after the app is opened again", "${values.last().toInt()}", screen().value)
        for (k in 1..14) { pass(min); assertEquals("$what, $k minutes later", "${values.last().toInt()}", screen().value) }
    }

    @Test fun inARow_datedAhead_theReviewersSequence() {
        start(); broadcast(120.0, now + min); assertEquals("120", screen().value)
        broadcast(90.0, now + 2 * min); assertEquals("90", screen().value)
        broadcast(60.0, now + 3 * min); assertEquals("60", screen().value); assertEquals("just now", screen().age)
        assertEquals(listOf(120.0 to now - 2 * min, 90.0 to now - min, 60.0 to now), store.rows.values.map { it.mgdl to it.timeMs })
    }

    @Test fun inARow_datedAhead_fallingAndRising_theLastToArriveIsOnTop() {
        val falling = listOf(120.0, 105.0, 90.0, 75.0, 60.0)
        for (values in listOf(falling, falling.reversed(), listOf(100.0, 60.0, 100.0, 60.0))) for (between in listOf(0L, 1L, 5_000L, min)) {
            for (ahead in listOf(0L, min, 3 * min, 5 * min)) { start(); inARow("another app, ahead $ahead, between $between, $values", values, ahead, between) { v, t -> broadcast(v, t) } }
            for (ahead in listOf(0L, min, 5 * min, 30 * min)) { start(); inARow("sensor, ahead $ahead, between $between, $values", values, ahead, between) { v, t -> sensor(v, t) } }
            for (ahead in listOf(min, 5 * min)) { start(); inARow("import, ahead $ahead, between $between, $values", values, ahead, between) { v, t -> importer(v to t).whenTheAppOpens() } }
        }
    }

    @Test fun inARow_allWithTheSameTime_theLastToArriveIsOnTop() {
        for (own in listOf(true, false)) for (ahead in listOf(-20_000L, 0L, 2 * min)) {
            start(); val t = now + ahead
            for (v in listOf(120.0, 90.0, 60.0, 90.0)) { if (own) sensor(v, t) else broadcast(v, t); assertEquals("sensor $own, $ahead", "${v.toInt()}", screen().value) }
            assertEquals(4, store.rows.size)
        }
    }

    @Test fun inARow_theSameOneAgain_isNotNew() {
        start(); broadcast(90.0, now + 3 * min); pass(min); broadcast(90.0, now + 2 * min)
        assertEquals(1, store.rows.size); assertEquals("1 min ago", screen().age)
    }

    /** Dated 30 minutes ahead, another app's readings are not accepted. What it sent before must not stand there as if nothing had come since. */
    @Test fun inARow_datedThirtyMinutesAhead_fromAnotherApp_theOldNumberDoesNotStay() {
        for (values in listOf(listOf(90.0, 75.0, 60.0), listOf(150.0, 180.0, 210.0))) {
            noon(); start(); broadcast(120.0, now); pass(min)
            for ((k, v) in values.withIndex()) {
                broadcast(v, now + 30 * min + k); val top = screen()
                assertNull(top.value); assertEquals("The last reading that came in is dated later than this phone's clock, so it is not shown. Check the phone's date and time.", top.why)
                assertEquals(k + 1, ReadingRepository.ahead.value.refused)
            }
            assertEquals("still in the chart", listOf(120.0), period(3).used.map { it.mgdl })
            broadcast(61.0, now); assertEquals("61", screen().value); assertNull(screen().why)
            sensor(50.0); pass(1); broadcast(200.0, now + 30 * min); assertEquals("the sensor's is not touched", "50", screen().value)
        }
    }

    @Test fun anotherAppsClockDriftsAhead_theChartKeepsItsShape() {
        start(); val from = now
        for (k in 0 until 200) { broadcast(100.0 + k % 50, now + min + (k % 7) * 1_000L); assertEquals("${100 + k % 50}", screen().value); pass(min) }
        val t = store.rows.keys.toList(); assertEquals(200, t.size)
        t.forEachIndexed { k, at -> assertTrue("$k", at == from + k * min) }
    }

    /** At 5 minutes between the two clocks, the sensor's time and the phone's take turns. */
    @Test fun sensorAndPhoneFiveMinutesApart_eachNewReadingIsOnTop() {
        for (off in listOf(-5 * min, 5 * min, 4 * min + 30_000, 4 * min + 45_000)) for (shake in listOf(5_000L, 40_000L)) {
            start(); val x = Sensor(now, now - 5 * 24 * 60 * min + 20_000); now += off
            for (k in 0 until 60) {
                assertEquals(1, x.live(4.0 + k * 0.1)); assertEquals("$off $shake $k", Glucose.format((4.0 + k * 0.1).toFloat() * 18.0, Glucose.Unit.MGDL), screen().value)
                x.goOn(min + if (k % 2 == 0) shake else -shake)
            }
        }
    }

    // ---------- the storage file is lost ----------

    private val CANNOT_TELL = "This app cannot tell whether a sensor is used on this phone, because its records are missing. If there is none, say so below"
    private val LOST = "Waiting for the sensor. No reading from it is stored on this phone any more"

    /** Opens the app on [p], with the note about the sensor that is really used. */
    private fun open(p: FakePhone, s: ReadingStore) {
        if (s is MemoryStore) store = s
        ReadingRepository.useForTest(s, { now }, { elapsed }, { boot }, SensorNote(p)); p.getDatabasePath("readings.db").writeText("made up")
    }
    private fun send(p: FakePhone, mgdl: Double) = ReceiverFrom(null) { now }.onReceive(p, FakeBroadcast(mgdl, now))

    /** The ways a file can be lost. Missing and empty: Android makes a new one. Damaged: it fails at some use, then the same. */
    private fun lose(p: FakePhone, way: Int, before: MemoryStore) {
        when (way) {
            0 -> { p.getDatabasePath("readings.db").delete(); open(p, MemoryStore()) }
            1 -> { p.getDatabasePath("readings.db").writeText(""); open(p, MemoryStore()) }
            else -> open(p, damagedStore(before, way - 1))
        }
    }

    @Test fun storageLost_sensorUser_anotherAppsNumberOnlyMarked() {
        for (way in 0..14) for (restart in listOf(false, true)) {
            val what = "way $way, phone restarted $restart"; val p = FakePhone(); noon(); val s = MemoryStore(); open(p, s); sensor(50.0); pass(min)
            if (restart) { now += 20_000; elapsed = 20_000; boot++ }
            lose(p, way, s)
            assertEquals(what, LOST, screen().stopped); assertNull(what, screen().value)
            for (k in 1..20) { send(p, 100.0); onlyMarked("$what, $k", "100"); pass(min) }
            val n = SensorNotification(); assertEquals("$LOST. Starting…", n.text(now))
            sensor(49.0); assertNull(what, screen().stopped); assertEquals(what, "49", screen().value); assertEquals("From the sensor", screen().source)
        }
    }

    @Test fun storageLost_anotherAppOnly_staysFullSize() {
        for (way in 0..14) for (restart in listOf(false, true)) {
            val p = FakePhone(); noon(); val s = MemoryStore(); open(p, s); ReadingRepository.readsSensor(false); send(p, 90.0); pass(min)
            if (restart) { now += 20_000; elapsed = 20_000; boot++ }
            lose(p, way, s)
            for (k in 1..20) { send(p, 100.0 + k); assertNull("$way $k", screen().stopped); assertEquals("${100 + k}", screen().value); assertEquals("From another app", screen().source); pass(min) }
        }
    }

    @Test fun storageLostWhileTheAppRuns_theNewReadingIsKept_andTheMarkIsThere() {
        for (own in listOf(true, false)) for (at in 1..40) {
            val p = FakePhone(); noon(); val s = MemoryStore()
            open(p, s); ReadingRepository.readsSensor(own); if (own) sensor(50.0) else send(p, 90.0); pass(16 * min)
            open(p, damagedStore(s, at)); var done = 0
            for (k in 1..3) { ReadingRepository.add(Reading(now, 100.0 + k, null, ReadingSource.ANOTHER_APP)) { done++ }; assertEquals("own $own, $at", "${100 + k}", screen().value); assertEquals("$own $at $k", own, screen().stopped != null); pass(min) }
            assertEquals("told once for each that it is done", 3, done)
        }
    }

    @Test fun storageLost_andTheNoteToo_itAsks_andOneTapEndsIt() {
        for (sign in listOf("settings", "source", "direct", "file")) {
            val p = FakePhone(); noon()
            if (sign == "file") p.getDatabasePath("readings.db").writeText("") else p.getSharedPreferences(sign, 0).edit().putString("x", "y").commit()
            open(p, MemoryStore()); assertEquals(sign, CANNOT_TELL, screen().stopped); assertEquals(LastSensor.Lost.WHETHER_THERE_IS_ONE, ReadingRepository.lastSensor.value!!.lost)
            send(p, 100.0); onlyMarked(sign, "100"); open(p, store); onlyMarked("$sign, opened again", "100")
            ReadingRepository.noSensorAnyMore(); assertNull(screen().stopped); assertEquals("From another app", screen().source)
            open(p, MemoryStore()); send(p, 101.0); assertNull("the answer outlives the file", screen().stopped); assertEquals("101", screen().value)
            sensor(50.0); pass(16 * min); assertTrue(screen().stopped!!.endsWith("16 minutes ago")); open(p, MemoryStore()); assertEquals(LOST, screen().stopped)
        }
    }

    @Test fun storageLost_andTheNoteToo_aSensorThatIsSetUpStillTells() {
        val p = FakePhone(); p.getSharedPreferences("ottai", 0).edit().putString("current_sensor", "MADEUP000000").commit(); noon()
        open(p, MemoryStore()); assertEquals(FIRST, screen().stopped); send(p, 100.0); onlyMarked("set up", "100")
    }

    @Test fun halfOfTheNoteLost_theOtherHalfTells() {
        for (own in listOf(true, false)) for (half in 0..3) {
            val p = FakePhone(); noon(); open(p, MemoryStore()); ReadingRepository.readsSensor(own); if (own) sensor(50.0) else send(p, 90.0)
            val copy = p.filesDir.resolve("sensor_use.txt"); val prefs = p.getSharedPreferences("sensor_use", 0) as MemoryPrefs
            when (half) { 0 -> copy.delete(); 1 -> copy.writeText("\u0000"); 2 -> prefs.map.clear(); 3 -> prefs.map["use"] = 7 }
            open(p, MemoryStore()); assertEquals("$own $half", if (own) LOST else null, screen().stopped)
            assertEquals("both halves are there again", copy.readText(), prefs.map["use"])
        }
    }

    @Test fun storageFromAnOlderVersion_readingsAreKept_andTell() {
        for (own in listOf(true, false)) {
            val p = FakePhone(); p.getDatabasePath("readings.db").writeText("older"); noon()
            open(p, MemoryStore(listOf(Reading(now - 20 * min, 50.0, null, if (own) ReadingSource.SENSOR else ReadingSource.ANOTHER_APP))))
            send(p, 100.0); assertEquals("100", screen().value); assertEquals(if (own) "No reading from the sensor since 11:40, 20 minutes ago" else null, screen().stopped)
            assertEquals(2, store.rows.size); open(p, MemoryStore()); assertEquals(if (own) LOST else null, screen().stopped)
        }
    }

    // ---------- the first start, and a sensor that is set up but has given no reading ----------

    private val FIRST = "Waiting for the first reading from the sensor"
    private val ASK = "Please answer the question below. Until then a number from another app is shown as not checked"
    private val NOT_SURE = "You are not sure whether this phone reads a sensor, so a number from another app is shown as not checked. If there is none, say so below"
    private fun setUp(p: FakePhone, id: String = "MADEUP000001") = OttaiRegistry.saveCurrentSensor(p, id, "made up")
    private fun fullSize(what: String, number: String) { assertNull(what, screen().stopped); assertEquals(what, number, screen().value); assertEquals(what, "From another app", screen().source) }

    @Test fun firstStart_asksOnce_andShowsTheNumberMarkedMeanwhile() {
        for ((answer, says) in listOf(true to FIRST, false to null, null to NOT_SURE)) {
            val p = FakePhone(); noon(); open(p, MemoryStore())
            assertEquals(ASK, screen().stopped); assertEquals(LastSensor.Lost.USER_NOT_ASKED, ReadingRepository.lastSensor.value!!.lost)
            send(p, 100.0); onlyMarked("a reading is not held back by the question", "100")
            pass(min); open(p, store); assertEquals("still not answered", ASK, screen().stopped)
            ReadingRepository.readsSensor(answer)
            for (k in 1..30) {
                send(p, 100.0 + k); assertEquals("$answer", says, screen().stopped); assertEquals("${100 + k}", screen().value)
                if (says == null) fullSize("$answer", "${100 + k}") else onlyMarked("$answer", "${100 + k}")
                pass(min); if (k % 7 == 0) { now += 20_000; elapsed = 20_000; boot++ }; open(p, if (k % 11 == 0) MemoryStore() else store)
                assertFalse("asked once only", ReadingRepository.lastSensor.value?.lost == LastSensor.Lost.USER_NOT_ASKED)
            }
            sensor(50.0); assertNull(screen().stopped); assertEquals("50", screen().value)
        }
    }

    @Test fun notSureOrYes_canStillSayNo() {
        for (answer in listOf(true, null)) {
            val p = FakePhone(); noon(); open(p, MemoryStore()); ReadingRepository.readsSensor(answer); send(p, 100.0); onlyMarked("$answer", "100")
            ReadingRepository.noSensorAnyMore(); fullSize("$answer", "100"); open(p, MemoryStore()); send(p, 101.0); fullSize("$answer, file lost", "101")
        }
    }

    /** From the moment it is set up, by the app's own way of storing it, whatever was noted or answered before. */
    @Test fun sensorSetUp_noReadingYet_anotherAppsNumberIsOnlyMarked() {
        for (before in listOf("no", "not asked", "not sure", "older version")) for (killed in listOf(false, true)) {
            val what = "$before, killed $killed"; val p = FakePhone(); noon()
            if (before == "older version") p.getDatabasePath("readings.db").writeText("older")
            open(p, if (before == "older version") MemoryStore(listOf(Reading(now - 5 * min, 90.0, null, ReadingSource.ANOTHER_APP))) else MemoryStore())
            if (before == "no") ReadingRepository.readsSensor(false); if (before == "not sure") ReadingRepository.readsSensor(null)
            send(p, 100.0); if (before == "no" || before == "older version") fullSize(what, "100")
            setUp(p); if (killed) open(p, store)
            onlyMarked("$what: at once, also for a number that is there already", "100"); assertEquals(what, FIRST, screen().stopped)
            for (k in 1..30) {
                pass(min); send(p, 100.0 + k); onlyMarked("$what $k", "${100 + k}"); assertEquals(FIRST, screen().stopped)
                if (killed && k % 5 == 0) { if (k % 10 == 0) { elapsed = 20_000; boot++ }; open(p, if (k == 25) MemoryStore() else store) }
            }
            assertEquals("$FIRST. Starting…", SensorNotification().text(now))
            sensor(50.0); assertNull(what, screen().stopped); assertEquals("50", screen().value); assertEquals("From the sensor", screen().source)
        }
    }

    @Test fun sensorSetUp_thenTheUserSaysThereIsNone_untilTheNextOneIsSetUp() {
        for (killed in listOf(false, true)) {
            val p = FakePhone(); noon(); open(p, MemoryStore()); setUp(p); send(p, 100.0); onlyMarked("set up", "100")
            ReadingRepository.noSensorAnyMore()
            for (k in 1..20) { fullSize("$killed $k", "${99 + k}"); pass(min); if (killed) open(p, if (k == 10) MemoryStore() else store); send(p, 100.0 + k) }
            setUp(p); if (killed) open(p, store); onlyMarked("the same sensor, set up again", "120")
            ReadingRepository.noSensorAnyMore(); fullSize("no again", "120"); setUp(p, "MADEUP000002"); onlyMarked("another one", "120")
        }
    }

    @Test fun startReadingAgain_afterNoSensor_marksAtOnce() {
        for (hadReadings in listOf(true, false)) for (killed in listOf(false, true)) {
            val what = "readings $hadReadings, killed $killed"; val p = FakePhone(); noon(); open(p, MemoryStore()); setUp(p); if (hadReadings) sensor(50.0)
            pass(60 * min); ReadingRepository.noSensorAnyMore(); send(p, 100.0); fullSize(what, "100")
            now += 20_000; elapsed = 20_000; boot++; open(p, store); send(p, 101.0); fullSize("$what: a restart is no word from the user", "101")
            OttaiRegistry.sensorStartedByTheUser(p); if (killed) open(p, store)
            for (k in 1..20) { onlyMarked("$what $k", "${100 + k}"); pass(min); send(p, 101.0 + k) }
            sensor(52.0); assertNull(screen().stopped); assertEquals("52", screen().value)
            ReadingRepository.noSensorAnyMore(); assertNull("and none again", screen().stopped)
        }
    }

    /** The button and the service cannot run here, so this reads which of the two starts each of them calls. */
    @Test fun startReading_everyTapCountsAsTheUsersWord_aRestartDoesNot() {
        fun source(name: String) = java.io.File("src/main/java/com/aes/gcm/$name").readText()
        val card = source("ui/DirectSensorCard.kt")
        assertTrue(card.contains("SensorService.startByTheUser(")); assertFalse(card.contains("SensorService.start("))
        val service = source("service/SensorService.kt"); val byTheUser = service.substring(service.indexOf("fun startByTheUser(")).substringBefore("fun start(")
        assertTrue(byTheUser.contains("OttaiRegistry.sensorStartedByTheUser(ctx)")); assertTrue(byTheUser.contains(" start(ctx)"))
        val boot = source("service/BootReceiver.kt"); assertTrue(boot.contains("SensorService.start(")); assertFalse(boot.contains("startByTheUser"))
    }

    @Test fun sensorSetUp_afterAnEarlierOneWasGivenUp() {
        val p = FakePhone(); noon(); open(p, MemoryStore()); setUp(p); sensor(50.0); pass(24 * 60 * min); ReadingRepository.noSensorAnyMore(); send(p, 100.0); fullSize("given up", "100")
        setUp(p, "MADEUP000002"); onlyMarked("a new one", "100"); assertEquals("No reading from the sensor since 27 Dec 2026, 12:00, 1 day ago", screen().stopped)
    }

    /** The reviewer's seventh break: when the two halves of the note differ, the one that warns wins, whichever half it is. */
    @Test fun halvesOfTheNoteDiffer_theOneThatWarnsWins() {
        val says = linkedMapOf("SENSOR 0" to LOST, "SET_UP 0" to FIRST, "NOT_SURE 0" to NOT_SURE, "CANNOT_TELL 0" to CANNOT_TELL, "NOT_ASKED 0" to ASK, "SAID_NONE 0" to null, "NONE 0" to null)
        val notes = says.keys.toList()
        for (a in notes) for (b in notes) {
            val p = FakePhone(); noon(); p.getSharedPreferences("sensor_use", 0).edit().putString("use", a).commit(); p.filesDir.resolve("sensor_use.txt").writeText(b)
            open(p, MemoryStore()); val wins = notes[minOf(notes.indexOf(a), notes.indexOf(b))]
            assertEquals("settings $a, file $b", says[wins], screen().stopped)
            send(p, 100.0); if (says[wins] == null) fullSize("$a, $b", "100") else onlyMarked("$a, $b", "100")
            assertEquals("the halves agree again", listOf(wins, wins), listOf(p.getSharedPreferences("sensor_use", 0).getString("use", null), p.filesDir.resolve("sensor_use.txt").readText()))
        }
    }

    @Test fun halvesOfTheNoteDiffer_onHowOftenASensorWasSetUp() {
        for (inFile in listOf(true, false)) {
            val p = FakePhone(); noon(); open(p, MemoryStore()); setUp(p); setUp(p); ReadingRepository.noSensorAnyMore(); assertNull(screen().stopped)
            if (inFile) p.filesDir.resolve("sensor_use.txt").writeText("SAID_NONE 1") else p.getSharedPreferences("sensor_use", 0).edit().putString("use", "SAID_NONE 1").commit()
            open(p, store); assertEquals("the older answer was given before the last sensor", FIRST, screen().stopped)
        }
    }

    // ---------- two breaks of the reviewer that no test had caught ----------

    /** Looks at the screen at the very moment the list of readings changes, not only when all is done. */
    @Test fun atNoMoment_isAnotherAppsNumberThereWithoutItsMark() {
        for (lost in listOf(false, true)) {
            val p = FakePhone(); noon(); open(p, MemoryStore()); sensor(50.0); pass(min); send(p, 100.0)
            val s = store; var looks = 0
            // Nothing of this life is left in memory when the app is started anew, so begin from a phone without a sensor.
            open(FakePhone(), MemoryStore()); ReadingRepository.readsSensor(false); assertNull(ReadingRepository.lastSensor.value)
            now += 16 * min; elapsed += 16 * min
            s.insert(listOf(Reading(now, 100.0, null, ReadingSource.ANOTHER_APP)))
            if (lost) s.rows.values.removeAll { it.source == ReadingSource.SENSOR }
            var without = 0
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
            scope.launch { ReadingRepository.readings.collect { val top = screen(); if (top.value != null) { looks++; if (top.stopped == null) without++ } } }
            try { open(p, s) } finally { scope.cancel() }
            assertTrue("the test did look", looks > 0); assertEquals("without its mark for a moment", 0, without); assertEquals("100", screen().value)
        }
    }

    @Test fun clockSetBack_doesNotSayThatTheLastReadingIsInTheChart() {
        for (closed in listOf(false, true)) for (back in listOf(10 * min, 25 * min)) {
            noon(); start(); broadcast(90.0, now); pass(30 * min); now -= back; if (closed) start(store) else ReadingRepository.checkClock()
            assertTrue("dated earlier than now, so only the changed clock tells", store.rows.lastKey() < now)
            assertNull(screen().value); assertTrue(screen().why!!.endsWith("The next reading will show here."))
        }
        noon(); start(); broadcast(90.0, now); restartPhone(offFor = 5 * min); assertTrue(screen().why!!.endsWith("in the chart below."))
    }

    // ---------- the phone is restarted, the switch is off, and another app is quicker than the sensor ----------

    private val WAITING = "Waiting for the sensor since the phone was restarted"
    private val UNCHECKED = "From another app. Not checked against the sensor."

    /** Another app's number: there, but only under the red message, so in the white box, with its own time. */
    private fun onlyMarked(what: String, number: String) {
        val top = screen()
        assertTrue("$what: a message on top, so the white box and not the full size", top.stopped != null)
        assertEquals(what, number, top.value); assertEquals(what, UNCHECKED, top.source); assertTrue("$what: its own time", top.age!!.startsWith(at(ReadingTime.current(ReadingRepository.readings.value, now, ReadingRepository.currentFrom.value)!!.timeMs) + ", "))
    }

    /** The reviewer's run: a real 50, a restart one minute later, another app says 100. */
    @Test fun phoneRestarted_anotherAppIsQuicker_itsNumberIsOnlyShownAsUnchecked() {
        noon(); settings.choose(false); start(); sensor(50.0); assertEquals("50", screen().value); val last = now
        pass(40_000); restartPhone()
        assertEquals(WAITING, screen().stopped); assertNull(screen().value)
        val n = SensorNotification(); assertEquals("$WAITING. Starting…", n.text(now))
        for (m in 0..20) {
            broadcast(100.0, now); onlyMarked("minute $m", "100")
            assertEquals("minute $m", if (now - last <= 15 * min) WAITING else "No reading from the sensor since 12:00, ${(now - last) / min} minutes ago", screen().stopped)
            if (m < 20) pass(min)
        }
        n.reading(sensor(49.0)!!)
        assertEquals("49", screen().value); assertEquals("From the sensor", screen().source); assertNull(screen().stopped); assertTrue(n.text(now).startsWith("49 mg/dL"))
        broadcast(100.0, now); pass(min); broadcast(100.0, now); assertEquals("the rule from before holds again", "49", screen().value)
    }

    @Test fun phoneRestarted_appKilledAndReopened_theMarkStays() {
        noon(); start(); sensor(50.0); pass(min)
        start(store); broadcast(100.0, now); assertEquals("only the app restarted: the sensor's number stays", "50", screen().value)
        restartPhone()
        for (m in 0..30) { broadcast(100.0 + m, now); start(store); onlyMarked("minute $m", "${100 + m}"); start(store); onlyMarked("minute $m, again", "${100 + m}"); pass(min) }
        restartPhone(); assertNull(screen().value); assertTrue(screen().stopped != null); broadcast(90.0, now); onlyMarked("a second restart", "90")
        sensor(49.0); assertEquals("49", screen().value); start(store); assertEquals("49", screen().value); assertNull(screen().stopped)
    }

    @Test fun phoneRestarted_switchOn_showsDashes() {
        noon(); settings.choose(true); start(); sensor(50.0); pass(min); restartPhone()
        for (m in 0..20) { broadcast(100.0, now); importer(100.0 to now).whenTheAppOpens(); assertNull("minute $m", screen().value); assertTrue(screen().stopped != null); pass(min) }
        sensor(49.0); assertEquals("49", screen().value); assertNull(screen().stopped)
    }

    /** The clock is changed across the restart. The sensor's own time does not change with it. */
    @Test fun phoneRestarted_clockChangedToo_theMarkHolds_andTheSensorWinsAtOnce() {
        for (back in listOf(0L, 11_000L, min, 3 * min, 5 * min, 10 * min, 60 * min, 24 * 60 * min, -min, -3 * min, -5 * min, -10 * min, -60 * min, -24 * 60 * min)) for (wasWrong in listOf(true, false)) {
            val what = "clock ${-back / 1000} s, it was ${if (wasWrong) "wrong and is now right" else "right and is now wrong"}"
            noon(); start(); val x = Sensor(now); if (wasWrong) now += back
            repeat(10) { x.live(50 / 18.0); x.minute() }
            x.goOn(20_000); now -= back; elapsed = 20_000; boot++; start(store)
            assertNull(what, screen().value); assertTrue(what, screen().stopped != null)
            for (k in 0 until 18) { broadcast(100.0, now); onlyMarked("$what, step $k", "100"); if (k % 5 == 4) start(store); x.goOn(10_000) }
            for (k in 0..5) {
                assertEquals(1, x.live(2.7)); assertEquals("$what: the sensor's reading $k", "49", screen().value)
                assertEquals(what, "From the sensor", screen().source); assertNull(what, screen().stopped)
                repeat(6) { broadcast(100.0, now); assertEquals(what, "49", screen().value); if (it == 3) start(store); assertEquals("$what, app opened again", "49", screen().value); x.goOn(10_000) }
            }
        }
    }

    /** The sensor's time can be behind the clock by up to 5 minutes. A reading stored before the restart can then be dated later than the first new one. */
    @Test fun phoneRestarted_theSensorsFirstReadingIsDatedALittleBack_andStillWins() {
        for (another in listOf(true, false)) for (behind in listOf(0L, 3 * min, 5 * min)) {
            noon(); start(); sensor(150.0); pass(min); restartPhone()
            if (another) { broadcast(100.0, now); onlyMarked("behind $behind", "100"); pass(20_000) }
            sensor(50.0, now - behind)
            assertEquals("behind $behind", "50", screen().value); assertEquals("From the sensor", screen().source); assertNull(screen().stopped)
            start(store); assertEquals("behind $behind, app opened again", "50", screen().value)
        }
    }

    /** 100 every 10 seconds over a real 50, with a restart of the phone in the middle. */
    @Test fun madeUpHundredEveryTenSeconds_withARestartInTheMiddle_isNeverTheMainNumber() {
        for (way in 0..1) for (quiet in listOf(0L, min, 7 * min)) {
            noon(); start()
            for (step in 0 until 6 * 60) {
                if (step == 180) restartPhone()
                if (step % 6 == 0 && (step < 180 || step * 10_000L >= 180 * 10_000L + quiet)) sensor(50.0)
                if (way == 0) broadcast(100.0, now) else importer(100.0 to now).whenTheAppOpens()
                val top = screen()
                if (top.value != "50") {
                    assertTrue("way $way, step $step", step >= 180 && step * 10_000L < 180 * 10_000L + quiet)
                    assertEquals(WAITING, top.stopped)
                    // An import can hold readings dated by the clock as it was, so for 5 minutes it gives no number at all.
                    if (way == 1 && top.value == null) { pass(10_000); continue }
                    assertEquals("100", top.value); assertTrue(top.source!!.endsWith(". Not checked against the sensor."))
                } else { assertNull(top.stopped); assertEquals("From the sensor", top.source) }
                pass(10_000)
            }
        }
    }

    @Test fun phoneRestarted_anotherAppOnly_staysFullSize() {
        for (back in listOf(0L, 5 * min, 60 * min, -5 * min, -60 * min)) {
            noon(); start(); repeat(5) { broadcast(120.0, now); pass(min) }; restartPhone(clockBack = back)
            assertNull(screen().stopped)
            for (m in 0..20) { broadcast(100.0 + m, now); if (m % 3 == 2) start(store); val top = screen(); assertEquals("${100 + m}", top.value); assertNull("back $back, minute $m", top.stopped); assertEquals("From another app", top.source); assertEquals("just now", top.age); pass(min) }
        }
        // The same for someone who has said that no sensor is used any more.
        noon(); start(); sensor(50.0); ReadingRepository.noSensorAnyMore(); pass(min); restartPhone(); broadcast(100.0, now)
        assertEquals("100", screen().value); assertEquals("From another app", screen().source); assertNull(screen().stopped)
    }

    @Test fun phoneRestarted_dashesSayWhereTheLastReadingIs() {
        val inChart = "The last reading is in the chart below"
        for (own in listOf(true, false)) for ((off, end) in listOf(0L to "$inChart.", 2 * 60 * min to "$inChart.", 5 * 60 * min to "$inChart, under 8h.", 10 * 60 * min to "$inChart, under 12h.", 20 * 60 * min to "$inChart, under 24h.", 30 * 60 * min to null)) {
            noon(); start(); if (own) sensor(50.0) else broadcast(50.0, now); restartPhone(offFor = off)
            val why = screen().why!!
            assertNull(screen().value); if (end == null) assertFalse(why, "chart" in why) else assertTrue(why, why.endsWith(". $end"))
            if (end != null) assertEquals("it is there", 50.0, period(if (off < 3 * 60 * min) 3 else end.filter { it.isDigit() }.toInt()).used.single().mgdl, 0.0)
        }
        // Set back as well: the last one is dated later than now and is not in the chart. An older one is not called the last.
        noon(); start(); sensor(60.0); pass(4 * min); sensor(50.0); restartPhone(clockBack = 3 * min)
        assertFalse(screen().why!!, "chart" in screen().why!!); assertEquals(listOf(60.0), period(3).used.map { it.mgdl })
    }

    // ---------- the picture Android keeps for its list of recent apps ----------

    private class FakeScreen : android.app.Activity() {
        val told = ArrayList<Boolean>()
        override fun setRecentsScreenshotEnabled(enabled: Boolean) { told += enabled }
    }

    @Test fun recentApps_androidIsToldToKeepNoPicture_onEveryVersion() {
        for (sdk in 26..40) {
            val screen = FakeScreen(); var secured = 0
            keepNoPicture(screen, sdk) { secured++ }
            assertEquals("Android API $sdk", if (sdk >= 33) listOf(false) else emptyList<Boolean>(), screen.told); assertEquals("Android API $sdk", if (sdk >= 33) 0 else 1, secured)
        }
    }

    /** The screen itself cannot be started in these tests, so its source is read: asked before anything is drawn, and there is no other screen. */
    @Test fun recentApps_theOnlyScreenAsksForIt_beforeAnythingIsDrawn() {
        val code = java.io.File("src/main/java/com/aes/gcm/ui/MainActivity.kt").readText()
        val asks = code.indexOf("keepNoPicture(this) { window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE) }")
        assertTrue(asks > 0); assertTrue(asks < code.indexOf("setContent {"))
        assertEquals(1, Regex("<activity[ \\n]").findAll(java.io.File("src/main/AndroidManifest.xml").readText()).count())
        assertEquals("nothing takes it back", 0, java.io.File("src/main/java").walk().filter { it.extension == "kt" }.sumOf { f -> Regex("clearFlags|setRecentsScreenshotEnabled\\(true").findAll(f.readText()).count() })
    }

    // ---------- the notice about wrongly dated readings can be hidden ----------

    @Test fun wronglyDated_theNoticeCanBeHidden_theListStays_andNothingIsDeleted() {
        fun said() = notices(SourceCheck.State.ON, ReadingRepository.ahead.value)
        fun list() = asideLines(ReadingRepository.ahead.value, Glucose.Unit.MGDL)
        start(Reading(now + year, 100.0, null, ReadingSource.IMPORTED), Reading(now + 60 * min, 90.0, null, ReadingSource.SENSOR), Reading(now - 5 * min, 80.0, null, ReadingSource.SENSOR))
        assertEquals(2, said().size); assertTrue(canHide(ReadingRepository.ahead.value))
        assertTrue(list()[0].what.endsWith("90 mg/dL · From the sensor")); assertTrue(list()[1].what.endsWith("100 mg/dL · Imported")); val before = list()
        ReadingRepository.hideWronglyDated()
        assertEquals(emptyList<String>(), said()); assertFalse(canHide(ReadingRepository.ahead.value)); assertEquals("the list stays", before, list())
        assertEquals(2, store.rows.size); assertEquals(1, store.aside.size)
        start(store); assertEquals("hidden after the app is opened again", emptyList<String>(), said()); assertEquals(before, list())
        // One more brings the notice back.
        store.rows[now + 2 * year] = Reading(now + 2 * year, 70.0, null, ReadingSource.IMPORTED); start(store)
        assertTrue(said().single().startsWith("2 stored readings were set aside")); assertEquals(3, list().size)
        ReadingRepository.hideWronglyDated(); assertEquals(emptyList<String>(), said())
        // The sensor's comes by itself when the clock gets there, hidden or not.
        pass(61 * min); start(store); assertEquals(2, list().size); assertTrue(ReadingRepository.readings.value.any { it.mgdl == 90.0 })
    }

    @Test fun wronglyDated_hidingDoesNotHideThatTheClockIsWrongNow() {
        val truth = now; now -= 60 * min; start(); Sensor(truth).live(5.0); broadcast(100.0, now + 60 * min)
        ReadingRepository.hideWronglyDated()
        val said = notices(SourceCheck.State.ON, ReadingRepository.ahead.value)
        assertTrue(said.any { "disagree by about 60 minutes" in it }); assertTrue(said.any { "not accepted" in it })
    }

    // ---------- how much of the day a figure rests on ----------

    @Test fun timeInRange_saysHowMuchOfTheDayItRestsOn() {
        fun text() = coveredText(today().used, now)
        noon(); start(); assertNull(text())
        sensor(100.0); assertEquals("one reading says 100% in range", 100, Glucose.stats(today().used).tirPercent); assertEquals("From readings covering less than 1% of the day so far", text())
        pass(60 * min); assertEquals("15 minutes of 13 hours", "From readings covering 1% of the day so far", text())
        // Readings each minute for 6 hours, up to 18:00, with another app on top: only what the figure uses counts.
        noon(); start(); repeat(360) { sensor(100.0 + it % 7); pass(min) }; assertEquals("From readings covering 33% of the day so far", text())
        for (k in 0..300) { broadcast(100.0, now); pass(min) }
        assertEquals("the sensor's 6 hours and 14 minutes of 23 hours and 1", "From readings covering 27% of the day so far", text())
        // Each 5 minutes from midnight: all of it. Yesterday's do not count.
        noon(); now -= 13 * 60 * min; start(); repeat(13 * 12) { sensor(100.0); pass(5 * min) }; assertEquals("From readings covering 100% of the day so far", text())
    }

    @Test fun covered_isNeverMoreThanThereIs() {
        val day = 24 * 60 * min
        assertEquals("gaps count for 15 minutes only", 25, Glucose.coveredPercent((0 until 24L).map { Reading(it * 60 * min, 100.0) }, 0L, day))
        assertEquals("rounded down", 99, Glucose.coveredPercent(listOf(Reading(1L, 1.0), Reading(10 * min, 1.0)), 0L, 20 * min))
        assertEquals("in any order, twice the same", 50, Glucose.coveredPercent(listOf(Reading(20 * min, 1.0), Reading(0L, 1.0), Reading(0L, 1.0)), 0L, 60 * min))
        assertNull(Glucose.coveredPercent(emptyList(), 0L, day)); assertNull(Glucose.coveredPercent(listOf(Reading(5L, 1.0)), 5L, 5L))
    }

    // ---------- small corrections of the clock, time zones and daylight saving ----------

    private val sec = 1_000L
    private fun nothingWasTakenAway(what: String, stored: Int) {
        val a = ReadingRepository.ahead.value
        assertEquals(what, 0, a.setAside); assertEquals(what, 0, a.waiting); assertEquals(what, 0, a.refused); assertEquals(what, stored, store.rows.size)
        assertEquals("$what: no message", emptyList<String>(), notices(SourceCheck.State.ON, a).filter { "disagree" !in it })
    }

    @Test fun clockCorrectedBack_anotherAppOnly_keepsItsLastReadingInPlace() {
        for (back in listOf(5 * sec, 11 * sec, min, 3 * min, 5 * min)) for (every in listOf(1, 5)) for (since in listOf(0L, 20 * sec, 50 * sec)) for (closed in listOf(false, true)) {
            val what = "back ${back / sec} s, a reading every $every min, ${since / sec} s ago, app closed: $closed"
            start(); repeat(12) { broadcast(100.0 + it, now); if (it < 11) pass(every * min) }
            pass(since); now -= back; if (closed) start(store) else ReadingRepository.checkClock()
            if (back > 10 * sec || since >= back) { assertEquals(what, "111", screen().value); assertEquals(what, ageText(since), screen().age) }
            nothingWasTakenAway(what, 12)
            pass(every * min - since); broadcast(120.0, now); assertEquals("$what: the next one shows at once", "120", screen().value)
            start(store); assertEquals("$what: after a restart too", "120", screen().value); nothingWasTakenAway(what, 13)
            assertEquals("$what: in their order", (100..111).map { it.toDouble() } + 120.0, store.rows.values.map { it.mgdl })
        }
    }

    @Test fun clockCorrectedBack_sensorUser_keepsTheLastReadingInPlace() {
        for (back in listOf(11 * sec, min, 3 * min, 5 * min)) for (wasFast in listOf(true, false)) for (closed in listOf(false, true)) {
            val what = "back ${back / sec} s, app closed: $closed, the clock was ${if (wasFast) "fast and is now right" else "right and is now slow"}"
            start(); val x = Sensor(now); if (wasFast) now += back
            repeat(12) { x.live(4.0 + it * 0.1); if (it < 11) x.minute() }
            now -= back; if (closed) start(store) else ReadingRepository.checkClock()
            assertEquals(what, Glucose.format(5.1f * 18.0, Glucose.Unit.MGDL), screen().value); assertEquals(what, "From the sensor", screen().source)
            nothingWasTakenAway(what, 12)
            x.minute(); assertEquals(1, x.live(3.0)); assertEquals("$what: the next one shows at once", "54", screen().value)
            start(store); assertEquals("$what: after a restart too", "54", screen().value); nothingWasTakenAway(what, 13)
        }
    }

    @Test fun timeZoneAndDaylightSaving_changeNothing() {
        val was = java.util.TimeZone.getDefault()
        try {
            // Sydney goes back an hour on 5 April 2026 at 3:00 (16:00 UTC the day before), and forward on 4 October at 2:00.
            for (at in listOf(1_775_318_400_000L, 1_791_043_200_000L)) for (own in listOf(true, false)) for (travel in listOf("Australia/Sydney", "Africa/Cairo", "America/Los_Angeles")) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Australia/Sydney"))
                now = at - 10 * min; start(); val x = Sensor(now)
                for (k in 0 until 20) {
                    if (k == 10) { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(travel)); ReadingRepository.checkClock(); assertTrue(screen().value != null) }
                    if (own) x.live(4.0 + k * 0.1) else broadcast(72.0 + k, now)
                    assertEquals("$travel $k", if (own) Glucose.format((4.0 + k * 0.1).toFloat() * 18.0, Glucose.Unit.MGDL) else "${72 + k}", screen().value)
                    x.minute()
                }
                nothingWasTakenAway("$travel, sensor $own", 20)
            }
        } finally { java.util.TimeZone.setDefault(was) }
    }

    @Test fun clockSetBackAnHour_thenAMinute_doesNotMakeOldReadingsCurrentAgain() {
        for (own in listOf(true, false)) {
            start(); val x = Sensor(now); repeat(90) { if (own) x.live(4.0) else broadcast(72.0, now); x.minute() }
            now -= 60 * min; ReadingRepository.checkClock(); assertNull(screen().value)
            now -= min; ReadingRepository.checkClock()
            for (k in 0..40) { assertNull("sensor $own, $k", screen().value); pass(10 * sec); ReadingRepository.checkClock() }
        }
    }

    @Test fun clockSetBackAnHour_stillShowsNoOldReadingAsCurrent() {
        start(); repeat(90) { broadcast(100.0 + it, now); pass(min) }
        now -= 60 * min; ReadingRepository.checkClock()
        assertNull(screen().value); pass(min); broadcast(80.0, now); assertEquals("80", screen().value)
        for (k in 1..12) { pass(30 * sec); assertEquals("80", screen().value) }
        assertEquals("of 59 later ones, those up to 5 minutes later stay stored", 54, ReadingRepository.ahead.value.setAside)
    }

    @Test fun historyFromTheSensor_afterTheClockWasSetBack_keepsEveryRecordAndItsSpacing() {
        for (off in listOf(0, 1, 2, 3, 5, 10, 60)) {
            start(); val x = Sensor(now); x.live(5.0); repeat(30) { x.minute() }; now -= off * min
            x.live(3.0); val n = x.number()
            assertEquals(29, x.send(false, *(1..29).map { n - 30 + it to 4.0 }.toTypedArray()))
            val back = store.rows.values.filter { Glucose.format(it.mgdl, Glucose.Unit.MGDL) == "72" }.map { it.timeMs }
            assertEquals("clock -$off", 29, back.size); assertTrue(back.zipWithNext().all { (a, b) -> b - a in (min - 5)..(min + 5) }); assertTrue(back.max() <= now)
            assertEquals("54", screen().value)
        }
    }

    @Test fun warmup_isNotProlongedByAClockThatIsBehind_andStillHolds() {
        val truth = now; now -= 60 * min; start()
        assertEquals("running for 40 minutes: shown", 1, Sensor(truth, truth - 40 * min).live(5.0))
        now = truth; start()
        assertEquals("running for 5 minutes: not shown, as before", 0, Sensor(truth, truth - 5 * min).live(5.0))
    }

    @Test fun aReadingTakenWhileTheClockWasFast_neverPassesForTheCurrentOneLater() {
        val x = Sensor(now); now += 60 * min; start(); repeat(30) { x.live(10.0); x.minute() }
        now -= 60 * min; ReadingRepository.checkClock(); assertNull(screen().value)
        assertTrue(notices(SourceCheck.State.ON, ReadingRepository.ahead.value).any { it.startsWith("30 readings from the sensor are dated later") })
        pass(75 * min); start(store); assertNull("dated 1 minute ago, taken 90 minutes ago", screen().value); assertEquals(30, store.rows.size)
    }

    // ---------- a fresh sensor reading always wins ----------

    /** A real 50 from the sensor every [everyMin] minutes and a made-up 100 every 10 seconds, looked at every 10 seconds. */
    private fun hundredEveryTenSeconds(everyMin: Int, send: (Long) -> Unit) {
        for (step in 0 until 6 * 60) {
            if (step % (6 * everyMin) == 0) sensor(50.0)
            send(now)
            assertEquals("nothing was refused, so the test is a real one", 0, ReadingRepository.ahead.value.refused)
            assertEquals("after ${step * 10} s", "50", screen().value)
            assertEquals("From the sensor", screen().source)
            pass(10_000)
        }
    }

    @Test fun madeUpHundredEveryTenSeconds_neverReplacesTheSensor_byBroadcast() { for (m in listOf(1, 5, 15)) { start(); hundredEveryTenSeconds(m) { broadcast(100.0, it) } } }

    @Test fun madeUpHundredEveryTenSeconds_neverReplacesTheSensor_byImport() { for (m in listOf(1, 5)) { start(); hundredEveryTenSeconds(m) { importer(100.0 to it).whenTheAppOpens() } } }

    // ---------- the figures ----------

    private fun period(hours: Int) = Basis(ReadingRepository.readings.value.filter { it.timeMs in (now - hours * 60 * min)..now })
    private fun today() = Basis(Glucose.today(ReadingRepository.readings.value, now))
    private fun average(b: Basis) = b.used.map { it.mgdl }.average()

    /** The reviewer's stream: the sensor falls below the range and back, while another source says 100 every 10 seconds. */
    @Test fun madeUpHundredEveryTenSeconds_isInNoFigure() {
        now = now / (24 * 60 * min) * (24 * 60 * min) + 12 * 60 * min + 4 * 60 * min; val at = now // well inside one day, in most zones
        for (everyMin in listOf(1, 5, 15)) for (way in 0..2) {
            fun run(withStream: Boolean): Triple<Glucose.RangeStats, Double, List<Pair<Long, Double>>> {
                now = at; start()
                for (step in 0 until 6 * 60) {
                    if (withStream && way == 0) broadcast(100.0, now)
                    if (withStream && way == 1) importer(100.0 to now).whenTheAppOpens()
                    if (withStream && way == 2) { broadcast(100.0, now); importer(100.0 to now - 4_000).whenTheAppOpens() }
                    if (step % (6 * everyMin) == 0) sensor(50.0 + step / 6)
                    pass(10_000)
                }
                if (withStream) assertTrue("the stream did get in", today().leftOut.isNotEmpty())
                return Triple(Glucose.stats(today().used), average(today()), period(3).used.map { it.timeMs to it.mgdl })
            }
            assertEquals("every $everyMin min, way $way", run(false), run(true))
            assertTrue(today().note!!.startsWith("From the sensor. ")); assertTrue(today().note!!.endsWith("from other sources left out."))
        }
    }

    @Test fun figuresWithoutTheSensor_sayWhatTheyRestOn() {
        assertNull(today().note)
        broadcast(100.0, now); assertEquals("Rests on readings from another app, not on the sensor", today().note); assertEquals(1, today().used.size)
        start(); importer(100.0 to now).whenTheAppOpens(); assertEquals("Rests on imported readings, not on the sensor", today().note)
        pass(60_000); broadcast(100.0, now); assertEquals("Rests on readings from other sources, not on the sensor", today().note)
        sensor(50.0); assertEquals(listOf(50.0), today().used.map { it.mgdl }); assertEquals("From the sensor. 1 reading from other sources left out.", today().note)
    }

    @Test fun eachPeriod_goesByItsOwnReadings() {
        sensor(50.0); pass(5 * 60 * min); broadcast(100.0, now)
        assertEquals("the last 3 hours hold no sensor reading", listOf(100.0), period(3).used.map { it.mgdl }); assertFalse(period(3).restsOnSensor)
        assertEquals("the last 8 hours do", listOf(50.0), period(8).used.map { it.mgdl })
    }

    @Test fun anotherApp_isUsedOnlyWhenTheSensorReadingIsStale_andIsLabelled() {
        sensor(50.0); pass(15 * min); broadcast(100.0, now)
        assertEquals("15 minutes old is still fresh, as everywhere in the app", "50", screen().value)
        pass(1); assertEquals("100", screen().value); assertEquals("From another app. Not checked against the sensor.", screen().source)
        sensor(49.0); assertEquals("49", screen().value); assertEquals("From the sensor", screen().source)
    }

    @Test fun madeUpReadingJustBeforeTheSensor_doesNotKeepItOut() {
        broadcast(100.0, now); pass(10_000); sensor(50.0); assertEquals("50", screen().value); assertEquals(1, store.rows.size)
    }

    // ---------- a wrong clock, in either direction ----------

    @Test fun clockAhead_showsNoOldReadingAsCurrent_andDeletesNothing() {
        start(Reading(now - 60 * min, 80.0, null, ReadingSource.SENSOR), Reading(now, 90.0, null, ReadingSource.SENSOR))
        now += year; ReadingRepository.checkClock()
        assertNull(screen().value); pass(5_000)
        now -= year; ReadingRepository.checkClock()
        assertNull("how old it is cannot be told", screen().value); assertTrue(screen().why!!.startsWith("The phone was restarted or its clock was changed"))
        assertEquals(2, store.rows.size); sensor(91.0); assertEquals("91", screen().value); assertNull(screen().why)
    }

    /** The reviewer's case: 51 stored readings, the clock a year ahead, one new reading, a restart. */
    @Test fun clockAhead_aNewReading_andARestart_deleteNothing() {
        for (ahead in listOf(60 * min, 91 * 24 * 60 * min, year, 10 * year)) {
            val s = MemoryStore((0..50L).map { Reading(now - it * min, 60.0, null, ReadingSource.SENSOR) }); start(s)
            now += ahead; ReadingRepository.checkClock(); sensor(50.0); assertEquals("50", screen().value)
            repeat(3) { start(s); pass(min); sensor(50.0) }
            assertEquals(51, s.rows.values.count { it.mgdl == 60.0 })
            now -= ahead; start(s); sensor(49.0)
            assertEquals("49", screen().value); assertEquals(51, s.rows.values.count { it.mgdl == 60.0 })
        }
    }

    @Test fun cleanUp_keepsNinetyDaysOfReadings_andStillDeletesOlderOnes() {
        val day = 24 * 60 * min
        val s = MemoryStore((0..120L).map { Reading(now - it * day, 60.0, null, ReadingSource.SENSOR) }); start(s)
        assertEquals(98, s.rows.size); assertTrue(s.rows.firstKey() == now - 97 * day)
        // ninety days of readings, then a clock a year ahead with a reading on each of 7 wrong days
        val full = MemoryStore((0..90L).map { Reading(now - it * day, 60.0, null, ReadingSource.SENSOR) }); start(full)
        now += year; repeat(7) { start(full); sensor(50.0); start(full); pass(day) }
        assertEquals(91, full.rows.values.count { it.mgdl == 60.0 })
        val sparse = MemoryStore((0..60L).map { Reading(now - it * 7 * day, 60.0) }); start(sparse)
        assertEquals("too few days with readings to prove that time has passed", 61, sparse.rows.size)
    }

    @Test fun clockBehind_setsAside_tells_andTheUserCanPutBack() {
        start(Reading(now, 90.0, null, ReadingSource.ANOTHER_APP))
        now -= 60 * min; ReadingRepository.checkClock()
        assertNull(screen().value); asideIs(1, 0)
        now += 60 * min; ReadingRepository.checkClock()
        asideIs(1, 1) // not put back by itself
        ReadingRepository.putBack()
        assertNull("its date is in doubt", screen().value); asideIs(0, 0)
        assertEquals("it is in the chart again", listOf(90.0), ReadingRepository.readings.value.map { it.mgdl })
    }

    /** Two days of real readings of 180, one a minute. Then the clock is set back a day, and the sensor says 50. */
    private fun clockSetBackADay(restart: Boolean) {
        val s = MemoryStore((0..2880L).map { Reading(now - it * min, 180.0, null, ReadingSource.SENSOR) }); start(s)
        assertEquals("180", screen().value)
        now -= 24 * 60 * min - 10_000
        if (restart) { elapsed = 5_000; boot++; start(s) } else ReadingRepository.checkClock()
        assertNull("yesterday's reading is not the current one", screen().value)
        for (step in 0 until 30) {
            if (step % 6 == 0) sensor(50.0)
            assertEquals("after ${step * 10} s", "50", screen().value); pass(10_000)
        }
        assertTrue(ReadingRepository.ahead.value.waiting > 0); assertEquals("sensor readings are never set aside", 0, ReadingRepository.ahead.value.setAside)
        now += 24 * 60 * min - 10_000; ReadingRepository.checkClock()
        assertEquals("back in the chart without a tap", 2881, ReadingRepository.readings.value.count { it.mgdl == 180.0 })
        assertEquals("no real reading is lost", 2881, store.rows.values.count { it.mgdl == 180.0 })
    }

    @Test fun clockSetBack_whileTheAppRuns() = clockSetBackADay(restart = false)
    @Test fun clockSetBack_beforeTheAppStarts() = clockSetBackADay(restart = true)

    @Test fun putBack_leavesAReadingThatIsStillAhead() {
        start(Reading(now + year, 100.0)); ReadingRepository.putBack()
        assertNull(screen().value); assertEquals(1, ReadingRepository.ahead.value.setAside)
    }

    @Test fun ageOfALaterReading_isNeverJustNow() {
        assertNull(shown(listOf(Reading(now + 1, 100.0)), now, Glucose.Unit.MGDL).value)
        assertTrue(ReadingTime.isStale(Reading(now + 1, 100.0), now)); assertTrue(ReadingTime.isStale(null, now))
        assertFalse(ReadingTime.isStale(Reading(now, 100.0), now)); assertTrue(ReadingTime.isStale(Reading(now - 15 * min - 1, 100.0), now))
        assertEquals(0, Glucose.today(listOf(Reading(now + 1, 100.0)), now).size)
    }

    // ---------- the switch, at the real ways in ----------

    @Test fun off_broadcastGetsIn_andIsLabelled() {
        broadcast(110.0, now)
        assertEquals("110", screen().value); assertEquals("From another app", screen().source)
        assertEquals("Readings from other apps on this phone are being accepted.", notices(settings.state, ReadingRepository.ahead.value).single())
    }

    @Test fun off_importGetsIn_andIsLabelled() {
        importer(110.0 to now).whenTheAppOpens()
        assertEquals("110", screen().value); assertEquals("Imported", screen().source)
    }

    @Test fun on_nothingGetsInUnlessAllowed_andNothingElseIsStored() {
        settings.choose(true)
        broadcast(110.0, now); broadcast(110.0, now, "org.example.other")
        assertNull(screen().value); assertNull(phone.prefs[XdripBroadcastReceiver.SOURCE_PREFS])
        assertEquals(2, settings.refused); assertEquals("org.example.other", settings.refusedApp)
        settings.allow("org.example.other"); broadcast(111.0, now, "org.example.other")
        assertEquals("111", screen().value)
    }

    @Test fun on_importDoesNotRun_byItselfOrByTheButton() {
        settings.choose(true); var asked = 0
        val i = HistoryImport({ settings.state == SourceCheck.State.OFF }) { asked++; Result.success(JugglucoHistory.Import(listOf(Reading(now, 110.0)), emptyList())) }
        i.whenTheAppOpens(); assertTrue(i.byTheButton().startsWith("Not imported"))
        assertEquals(0, asked); assertNull(screen().value)
    }

    @Test fun turnedOnWhileAnImportRuns_storesNothing() {
        val i = HistoryImport({ settings.state == SourceCheck.State.OFF }) { settings.choose(true); Result.success(JugglucoHistory.Import(listOf(Reading(now, 110.0)), emptyList())) }
        i.whenTheAppOpens(); assertNull(screen().value)
        settings.choose(false); assertTrue(i.byTheButton().startsWith("Not imported")); assertNull(screen().value)
    }

    @Test fun lostOrDamagedSetting_isClosed_andSaysSo() {
        val prefs = phone.getSharedPreferences("source_check", 0) as MemoryPrefs; val copy = phone.filesDir.resolve("source_check.txt")
        for (choice in listOf(true, false)) for (damage in listOf<() -> Unit>({ prefs.map.clear() }, { copy.delete() }, { prefs.map["state"] = 7 }, { copy.writeText("\u0000\u0000") })) {
            settings.choose(choice); damage()
            assertEquals(SourceCheck.State.UNREADABLE, settings.state)
            broadcast(110.0, now); importer(110.0 to now).whenTheAppOpens()
            assertNull(screen().value)
            assertTrue(notices(settings.state, ReadingRepository.ahead.value).first().contains("could not be read"))
        }
        settings.choose(false); assertEquals(SourceCheck.State.OFF, settings.state)
        sensor(50.0); assertEquals("50", screen().value)
    }

    @Test fun sensor_isNeverRefusedByTheSwitch() { settings.choose(true); sensor(50.0); assertEquals("50", screen().value) }

    @Test fun wrongAction_isIgnored() {
        ReceiverFrom(null) { now }.onReceive(phone, FakeBroadcast(110.0, now, "org.example.OTHER")); assertNull(screen().value)
    }
}
