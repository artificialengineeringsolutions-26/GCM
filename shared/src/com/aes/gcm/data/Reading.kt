package com.aes.gcm.data

/**
 * One glucose reading.
 *
 * @param timeMs when the sensor measured it (epoch milliseconds)
 * @param mgdl glucose in mg/dL
 * @param trend trend name in xDrip+ form (e.g. "Flat", "FortyFiveUp"), or null if unknown
 * @param source where it came from, e.g. "juggluco-broadcast" or "juggluco-history"
 */
data class Reading(
    val timeMs: Long,
    val mgdl: Double,
    val trend: String? = null,
    val source: String = "",
    /** The phone's clock was wrong when this was stored, or later: it is kept, but never taken for the current one. */
    val doubtfulTime: Boolean = false,
)
