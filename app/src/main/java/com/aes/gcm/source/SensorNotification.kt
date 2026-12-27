package com.aes.gcm.source

import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.ui.sensorStopped

/**
 * What the notification says. It only ever holds the sensor's own number, never one from another app. Once the
 * sensor has stopped, its last number goes, and the same words as on the screen take its place.
 */
class SensorNotification {
    @Volatile private var latest = "Starting…"
    @Volatile private var isStatus = true

    /** [text] is what [DirectSensor.store] returned. */
    fun reading(text: String) { latest = text; isStatus = false }

    /** What the connection is doing. While it is simply connected, the last reading stays. */
    fun status(text: String) {
        if (text == "Connected") return
        latest = text; isStatus = true
    }

    fun text(nowMs: Long): String {
        val last = ReadingRepository.lastSensor.value
        // The user said that no sensor is used any more: its last number does not come back for that.
        if (last == null && !isStatus) return "Waiting for a reading from the sensor"
        val stopped = sensorStopped(last, nowMs) ?: return latest
        return if (isStatus) "$stopped. $latest" else stopped
    }
}
