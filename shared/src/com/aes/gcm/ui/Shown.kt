package com.aes.gcm.ui

import com.aes.gcm.data.Glucose
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.data.ReadingTime

/** What the top of the screen says, worked out in one place for the phone and the Windows app. */
data class Shown(
    /** Null when there is no current value: the screen then shows two dashes. */
    val value: String?,
    val arrow: String,
    val age: String?,
    val source: String?,
)

/** [fromMs]: see [ReadingTime.current]. */
fun shown(readings: List<Reading>, nowMs: Long, unit: Glucose.Unit, fromMs: Long = 0L): Shown {
    val newest = ReadingTime.current(readings, nowMs, fromMs)
    val now = newest?.takeUnless { ReadingTime.isStale(it, nowMs) }
    return Shown(
        value = now?.let { Glucose.format(it.mgdl, unit) },
        arrow = Glucose.arrow(now?.trend),
        age = newest?.let { ageText(nowMs - it.timeMs) },
        source = newest?.let { ReadingSource.label(it.source) },
    )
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
