package com.aes.gcm.source

import com.aes.gcm.data.Glucose
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.ottai.OttaiSample
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Hands the samples of the directly connected sensor to the repository. The glucose value is not touched. */
object DirectSensor {
    /**
     * Stores every sample, whatever its time says (the repository dates none later than now), notes how far the
     * phone's clock and the sensor disagree, and returns the text for the notification. [onDone] runs once they are stored, on another thread.
     */
    fun store(samples: List<OttaiSample>, nowMs: Long, onDone: () -> Unit = {}): String? {
        samples.lastOrNull { it.clockOffMs != null }?.let { ReadingRepository.noteClockOff(it.clockOffMs!!) }
        ReadingRepository.addAll(samples.map { Reading(it.timeMs, it.mgdl, null, ReadingSource.SENSOR) }, onDone)
        val newest = samples.maxByOrNull { it.timeMs } ?: return null
        val at = SimpleDateFormat("H:mm", Locale.getDefault()).format(Date(minOf(newest.timeMs, nowMs)))
        return "${Glucose.format(newest.mgdl, Glucose.Unit.MGDL)} mg/dL at $at · ${ReadingSource.label(ReadingSource.SENSOR).lowercase(Locale.US)}" +
            if (ReadingRepository.clockDisagrees(newest.clockOffMs ?: 0L)) " · check the phone's clock" else ""
    }
}
