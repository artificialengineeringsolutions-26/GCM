package com.aes.gcm.data

import java.util.Calendar
import kotlin.math.roundToInt

/** Range and display helpers. Target range matches the Ottai app: 70–180 mg/dL. */
object Glucose {
    const val LOW_MGDL = 70.0
    const val HIGH_MGDL = 180.0
    const val MGDL_PER_MMOL = 18.0182

    /** A reading older than this is shown as stale, not as the current value. */
    const val STALE_MS = 15 * 60_000L

    enum class Unit(val label: String) { MGDL("mg/dL"), MMOL("mmol/L") }

    fun format(mgdl: Double, unit: Unit): String = when (unit) {
        Unit.MGDL -> mgdl.roundToInt().toString()
        Unit.MMOL -> String.format(java.util.Locale.US, "%.1f", mgdl / MGDL_PER_MMOL)
    }

    /** Arrow for an xDrip+/Nightscout trend name. */
    fun arrow(trend: String?): String = when (trend) {
        "DoubleUp" -> "⇈"
        "SingleUp" -> "↑"
        "FortyFiveUp" -> "↗"
        "Flat" -> "→"
        "FortyFiveDown" -> "↘"
        "SingleDown" -> "↓"
        "DoubleDown" -> "⇊"
        else -> ""
    }

    data class RangeStats(val count: Int, val low: Int, val inRange: Int, val high: Int) {
        val tirPercent: Int? get() = if (count == 0) null else (inRange * 100.0 / count).roundToInt()
        val lowPercent: Int? get() = if (count == 0) null else (low * 100.0 / count).roundToInt()
        val highPercent: Int? get() = if (count == 0) null else (high * 100.0 / count).roundToInt()
    }

    fun stats(readings: List<Reading>): RangeStats {
        var low = 0
        var high = 0
        var inRange = 0
        for (r in readings) when {
            r.mgdl < LOW_MGDL -> low++
            r.mgdl > HIGH_MGDL -> high++
            else -> inRange++
        }
        return RangeStats(readings.size, low, inRange, high)
    }

    /** Local midnight, where "today" starts. */
    fun startOfToday(nowMs: Long): Long = Calendar.getInstance().apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Readings from local midnight until now, for "Today's TIR". */
    fun today(readings: List<Reading>, nowMs: Long): List<Reading> {
        val start = startOfToday(nowMs)
        return readings.filter { it.timeMs in start..nowMs }
    }

    /**
     * How much of the time from [fromMs] to [nowMs] the readings cover, in per cent, or null without a reading in it.
     * A reading covers the time after it until the next one, for [STALE_MS] at most: as long as the screen would
     * have shown it as the current one. Rounded down, so it never says more than there is.
     */
    fun coveredPercent(readings: List<Reading>, fromMs: Long, nowMs: Long): Int? {
        val times = readings.map { it.timeMs }.filter { it in fromMs..nowMs }.sorted()
        if (times.isEmpty() || nowMs <= fromMs) return null
        val covered = times.indices.sumOf { i -> minOf((times.getOrNull(i + 1) ?: nowMs) - times[i], STALE_MS) }
        return (covered * 100 / (nowMs - fromMs)).toInt()
    }
}
