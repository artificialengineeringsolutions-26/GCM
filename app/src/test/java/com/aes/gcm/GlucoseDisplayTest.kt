package com.aes.gcm

import com.aes.gcm.data.Glucose
import com.aes.gcm.data.Reading
import java.util.Calendar
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * Pins what the home screen shows for a given list of readings: trend arrows, the unit
 * conversion, Time in Range and the "today" window. Simulated readings only.
 */
class GlucoseDisplayTest {

    private lateinit var savedZone: TimeZone

    @Before fun fixZone() {
        savedZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Australia/Brisbane"))
    }

    @After fun restoreZone() {
        TimeZone.setDefault(savedZone)
    }

    @Test fun arrow_everyXdripTrendNameHasItsArrow() {
        assertEquals("⇈", Glucose.arrow("DoubleUp"))
        assertEquals("↑", Glucose.arrow("SingleUp"))
        assertEquals("↗", Glucose.arrow("FortyFiveUp"))
        assertEquals("→", Glucose.arrow("Flat"))
        assertEquals("↘", Glucose.arrow("FortyFiveDown"))
        assertEquals("↓", Glucose.arrow("SingleDown"))
        assertEquals("⇊", Glucose.arrow("DoubleDown"))
    }

    @Test fun arrow_unknownTrendShowsNoArrowRatherThanAWrongOne() {
        assertEquals("", Glucose.arrow(null))
        assertEquals("", Glucose.arrow(""))
        assertEquals("", Glucose.arrow("NONE"))
        assertEquals("", Glucose.arrow("NOT COMPUTABLE"))
        assertEquals("", Glucose.arrow("flat")) // names are case-sensitive in the broadcast
    }

    @Test fun stats_emptyListHasNoPercentages() {
        val s = Glucose.stats(emptyList())
        assertEquals(0, s.count)
        assertNull(s.tirPercent); assertNull(s.lowPercent); assertNull(s.highPercent)
    }

    @Test fun stats_justOutsideTheBoundariesIsOutOfRange() {
        val s = Glucose.stats(listOf(Reading(0, 69.9), Reading(1, 70.0), Reading(2, 180.0), Reading(3, 180.1)))
        assertEquals(1, s.low); assertEquals(2, s.inRange); assertEquals(1, s.high)
        assertEquals(50, s.tirPercent); assertEquals(25, s.lowPercent); assertEquals(25, s.highPercent)
    }

    @Test fun stats_percentagesRoundToNearestWholeNumber() {
        // 2 of 3 in range = 66.67 %, 1 of 3 low = 33.33 %.
        val s = Glucose.stats(listOf(Reading(0, 60.0), Reading(1, 100.0), Reading(2, 120.0)))
        assertEquals(67, s.tirPercent); assertEquals(33, s.lowPercent); assertEquals(0, s.highPercent)
    }

    @Test fun format_convertsWithTheSameFactorBothWays() {
        assertEquals("3.9", Glucose.format(70.0, Glucose.Unit.MMOL))
        assertEquals("10.0", Glucose.format(180.0, Glucose.Unit.MMOL))
        assertEquals("100", Glucose.format(5.55 * Glucose.MGDL_PER_MMOL, Glucose.Unit.MGDL))
        assertEquals("100", Glucose.format(99.5, Glucose.Unit.MGDL))
    }

    @Test fun today_startsAtLocalMidnightNotUtcMidnight() {
        val cal = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, 24, 0, 0, 0) }
        val midnight = cal.timeInMillis
        val now = midnight + 9 * 3_600_000L // 09:00 local, which is 23:00 UTC the day before
        val readings = listOf(
            Reading(midnight - 60_000L, 100.0), // 23:59 yesterday: out
            Reading(midnight, 110.0),           // 00:00 today: in
            Reading(now, 120.0),                // now: in
        )
        assertEquals(listOf(midnight, now), Glucose.today(readings, now).map { it.timeMs })
    }

    @Test fun today_feedsTimeInRange() {
        val cal = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, 24, 0, 0, 0) }
        val midnight = cal.timeInMillis
        val now = midnight + 2 * 3_600_000L
        val readings = listOf(
            Reading(midnight - 3_600_000L, 300.0), // yesterday's high must not count
            Reading(midnight + 60_000L, 100.0),
            Reading(midnight + 120_000L, 65.0),
        )
        val s = Glucose.stats(Glucose.today(readings, now))
        assertEquals(2, s.count); assertEquals(50, s.tirPercent); assertEquals(50, s.lowPercent)
    }
}
