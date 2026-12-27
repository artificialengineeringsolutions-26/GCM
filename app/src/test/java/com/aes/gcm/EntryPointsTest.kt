package com.aes.gcm

import com.aes.gcm.data.Glucose
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.data.ReadingTime
import com.aes.gcm.ottai.OttaiSample
import com.aes.gcm.source.DirectSensor
import com.aes.gcm.source.HistoryImport
import com.aes.gcm.source.JugglucoHistory
import com.aes.gcm.source.SourceCheck
import com.aes.gcm.source.XdripBroadcastReceiver
import com.aes.gcm.ui.asideLines
import com.aes.gcm.ui.notices
import com.aes.gcm.ui.shown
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
    private lateinit var store: MemoryStore
    private val phone = FakePhone()
    private val settings = SourceCheck.Settings(phone)

    @Before
    fun fresh() = start()

    private fun start(vararg stored: Reading) = start(MemoryStore(stored.toList()))
    private fun start(s: MemoryStore) { store = s; ReadingRepository.useForTest(s, { now }, { elapsed }) }
    private fun pass(ms: Long) { now += ms; elapsed += ms }
    private fun screen() = shown(ReadingRepository.readings.value, now, Glucose.Unit.MGDL, ReadingRepository.currentFrom.value)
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
        start(Reading(now + 24 * 60 * min, 100.0, null, ReadingSource.IMPORTED), Reading(now + 48 * 60 * min, 90.0, null, ReadingSource.SENSOR))
        val lines = asideLines(ReadingRepository.ahead.value, Glucose.Unit.MGDL, java.util.TimeZone.getTimeZone("UTC"))
        assertEquals(listOf("28 Dec 2026, 3:00 · 100 mg/dL · Imported", "29 Dec 2026, 3:00 · 90 mg/dL · From the sensor"), lines.map { it.what })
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

    @Test fun futureReading_byTheSensor() { assertNull(sensor(100.0, now + 60 * min)); realOnesStayOnScreen(1, 0) }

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

    @Test fun anotherApp_isUsedOnlyWhenTheSensorReadingIsStale_andIsLabelled() {
        sensor(50.0); pass(15 * min); broadcast(100.0, now)
        assertEquals("15 minutes old is still fresh, as everywhere in the app", "50", screen().value)
        pass(1); assertEquals("100", screen().value); assertEquals("From another app", screen().source)
        sensor(49.0); assertEquals("49", screen().value); assertEquals("From the sensor", screen().source)
    }

    @Test fun madeUpReadingJustBeforeTheSensor_doesNotKeepItOut() {
        broadcast(100.0, now); pass(10_000); sensor(50.0); assertEquals("50", screen().value); assertEquals(1, store.rows.size)
    }

    // ---------- a wrong clock, in either direction ----------

    @Test fun clockAhead_showsNoOldReadingAsCurrent_andDeletesNothing() {
        start(Reading(now - 60 * min, 80.0, null, ReadingSource.SENSOR), Reading(now, 90.0, null, ReadingSource.SENSOR))
        now += year; ReadingRepository.checkClock()
        assertNull(screen().value)
        now -= year; ReadingRepository.checkClock()
        assertEquals("90", screen().value); assertEquals(2, store.rows.size)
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
        start(Reading(now, 90.0, null, ReadingSource.SENSOR))
        now -= 60 * min; ReadingRepository.checkClock()
        assertNull(screen().value); asideIs(1, 0)
        now += 60 * min; ReadingRepository.checkClock()
        asideIs(1, 1) // not put back by itself
        ReadingRepository.putBack()
        assertEquals("90", screen().value); asideIs(0, 0)
    }

    /** Two days of real readings of 180, one a minute. Then the clock is set back a day, and the sensor says 50. */
    private fun clockSetBackADay(restart: Boolean) {
        val s = MemoryStore((0..2880L).map { Reading(now - it * min, 180.0, null, ReadingSource.SENSOR) }); start(s)
        assertEquals("180", screen().value)
        now -= 24 * 60 * min - 10_000
        if (restart) { elapsed = 5_000; start(s) } else ReadingRepository.checkClock()
        assertNull("yesterday's reading is not the current one", screen().value)
        for (step in 0 until 30) {
            if (step % 6 == 0) sensor(50.0)
            assertEquals("after ${step * 10} s", "50", screen().value); pass(10_000)
        }
        now += 24 * 60 * min - 10_000; ReadingRepository.checkClock(); ReadingRepository.putBack()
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
