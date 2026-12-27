package com.aes.gcm.source

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.data.ReadingTime

/**
 * Receives readings in the standard xDrip+ "BgEstimate" broadcast format.
 *
 * The format doesn't depend on the sensor, so any sensor works as long as some app on the phone
 * reads it and broadcasts it: JugglucoNG (Ottai, Libre 2/3, Dexcom G7, Sibionics, Aidex and
 * others) or xDrip+ itself. Readings arrive in mg/dL whatever unit the sender displays.
 *
 * In JugglucoNG: Settings > Broadcast > xDrip broadcast, then tick "GCM Reader" (com.aes.gcm).
 * Any app on the phone can send this broadcast. [SourceCheck] refuses senders the user has not allowed, when it is on.
 *
 * JugglucoNG also re-sends missed readings (backfill) the same way, under their own timestamps.
 */
open class XdripBroadcastReceiver : BroadcastReceiver() {

    /** The sender as Android names it. Open only so that a test can stand in for Android. */
    internal open fun senderNamedByAndroid(): String? = if (Build.VERSION.SDK_INT >= 34) sentFromPackage else null

    /** The phone's clock. Open for the same reason. */
    internal open fun nowMs(): Long = System.currentTimeMillis()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        // Ask first, so that a refused message changes nothing: no reading, no source name, no sensor day.
        val check = SourceCheck.Settings(context)
        val sender = senderNamedByAndroid()
        if (SourceCheck.broadcast(check.state, sender, check.allowed) != SourceCheck.Verdict.ACCEPT) {
            check.noteRefused(sender)
            Log.i(TAG, "reading refused by the source check")
            return
        }
        ReadingRepository.init(context)
        val now = nowMs()
        val time = intent.getLongExtra(EXTRA_TIMESTAMP, 0L)
        if (ReadingTime.isAhead(time, now)) {
            // Nothing else in the message is used either. The screen tells the user.
            ReadingRepository.noteRefused(listOf(time), justCame = true)
            Log.i(TAG, "reading refused: later than the clock")
            return
        }
        val reading = parse(
            mgdl = intent.getDoubleExtra(EXTRA_BG_ESTIMATE, Double.NaN),
            timeMs = time,
            trend = intent.getStringExtra(EXTRA_BG_SLOPE_NAME),
            nowMs = now,
        ) ?: return
        intent.getStringExtra(EXTRA_SOURCE_INFO)?.takeIf { it.isNotBlank() }?.let { info ->
            context.getSharedPreferences(SOURCE_PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SOURCE_INFO, info)
                .putLong(KEY_SENSOR_STARTED, intent.getLongExtra(EXTRA_SENSOR_STARTED_AT, 0L))
                .apply()
        }
        // Keep the process alive until the reading is written, so it isn't lost if Android
        // would otherwise kill the app right after onReceive returns.
        val pending: PendingResult? = goAsync()
        ReadingRepository.add(reading) { pending?.finish() }
        Log.i(TAG, "reading received")
    }

    companion object {
        private const val TAG = "GcmXdrip"
        const val ACTION = "com.eveningoutpost.dexdrip.BgEstimate"
        const val EXTRA_BG_ESTIMATE = "com.eveningoutpost.dexdrip.Extras.BgEstimate"
        const val EXTRA_BG_SLOPE_NAME = "com.eveningoutpost.dexdrip.Extras.BgSlopeName"
        const val EXTRA_TIMESTAMP = "com.eveningoutpost.dexdrip.Extras.Time"
        const val EXTRA_SOURCE_INFO = "com.eveningoutpost.dexdrip.Extras.SourceInfo"
        const val EXTRA_SENSOR_STARTED_AT = "com.eveningoutpost.dexdrip.Extras.SensorStartedAt"

        const val SOURCE_PREFS = "source"
        const val KEY_SOURCE_INFO = "source_info"
        const val KEY_SENSOR_STARTED = "sensor_started_ms"

        /** Turn broadcast extras into a [Reading], or null if they don't make sense. */
        fun parse(mgdl: Double, timeMs: Long, trend: String?, nowMs: Long): Reading? {
            if (mgdl.isNaN() || mgdl < 10.0 || mgdl > 700.0) return null
            val time = if (timeMs > 0L) timeMs else nowMs
            if (ReadingTime.isAhead(time, nowMs)) return null
            return Reading(time, mgdl, trend?.takeIf { it.isNotBlank() }, ReadingSource.ANOTHER_APP)
        }
    }
}
