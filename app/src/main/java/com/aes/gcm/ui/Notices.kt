package com.aes.gcm.ui

import com.aes.gcm.data.Glucose
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.source.SourceCheck
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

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
    if (ReadingRepository.clockDisagrees(ahead.clockOffMs)) add(
        "The phone's clock and the sensor disagree by about ${span(ahead.clockOffMs)}: the phone is " +
            "${if (ahead.clockOffMs < 0) "behind" else "ahead"}. Readings from the sensor are still shown. " +
            "Check the phone's date and time.",
    )
    if (ahead.waitingList.any { it.timeMs !in ahead.hidden }) add(
        "${count(ahead.waiting, "reading from the sensor is", "readings from the sensor are")} dated later than this phone's clock, " +
            "so the clock is wrong now or was wrong then. Nothing is lost: they show once the clock has reached their time. " +
            "Check the phone's date and time.",
    )
    if (ahead.list.any { it.reading.timeMs !in ahead.hidden }) add(
        "${count(ahead.setAside, "stored reading was", "stored readings were")} set aside and not shown: " +
            "dated later than this phone's clock. Check the phone's date and time.",
    )
    if (ahead.refused > 0) add(
        "${count(ahead.refused, "new reading was", "new readings were")} not accepted: " +
            "dated later than this phone's clock. Check the phone's date and time.",
    )
}

private fun span(ms: Long): String {
    val min = (kotlin.math.abs(ms) + 30_000L) / 60_000L
    return if (min < 120) "$min minutes" else if (min < 2880) "${min / 60} hours" else "${min / 1440} days"
}

private fun count(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

/** True while a notice shows that the user may hide: about stored readings, which stay in the list. */
internal fun canHide(ahead: ReadingRepository.Ahead): Boolean =
    ahead.waitingList.any { it.timeMs !in ahead.hidden } || ahead.list.any { it.reading.timeMs !in ahead.hidden }

/** One line of the list of wrongly dated readings. */
internal data class AsideLine(val what: String, val why: String)

/**
 * The list the user can open, also when the notice is hidden: the time on the reading, its value, where it came from,
 * and why it is not shown. The oldest first.
 */
internal fun asideLines(ahead: ReadingRepository.Ahead, unit: Glucose.Unit, zone: TimeZone = TimeZone.getDefault()): List<AsideLine> {
    val day = SimpleDateFormat("d MMM yyyy, H:mm", Locale.ENGLISH).apply { timeZone = zone }
    fun what(r: Reading) = "${day.format(Date(r.timeMs))} · ${Glucose.format(r.mgdl, unit)} ${unit.label} · ${ReadingSource.label(r.source)}"
    val aside = ahead.list.map {
        it.reading.timeMs to AsideLine(what(it.reading), "Not shown: this is later than the phone's clock, which said ${day.format(Date(it.clockMs))}.")
    }
    val waiting = ahead.waitingList.map { it.timeMs to AsideLine(what(it), "Not shown yet: this is later than the phone's clock. It shows once the clock has reached it.") }
    return (aside + waiting).sortedBy { it.first }.map { it.second }
}
