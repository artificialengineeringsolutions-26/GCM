package com.aes.gcm.source

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Decides whether a reading that comes from another app may enter GCM Reader.
 *
 * Any app on the phone can send the xDrip+ broadcast, and any app can answer on 127.0.0.1:17580. With the check
 * off both are accepted. With it on, or when the setting cannot be read:
 *  - a broadcast is accepted only when Android names the sender and the user has allowed that app;
 *  - history import is refused, because Android does not say which app answers on a port of this phone.
 * Readings from the directly connected sensor never pass through here and are never refused.
 *
 * Android names the sender only from Android 14, and only when the sending app agrees to share its name.
 */
object SourceCheck {

    enum class Verdict { ACCEPT, REFUSE_NO_NAME, REFUSE_NOT_ALLOWED }

    /** UNREADABLE is treated like ON everywhere, and the screen says so. */
    enum class State { OFF, ON, UNREADABLE }

    /** [sender] is the package Android vouches for, never a name taken from the message itself. */
    fun broadcast(state: State, sender: String?, allowed: Set<String>): Verdict = when {
        state == State.OFF -> Verdict.ACCEPT
        sender.isNullOrBlank() -> Verdict.REFUSE_NO_NAME
        sender in allowed -> Verdict.ACCEPT
        else -> Verdict.REFUSE_NOT_ALLOWED
    }

    /**
     * The choice is stored twice, in the app's settings and in a small file. Off needs both to say off, or neither
     * to have been written yet (the user has never chosen). Anything else means one of them was lost or damaged.
     */
    fun state(setting: String?, copy: String?): State = when {
        setting == null && copy == null -> DEFAULT
        setting == ON && copy == ON -> State.ON
        setting == OFF && copy == OFF -> State.OFF
        else -> State.UNREADABLE
    }

    /** What the user has chosen, and what was refused since the last choice. */
    class Settings internal constructor(private val prefs: SharedPreferences, private val copy: File) {
        constructor(context: Context) : this(
            context.getSharedPreferences("source_check", Context.MODE_PRIVATE),
            File(context.filesDir, "source_check.txt"),
        )

        val state: State
            get() = try {
                state(prefs.getString(KEY_STATE, null), if (copy.exists()) copy.readText().trim() else null)
            } catch (e: Exception) {
                State.UNREADABLE
            }

        // commit, not apply: the choice must be on the phone before the screen says so.
        @SuppressLint("ApplySharedPref")
        fun choose(on: Boolean) {
            val word = if (on) ON else OFF
            // If either write fails the two differ, and the state is UNREADABLE: closed.
            runCatching { copy.writeText(word) }
            prefs.edit().remove(KEY_STATE).remove(KEY_REFUSED).remove(KEY_REFUSED_APP).putString(KEY_STATE, word).commit()
        }

        val allowed: Set<String>
            get() = runCatching { prefs.getStringSet(KEY_ALLOWED, null)?.toSet() }.getOrNull().orEmpty()
        val refused: Int get() = runCatching { prefs.getInt(KEY_REFUSED, 0) }.getOrDefault(0)

        /** The last app that was named by Android and refused, so the user can allow it. */
        val refusedApp: String? get() = runCatching { prefs.getString(KEY_REFUSED_APP, null) }.getOrNull()

        fun allow(app: String) = prefs.edit().putStringSet(KEY_ALLOWED, allowed + app).remove(KEY_REFUSED_APP).apply()

        fun remove(app: String) = prefs.edit().putStringSet(KEY_ALLOWED, allowed - app).apply()

        fun noteRefused(app: String?) {
            val e = prefs.edit().putInt(KEY_REFUSED, refused + 1)
            if (!app.isNullOrBlank()) e.putString(KEY_REFUSED_APP, app)
            e.apply()
        }
    }

    /** Until the user chooses. Off for now; the default is Mohamed's decision: ON would stop JugglucoNG and xDrip+ users. */
    val DEFAULT = State.OFF
    internal const val ON = "on"
    internal const val OFF = "off"
    internal const val KEY_STATE = "state"
    private const val KEY_ALLOWED = "allowed"
    private const val KEY_REFUSED = "refused"
    private const val KEY_REFUSED_APP = "refused_app"
}
