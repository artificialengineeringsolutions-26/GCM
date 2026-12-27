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
    /** The last live sample, as it was dated here. */
    private var lastLive: OttaiSample? = null

    /**
     * A live sample was taken just now. It is dated by the sensor's own count while that is within 5 minutes of the
     * phone's clock, and by the clock otherwise. At that limit the two can take turns, and a new sample would be dated
     * minutes before the last one and stay hidden behind it. Such a one is dated now.
     */
    private fun inOrder(samples: List<OttaiSample>, nowMs: Long): List<OttaiSample> {
        val live = samples.filter { it.clockOffMs != null }.maxByOrNull { it.dataNo } ?: return samples
        val last = lastLive
        val behind = last != null && live.dataNo > last.dataNo && live.timeMs <= last.timeMs && last.timeMs <= nowMs
        val dated = if (behind) live.copy(timeMs = nowMs) else live
        lastLive = dated
        return samples.map { if (it === live) dated else it }
    }

    /**
     * Stores every sample, whatever its time says (the repository dates none later than now), notes how far the
     * phone's clock and the sensor disagree, and returns the text for the notification. [onDone] runs once they are stored, on another thread.
     */
    fun store(samples: List<OttaiSample>, nowMs: Long, onDone: () -> Unit = {}): String? {
        samples.lastOrNull { it.clockOffMs != null }?.let { ReadingRepository.noteClockOff(it.clockOffMs!!) }
        val dated = inOrder(samples, nowMs)
        ReadingRepository.addAll(dated.map { Reading(it.timeMs, it.mgdl, null, ReadingSource.SENSOR) }, onDone)
        val newest = dated.maxByOrNull { it.timeMs } ?: return null
        val at = SimpleDateFormat("H:mm", Locale.getDefault()).format(Date(minOf(newest.timeMs, nowMs)))
        return "${Glucose.format(newest.mgdl, Glucose.Unit.MGDL)} mg/dL at $at · ${ReadingSource.label(ReadingSource.SENSOR).lowercase(Locale.US)}" +
            if (ReadingRepository.clockDisagrees(newest.clockOffMs ?: 0L)) " · check the phone's clock" else ""
    }
}
