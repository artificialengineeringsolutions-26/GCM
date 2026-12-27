package com.aes.gcm.ottai

import kotlin.math.abs

/**
 * Decides which records of the connected sensor become samples, and how they are dated. Apart from the reader, so
 * that it can be tested with a wrong phone clock.
 *
 * Two clocks are at work: the phone's, and the sensor's own count (its start time plus its running time). A record
 * the phone has just read from the sensor cannot come from the future. So a record is never dropped because the two
 * disagree: a live one is dated now at the latest, and the disagreement is passed on for the user to see.
 */
internal object SensorSamples {
    private const val RECORD_INTERVAL_MS = 60_000L
    private const val MGDL_PER_MMOL = 18.0

    data class Accepted(
        val samples: List<OttaiSample>,
        /** When record 0 was taken, by the phone's clock. Dates the history records. */
        val streamStartMs: Long,
        val rejected: List<String>,
    )

    fun accept(
        readings: List<OttaiReading>, live: Boolean, nowMs: Long, streamStartMs: Long,
        activeTimeMs: Long, activatedAtMs: Long,
    ): Accepted {
        var start = streamStartMs
        val samples = ArrayList<OttaiSample>()
        val rejected = ArrayList<String>()
        for (r in readings) {
            val mmol = r.adjustGlucose.toFloat()
            val reject = OttaiOutputFilter.hardRejectReason(r.record, mmol)
            if (reject != null) {
                rejected += "reject dataNo=${r.record.dataNo} $reject"
                continue
            }
            val timeMs: Long
            if (live) {
                timeMs = liveTime(r.monitorTimeMs, nowMs)
                val at = timeMs - r.record.dataNo * RECORD_INTERVAL_MS
                // Also anchored anew when the old anchor would date this very record later than now.
                if (start == 0L || abs(at - start) > 3 * 60_000L || start + r.record.dataNo * RECORD_INTERVAL_MS > nowMs) start = at
            } else {
                timeMs = if (start > 0L) start + r.record.dataNo * RECORD_INTERVAL_MS else r.monitorTimeMs
            }
            if (timeMs <= 0L) {
                rejected += "dataNo=${r.record.dataNo} has no time: neither the sensor's start nor a live record is known yet"
                continue
            }
            if (inWarmup(r.record, timeMs, activeTimeMs) || inWarmup(r.record, timeMs, activatedAtMs)) continue
            val off = if (live && r.monitorTimeMs > 0L) nowMs - r.monitorTimeMs else null
            samples += OttaiSample(timeMs, mmol * MGDL_PER_MMOL, r.record.dataNo, off)
        }
        return Accepted(samples, start, rejected)
    }

    /** The sensor's own time when it is close to the phone's, but never later than now. Else the phone's. */
    private fun liveTime(monitorMs: Long, nowMs: Long): Long =
        if (monitorMs > 0L && abs(nowMs - monitorMs) < 5 * 60_000L) minOf(monitorMs, nowMs) else nowMs

    /**
     * The first minutes after the start are not shown. By the times alone, a phone clock that is behind would make
     * good readings look like that. The sensor's own running time and record number overrule it then.
     */
    private fun inWarmup(record: OttaiRecord, timeMs: Long, startedAtMs: Long): Boolean =
        OttaiConstants.isWithinWarmup(startedAtMs, timeMs) &&
            (record.runtimeSec * 1000L < OttaiConstants.WARMUP_SUPPRESS_MS || record.dataNo * RECORD_INTERVAL_MS < OttaiConstants.WARMUP_SUPPRESS_MS)
}
