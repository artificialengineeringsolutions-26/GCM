package com.aes.gcm.ui

import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.source.SourceCheck

/** What the user must know about the readings on the screen, in plain words. */
internal fun notices(state: SourceCheck.State, ahead: ReadingRepository.Ahead): List<String> = buildList {
    when (state) {
        SourceCheck.State.OFF -> add("Readings from other apps on this phone are being accepted.")
        SourceCheck.State.ON -> Unit
        SourceCheck.State.UNREADABLE -> add(
            "Your choice about readings from other apps could not be read. To be safe they are refused, and so is import. " +
                "Please choose again below.",
        )
    }
    if (ahead.setAside > 0) add(
        "${count(ahead.setAside, "stored reading was", "stored readings were")} set aside and not shown: " +
            "the time on them is later than this phone's clock. Check the phone's date and time.",
    )
    if (ahead.refused > 0) add(
        "${count(ahead.refused, "new reading was", "new readings were")} not accepted: " +
            "the time on them is later than this phone's clock. Check the phone's date and time.",
    )
}

private fun count(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"
