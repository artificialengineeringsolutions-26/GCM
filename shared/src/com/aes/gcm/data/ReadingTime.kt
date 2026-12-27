package com.aes.gcm.data

/**
 * The one rule for time-stamps later than the clock of this device, for readings that come from outside the app:
 * another app or an import. A reading taken from the sensor by this phone is never refused, see [notLaterThan].
 *
 *  - More than [TOLERANCE_MS] ahead: not accepted as a reading.
 *  - Ahead by less than that: kept, but not shown before its own time has come, see [current].
 */
object ReadingTime {
    /** Five minutes: clocks of two apps or devices differ a little. */
    const val TOLERANCE_MS = 5 * 60_000L

    /** Phones set their clock right by a few seconds now and then. That is not a changed clock. */
    const val JITTER_MS = 10_000L

    fun isAhead(timeMs: Long, nowMs: Long): Boolean = timeMs > nowMs + TOLERANCE_MS

    /**
     * Readings the phone took from the sensor itself were taken by now, whatever their time says. If the newest is
     * later than now, all move back by as much, so none is lost and the time between them stays.
     */
    fun notLaterThan(nowMs: Long, sensor: List<Reading>): List<Reading> {
        val over = (sensor.maxOfOrNull { it.timeMs } ?: return sensor) - nowMs
        return if (over <= 0L) sensor else sensor.map { it.copy(timeMs = it.timeMs - over) }
    }

    /**
     * The reading to show as the main number, or null. [readings] may be in any order.
     *
     * While the directly connected sensor has a reading that is not stale ([isStale], the app's own 15 minutes),
     * the newest sensor reading is the one, whatever came in from another app since. Only without a fresh sensor
     * reading is it the newest from any source.
     *
     * [fromMs]: after the clock was set back, readings stored before that may carry any time of day. Only what is
     * dated from then on can be current.
     */
    fun current(readings: List<Reading>, nowMs: Long, fromMs: Long = 0L): Reading? {
        val upToNow = readings.filter { it.timeMs in fromMs..nowMs && !it.doubtfulTime }
        val sensor = upToNow.filter { it.source == ReadingSource.SENSOR }.maxByOrNull { it.timeMs }
        return if (!isStale(sensor, nowMs)) sensor else upToNow.maxByOrNull { it.timeMs }
    }

    /** True when there is nothing to show as the current value: no reading, too old, or later than now. */
    fun isStale(reading: Reading?, nowMs: Long): Boolean =
        reading == null || nowMs - reading.timeMs !in 0..Glucose.STALE_MS

    /**
     * True when the clock was changed between two looks: it moved by more than [JITTER_MS] more, or less, than the
     * time that really passed ([elapsedMs] counts since the phone started and is not touched by clock changes).
     */
    fun clockWasChanged(wasNowMs: Long, wasElapsedMs: Long, nowMs: Long, elapsedMs: Long): Boolean =
        kotlin.math.abs((nowMs - wasNowMs) - (elapsedMs - wasElapsedMs)) > JITTER_MS

    /** By how much the clock was set back between two looks, or 0 when it was not. Time zones do not count: they change no time-stamp. */
    fun setBackBy(wasNowMs: Long, wasElapsedMs: Long, nowMs: Long, elapsedMs: Long): Long =
        ((elapsedMs - wasElapsedMs) - (nowMs - wasNowMs)).let { if (it > JITTER_MS) it else 0L }
}

/**
 * When the directly connected sensor last gave a reading, as far as this device has them stored. [timeIsSure] is
 * false when the clock was set back since: then the time on that reading may be wrong. [beforeRestart] is true when
 * the phone was restarted since: then that reading is not the current one, however young it looks.
 * [lost]: no reading of it is stored here any more, so there is no time at all.
 */
data class LastSensor(val timeMs: Long, val timeIsSure: Boolean = true, val beforeRestart: Boolean = false, val lost: Lost? = null) {
    enum class Lost {
        /** This phone has a sensor. */
        ITS_READINGS,

        /** It is set up, or the user said so, and has not given a reading yet. */
        NONE_YET,

        /** Not even that can be told. */
        WHETHER_THERE_IS_ONE,

        /** The user was asked whether there is one, and is not sure. */
        USER_NOT_SURE,

        /** The first start: the user has not been asked yet. */
        USER_NOT_ASKED,
    }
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
