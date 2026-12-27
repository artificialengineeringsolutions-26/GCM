package com.aes.gcm.source

import com.aes.gcm.data.Glucose
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.data.ReadingTime
import com.aes.gcm.ottai.OttaiSample
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Hands the samples of the directly connected sensor to the repository. The glucose value is not touched. */
object DirectSensor {
    /**
     * Stores the samples and returns the text for the notification. The sensor's own clock may run a little ahead
     * of the phone's (the reader drops anything over 2 minutes). Such a sample was still taken by now, so it is
     * dated now: it shows at once and never sits in the future. One further ahead than any source may be is refused.
     */
    fun store(all: List<OttaiSample>, nowMs: Long): String? {
        val (late, samples) = all.partition { ReadingTime.isAhead(it.timeMs, nowMs) }
        ReadingRepository.noteRefused(late.map { it.timeMs })
        ReadingRepository.addAll(samples.map { Reading(minOf(it.timeMs, nowMs), it.mgdl, null, ReadingSource.SENSOR) })
        val newest = samples.maxByOrNull { it.timeMs } ?: return null
        val at = SimpleDateFormat("H:mm", Locale.getDefault()).format(Date(minOf(newest.timeMs, nowMs)))
        return "${Glucose.format(newest.mgdl, Glucose.Unit.MGDL)} mg/dL at $at · ${ReadingSource.label(ReadingSource.SENSOR).lowercase(Locale.US)}"
    }
}
