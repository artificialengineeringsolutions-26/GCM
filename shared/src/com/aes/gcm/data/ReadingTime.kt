package com.aes.gcm.data

/**
 * The one rule for time-stamps later than the clock of this device. Every way in uses it.
 *
 *  - More than [TOLERANCE_MS] ahead: not accepted as a reading.
 *  - Ahead by less than that: kept, but not shown before its own time has come, see [current].
 */
object ReadingTime {
    /** Five minutes: clocks of two apps or devices differ a little. */
    const val TOLERANCE_MS = 5 * 60_000L

    fun isAhead(timeMs: Long, nowMs: Long): Boolean = timeMs > nowMs + TOLERANCE_MS

    /** The newest reading that is not later than now, or null. [readings] may be in any order. */
    fun current(readings: List<Reading>, nowMs: Long): Reading? =
        readings.filter { it.timeMs <= nowMs }.maxByOrNull { it.timeMs }

    /** True when there is nothing to show as the current value: no reading, too old, or later than now. */
    fun isStale(reading: Reading?, nowMs: Long): Boolean =
        reading == null || nowMs - reading.timeMs !in 0..Glucose.STALE_MS

    /**
     * True when the clock was changed between two looks: it moved by more than a minute more, or less, than the
     * time that really passed ([elapsedMs] counts since the phone started and is not touched by clock changes).
     */
    fun clockWasChanged(wasNowMs: Long, wasElapsedMs: Long, nowMs: Long, elapsedMs: Long): Boolean =
        kotlin.math.abs((nowMs - wasNowMs) - (elapsedMs - wasElapsedMs)) > 60_000L
}

/** Where a reading came from, in the few words shown beside it. */
object ReadingSource {
    const val SENSOR = "ottai-ble"
    const val ANOTHER_APP = "juggluco-broadcast"
    const val IMPORTED = "juggluco-history"

    fun label(source: String): String = when (source) {
        SENSOR -> "From the sensor"
        ANOTHER_APP -> "From another app"
        IMPORTED -> "Imported"
        else -> "Source not known"
    }
}
