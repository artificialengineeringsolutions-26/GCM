package com.aes.gcm.source

import android.content.Context

/**
 * Decides whether a reading that comes from another app may enter GCM Reader.
 *
 * Any app on the phone can send the xDrip+ broadcast, and any app can answer on 127.0.0.1:17580. With the check
 * off (the default) both are accepted, as before. With it on:
 *  - a broadcast is accepted only when Android names the sender and the user has allowed that app;
 *  - history import is refused, because Android does not say which app answers on a port of this phone.
 * Readings from the directly connected sensor never pass through here and are never refused.
 *
 * Android names the sender only from Android 14, and only when the sending app agrees to share its name.
 */
object SourceCheck {

    enum class Verdict { ACCEPT, REFUSE_NO_NAME, REFUSE_NOT_ALLOWED }

    /** [sender] is the package Android vouches for, never a name taken from the message itself. */
    fun broadcast(checkOn: Boolean, sender: String?, allowed: Set<String>): Verdict = when {
        !checkOn -> Verdict.ACCEPT
        sender.isNullOrBlank() -> Verdict.REFUSE_NO_NAME
        sender in allowed -> Verdict.ACCEPT
        else -> Verdict.REFUSE_NOT_ALLOWED
    }

    fun historyAllowed(checkOn: Boolean): Boolean = !checkOn

    /** What the user has chosen, and what was refused since the check was turned on. */
    class Settings(context: Context) {
        private val prefs = context.applicationContext.getSharedPreferences("source_check", Context.MODE_PRIVATE)

        var checkOn: Boolean
            get() = prefs.getBoolean(KEY_ON, DEFAULT_ON)
            set(on) = prefs.edit().putBoolean(KEY_ON, on).remove(KEY_REFUSED).remove(KEY_REFUSED_APP).apply()

        val allowed: Set<String> get() = prefs.getStringSet(KEY_ALLOWED, emptySet()).orEmpty().toSet()
        val refused: Int get() = prefs.getInt(KEY_REFUSED, 0)

        /** The last app that was named by Android and refused, so the user can allow it. */
        val refusedApp: String? get() = prefs.getString(KEY_REFUSED_APP, null)

        fun allow(app: String) = prefs.edit().putStringSet(KEY_ALLOWED, allowed + app).remove(KEY_REFUSED_APP).apply()

        fun remove(app: String) = prefs.edit().putStringSet(KEY_ALLOWED, allowed - app).apply()

        fun noteRefused(app: String?) = prefs.edit().putInt(KEY_REFUSED, refused + 1)
            .apply { if (!app.isNullOrBlank()) putString(KEY_REFUSED_APP, app) }.apply()
    }

    /** Off until Mohamed decides: on, it can stop the readings of someone who relies on JugglucoNG or xDrip+. */
    const val DEFAULT_ON = false
    private const val KEY_ON = "on"
    private const val KEY_ALLOWED = "allowed"
    private const val KEY_REFUSED = "refused"
    private const val KEY_REFUSED_APP = "refused_app"
}
