package com.aes.gcm.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import com.aes.gcm.ottai.OttaiRegistry
import java.io.File

/**
 * Whether a sensor is read directly on this phone, kept apart from the stored readings. Android deletes a damaged
 * storage file and starts an empty one. Without this note the app would then forget the sensor, and a number from
 * another app would look like the usual one.
 */
internal enum class SensorUse {
    /** A sensor gave readings here, or is set up here. */
    SENSOR,

    /** The user said there is none, or the readings and settings of this phone show that there never was one. */
    NONE,

    /** The app was in use before, and nothing is left that tells. Treated like [SENSOR], until the user says so or a sensor reading comes. */
    CANNOT_TELL,
}

/** The note itself, stored twice, in the app's settings and in a small file, and the other signs of a sensor. */
internal class SensorNote(
    private val prefs: SharedPreferences,
    private val copy: File,
    /** The details of a sensor that was set up on this phone are still there. */
    val sensorSetUp: () -> Boolean,
    /** The app was used on this phone before now. */
    val usedBefore: Boolean,
) {
    constructor(app: Context) : this(
        app.getSharedPreferences("sensor_use", Context.MODE_PRIVATE), File(app.filesDir, COPY),
        { isSetUp(app) },
        // Looked at before the storage is opened, because opening makes the file.
        app.getDatabasePath(ReadingDb.FILE)?.exists() == true || File(app.filesDir, "source_check.txt").exists() ||
            OLDER_SETTINGS.any { app.getSharedPreferences(it, Context.MODE_PRIVATE).all.isNotEmpty() },
    )

    /** When the two differ, one was lost, damaged or not written. The one that warns wins. */
    fun read(): SensorUse? {
        val both = listOf(runCatching { prefs.getString(KEY, null) }.getOrNull(), runCatching { copy.readText().trim() }.getOrNull())
        return listOf(SensorUse.SENSOR, SensorUse.CANNOT_TELL, SensorUse.NONE).firstOrNull { it.name in both }
    }

    // commit, not apply: it must be on the phone before anything can happen to the readings.
    @SuppressLint("ApplySharedPref")
    fun write(use: SensorUse) {
        val same = runCatching { prefs.getString(KEY, null) == use.name && copy.readText().trim() == use.name }.getOrDefault(false)
        if (same) return
        runCatching { copy.writeText(use.name) }
        prefs.edit().remove(KEY).putString(KEY, use.name).commit()
    }

    /**
     * What this phone's records say, the surest first: readings of a sensor, the note, a sensor that is set up, other
     * readings. With none of these, a first start after installing has no sensor. Anything else cannot be told.
     */
    fun settle(hasSensorReadings: Boolean, hasOtherReadings: Boolean, saidNone: Boolean): SensorUse {
        val use = when {
            saidNone -> SensorUse.NONE
            hasSensorReadings -> SensorUse.SENSOR
            else -> read() ?: when {
                sensorSetUp() -> SensorUse.SENSOR
                hasOtherReadings || !usedBefore -> SensorUse.NONE
                else -> SensorUse.CANNOT_TELL
            }
        }
        write(use)
        return use
    }

    internal companion object {
        const val COPY = "sensor_use.txt"
        const val KEY = "use"
        private fun isSetUp(app: Context) = runCatching { OttaiRegistry.loadCurrentSensorId(app) != null }.getOrDefault(false)
        private val OLDER_SETTINGS = listOf("settings", "source", "source_check", "direct", "ottai")
    }
}
