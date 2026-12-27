package com.aes.gcm.ui

import com.aes.gcm.data.Glucose
import com.aes.gcm.data.LastSensor
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.data.ReadingTime
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the top of the screen says, worked out in one place for the phone and the Windows app. */
data class Shown(
    /** Null when there is no current value: the screen then shows two dashes. */
    val value: String?,
    val arrow: String,
    val age: String?,
    val source: String?,
    /** What the screen says at the very top when the sensor has stopped, or null. See [sensorStopped]. */
    val stopped: String? = null,
)

/** [fromMs]: see [ReadingTime.current]. [lastSensor]: null when this device never had a reading from a sensor of its own. */
fun shown(readings: List<Reading>, nowMs: Long, unit: Glucose.Unit, fromMs: Long = 0L, lastSensor: LastSensor? = null): Shown {
    val newest = ReadingTime.current(readings, nowMs, fromMs)
    val now = newest?.takeUnless { ReadingTime.isStale(it, nowMs) }
    val stopped = sensorStopped(lastSensor, nowMs)
    // With the sensor stopped, a number on the screen is never the sensor's. It gets its own time, and says so.
    val other = stopped != null && now != null
    return Shown(
        value = now?.let { Glucose.format(it.mgdl, unit) },
        arrow = Glucose.arrow(now?.trend),
        age = newest?.let { (if (other) "${clockTime(it.timeMs, nowMs)}, " else "") + ageText(nowMs - it.timeMs) },
        source = newest?.let { ReadingSource.label(it.source) + if (other) ". Not checked against the sensor." else "" },
        stopped = stopped,
    )
}

/**
 * "No reading from the sensor since 14:05, 22 minutes ago", or null while the sensor's last reading is not stale by
 * the app's own rule ([Glucose.STALE_MS]), and for someone whose phone never had a reading from a sensor of its own.
 */
fun sensorStopped(last: LastSensor?, nowMs: Long): String? = when {
    last == null -> null
    !last.timeIsSure -> "No reading from the sensor since this phone's clock was changed"
    nowMs - last.timeMs <= Glucose.STALE_MS -> null
    else -> "No reading from the sensor since ${clockTime(last.timeMs, nowMs)}, ${longAge(nowMs - last.timeMs)} ago"
}

/** The time of day, with the date when it was not today. */
private fun clockTime(timeMs: Long, nowMs: Long): String {
    val day = SimpleDateFormat("yyyyMMdd", Locale.ENGLISH)
    val today = day.format(Date(timeMs)) == day.format(Date(nowMs))
    return SimpleDateFormat(if (today) "H:mm" else "d MMM yyyy, H:mm", Locale.ENGLISH).format(Date(timeMs))
}

private fun longAge(ageMs: Long): String {
    val min = ageMs / 60_000
    fun of(n: Long, unit: String) = if (n == 1L) "1 $unit" else "$n ${unit}s"
    return if (min < 60) of(min, "minute") else if (min < 24 * 60) of(min / 60, "hour") else of(min / (24 * 60), "day")
}

fun ageText(ageMs: Long): String {
    val min = ageMs / 60_000
    return when {
        ageMs < 0 -> "at a time later than this clock"
        min < 1 -> "just now"
        min < 60 -> "$min min ago"
        min < 24 * 60 -> "${min / 60} h ago"
        else -> "${min / (24 * 60)} days ago"
    }
}
