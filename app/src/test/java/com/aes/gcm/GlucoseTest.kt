package com.aes.gcm

import com.aes.gcm.data.Glucose
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.source.JugglucoHistory
import com.aes.gcm.source.XdripBroadcastReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlucoseTest {

    @Test fun stats_countsLowInRangeHigh() {
        val r = listOf(60.0, 100.0, 150.0, 200.0).mapIndexed { i, v -> Reading(i * 60_000L, v) }
        val s = Glucose.stats(r)
        assertEquals(1, s.low); assertEquals(2, s.inRange); assertEquals(1, s.high)
        assertEquals(50, s.tirPercent)
    }

    @Test fun stats_boundariesAreInRange() {
        val s = Glucose.stats(listOf(Reading(0, 70.0), Reading(1, 180.0)))
        assertEquals(100, s.tirPercent)
    }

    @Test fun format_mmol() {
        assertEquals("5.5", Glucose.format(99.0, Glucose.Unit.MMOL))
        assertEquals("99", Glucose.format(99.0, Glucose.Unit.MGDL))
    }

    @Test fun merge_dropsNearDuplicatesAndSorts() {
        val cur = listOf(Reading(100_000, 100.0))
        val merged = ReadingRepository.merge(cur, listOf(Reading(110_000, 101.0), Reading(40_000, 90.0)), 0, 200_000)
        assertEquals(listOf(40_000L, 100_000L), merged.map { it.timeMs })
    }

    @Test fun broadcast_rejectsNonsense() {
        assertNull(XdripBroadcastReceiver.parse(Double.NaN, 1, null, 2))
        assertNull(XdripBroadcastReceiver.parse(5.0, 1, null, 2))
        assertEquals(1000L, XdripBroadcastReceiver.parse(120.0, 0, "Flat", 1000)!!.timeMs)
    }

    @Test fun history_parsesNightscoutAndXdripEntries() {
        val json = """[{"date":2000,"sgv":110,"direction":"Flat","type":"sgv"},
            {"date":1000,"sgv":95,"direction":"NONE"},
            {"date":3000,"type":"mbg","mbg":120},
            {"date":4000,"sgv":5}]"""
        val r = JugglucoHistory.parse(json)
        assertEquals(listOf(1000L, 2000L), r.map { it.timeMs })
        assertNull(r[0].trend)
        assertEquals("Flat", r[1].trend)
    }

    @Test fun buildUrl_keepsTokenAndAddsScheme() {
        assertEquals("http://192.168.1.5:17580/api/v1/entries.json?count=10",
            JugglucoHistory.buildUrl("192.168.1.5:17580/", "/api/v1/entries.json", "count=10"))
        assertEquals("https://ns.example/api/v1/entries.json?count=10&token=abc",
            JugglucoHistory.buildUrl("https://ns.example?token=abc", "/api/v1/entries.json", "count=10"))
    }
}
