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
    /** Why there are dashes although readings are stored, or null. */
    val why: String? = null,
)

/**
 * The time a picture of the screen was worked out for, against the real time at the moment it is drawn. While a
 * phone or a computer sleeps nothing is worked out, and the picture from before is the first thing there is to draw.
 */
object ScreenTime {
    /** So often the screen looks at the clock while it is on. */
    const val LOOK_EVERY_MS = 2_000L

    /** An older picture is not drawn: neither its number, nor the chart, nor Time in Range. */
    const val GOOD_FOR_MS = 5_000L

    fun mayDraw(workedOutForMs: Long, realMs: Long): Boolean = realMs - workedOutForMs in -1_000L..GOOD_FOR_MS
}

/** The periods the chart can show, in hours. It starts with the first. */
val CHART_HOURS = listOf(3, 8, 12, 24)

/**
 * [fromMs]: see [ReadingTime.current]. [lastSensor]: null when this device never had a reading from a sensor of its own.
 * [lastIsInReadings]: the newest of [readings] is known to be the last one that came in, so the screen may say where it is.
 */
fun shown(
    readings: List<Reading>, nowMs: Long, unit: Glucose.Unit, fromMs: Long = 0L, lastSensor: LastSensor? = null, lastIsInReadings: Boolean = false,
): Shown {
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
        why = if (now != null) null else if (fromMs == 0L) laterThanTheClock(readings, nowMs) else if (newest != null) null else
            "The phone was restarted or its clock was changed, so the age of the last reading is not certain. The next reading will show here." +
                if (lastIsInReadings) whereTheLastIs(readings, nowMs) else "",
    )
}

/** Another app sent a reading that is dated too late to accept, and what it sent before no longer counts. */
private fun laterThanTheClock(readings: List<Reading>, nowMs: Long): String? =
    if (readings.none { it.doubtfulTime && nowMs - it.timeMs in 0..Glucose.STALE_MS }) null
    else "The last reading that came in is dated later than this phone's clock, so it is not shown. Check the phone's date and time."

private fun whereTheLastIs(readings: List<Reading>, nowMs: Long): String {
    val last = readings.filter { it.timeMs <= nowMs }.maxOfOrNull { it.timeMs } ?: return ""
    val hours = CHART_HOURS.firstOrNull { nowMs - last <= it * 3_600_000L } ?: return ""
    return " The last reading is in the chart below" + if (hours == CHART_HOURS.first()) "." else ", under ${hours}h."
}

/** "From readings covering 31% of the day so far", for beside a figure of today, or null without a reading. */
fun coveredText(used: List<Reading>, nowMs: Long): String? = Glucose.coveredPercent(used, Glucose.startOfToday(nowMs), nowMs)
    ?.let { "From readings covering ${if (it < 1) "less than 1" else "$it"}% of the day so far" }

/**
 * "No reading from the sensor since 14:05, 22 minutes ago", or null while the sensor's last reading is not stale by
 * the app's own rule ([Glucose.STALE_MS]), and for someone whose phone never had a reading from a sensor of its own.
 * After a restart of the phone it does not wait for that: the last reading does not count any more, so until the
 * sensor's next one a number from another app must not look like the sensor's.
 */
fun sensorStopped(last: LastSensor?, nowMs: Long): String? = when {
    last == null -> null
    last.lost == LastSensor.Lost.ITS_READINGS -> "Waiting for the sensor. No reading from it is stored on this phone any more"
    last.lost == LastSensor.Lost.NONE_YET -> "Waiting for the first reading from the sensor"
    last.lost == LastSensor.Lost.USER_NOT_ASKED -> "Please answer the question below. Until then a number from another app is shown as not checked"
    last.lost == LastSensor.Lost.USER_NOT_SURE ->
        "You are not sure whether this phone reads a sensor, so a number from another app is shown as not checked. If there is none, say so below"
    last.lost == LastSensor.Lost.WHETHER_THERE_IS_ONE ->
        "This app cannot tell whether a sensor is used on this phone, because its records are missing. If there is none, say so below"
    !last.timeIsSure -> "No reading from the sensor since this phone's clock was changed"
    nowMs - last.timeMs <= Glucose.STALE_MS -> if (last.beforeRestart) "Waiting for the sensor since the phone was restarted" else null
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
