package com.aes.gcm.source

import com.aes.gcm.data.ReadingRepository

/**
 * History import from this phone's own web address, by itself when the app opens and by the button.
 * Both ask the source check before the import and again after it, because the user may have changed it meanwhile.
 */
class HistoryImport(
    private val otherAppsAccepted: () -> Boolean,
    private val fetch: (Int) -> Result<JugglucoHistory.Import> = { JugglucoHistory.fetch(count = it) },
) {
    /** Quietly fills the last hours when the app opens. It's fine if the server is off. */
    fun whenTheAppOpens() {
        if (otherAppsAccepted()) fetch(300).getOrNull()?.let(::store)
    }

    /** Returns what to tell the user. */
    fun byTheButton(): String {
        if (!otherAppsAccepted()) return REFUSED
        val got = fetch(1500).getOrElse { return "Couldn't reach the web server on this phone. Turn it on in JugglucoNG or xDrip+." }
        if (!store(got)) return REFUSED
        val left = got.aheadTimes.size
        return "Imported ${got.readings.size} readings." +
            if (left == 0) "" else " $left not accepted: their time is later than this phone's clock."
    }

    private fun store(got: JugglucoHistory.Import): Boolean {
        if (!otherAppsAccepted()) return false
        ReadingRepository.addAll(got.readings)
        ReadingRepository.noteRefused(got.aheadTimes)
        return true
    }

    private companion object {
        const val REFUSED = "Not imported: GCM Reader is set to take readings only from apps you allow, and Android can't say which app answers."
    }
}
