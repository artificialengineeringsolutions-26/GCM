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
 *
 * In the order in which they warn. While it is one of the first five, a number from another app is shown only as
 * not checked against the sensor.
 */
internal enum class SensorUse {
    /** A sensor gave readings here. */
    SENSOR,

    /** A sensor is set up here, or the user said that there is one. No reading from it yet. */
    SET_UP,

    /** The user was asked and is not sure. */
    NOT_SURE,

    /** The app was in use before, and nothing is left that tells. */
    CANNOT_TELL,

    /** The first start. The screen asks, and nothing is taken for granted until then. */
    NOT_ASKED,

    /** The user said that there is none. It holds until a sensor is set up after that, or gives a reading. */
    SAID_NONE,

    /** The app was in use before this was noted, with readings from other apps only. */
    NONE,
}

/** The note itself, stored twice, in the app's settings and in a small file, and the other signs of a sensor. */
internal class SensorNote(
    private val prefs: SharedPreferences,
    private val copy: File,
    /** How many times a sensor was set up on this phone, 0 for never. */
    private val setUps: () -> Int,
    /** The app was used on this phone before now. */
    private val usedBefore: Boolean,
) {
    constructor(app: Context) : this(
        app.getSharedPreferences("sensor_use", Context.MODE_PRIVATE), File(app.filesDir, COPY),
        { OttaiRegistry.sensorSetUps(app) },
        // Looked at before the storage is opened, because opening makes the file.
        app.getDatabasePath(ReadingDb.FILE)?.exists() == true || File(app.filesDir, "source_check.txt").exists() ||
            OLDER_SETTINGS.any { app.getSharedPreferences(it, Context.MODE_PRIVATE).all.isNotEmpty() },
    )

    /** [setUps]: how many times a sensor had been set up when this was noted. */
    private data class Noted(val use: SensorUse, val setUps: Int)

    private fun parse(text: String?): Noted? {
        val words = text?.trim()?.split(' ') ?: return null
        val use = SensorUse.entries.firstOrNull { it.name == words[0] } ?: return null
        return Noted(use, words.getOrNull(1)?.toIntOrNull() ?: 0)
    }

    private fun inSettings() = runCatching { prefs.getString(KEY, null) }.getOrNull()
    private fun inFile() = runCatching { copy.readText() }.getOrNull()

    /** When the two differ, one was lost, damaged or not written. The one that warns wins. */
    private fun read(): Noted? = listOfNotNull(parse(inSettings()), parse(inFile())).minWithOrNull(compareBy({ it.use }, { it.setUps }))

    // commit, not apply: it must be on the phone before anything can happen to the readings.
    @SuppressLint("ApplySharedPref")
    fun write(use: SensorUse) {
        val text = "${use.name} ${setUps()}"
        if (inSettings() == text && inFile() == text) return
        runCatching { copy.writeText(text) }
        prefs.edit().remove(KEY).putString(KEY, text).commit()
    }

    /**
     * What this phone's records say, the surest first: the user's own "none" while no sensor was set up after it,
     * readings of a sensor, a sensor that is set up, the note, readings from other apps. With none of these the app
     * asks when this is the first start, and says that it cannot tell when it is not.
     */
    fun settle(hasSensorReadings: Boolean, hasOtherReadings: Boolean, saidNone: Boolean): SensorUse {
        val noted = read()
        val sets = setUps()
        // Written again only when something is new, so that a "none" keeps the count it was said at.
        if (noted?.use == SensorUse.SAID_NONE && noted.setUps >= sets) {
            if (inSettings() != inFile()) write(SensorUse.SAID_NONE)
            return SensorUse.SAID_NONE
        }
        val use = when {
            hasSensorReadings || noted?.use == SensorUse.SENSOR -> SensorUse.SENSOR
            sets > 0 -> SensorUse.SET_UP
            noted != null -> noted.use
            saidNone -> SensorUse.SAID_NONE
            hasOtherReadings -> SensorUse.NONE
            !usedBefore -> SensorUse.NOT_ASKED
            else -> SensorUse.CANNOT_TELL
        }
        write(use)
        return use
    }

    internal companion object {
        const val COPY = "sensor_use.txt"
        const val KEY = "use"
        private val OLDER_SETTINGS = listOf("settings", "source", "source_check", "direct", "ottai")
    }
}
