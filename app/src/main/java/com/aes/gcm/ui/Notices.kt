package com.aes.gcm.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

@Composable
internal fun NoticesCard(state: SourceCheck.State, ahead: ReadingRepository.Ahead, onPutBack: () -> Unit) {
    val lines = notices(state, ahead)
    if (lines.isEmpty()) return
    Column {
        WhiteCard {
            lines.forEachIndexed { i, line ->
                Text(line, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = if (i == 0) 0.dp else 10.dp))
            }
            if (ahead.canPutBack > 0) {
                Text(
                    "The time of ${ahead.canPutBack} of them has now come. Put them back only if the phone's clock was wrong before.",
                    fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 10.dp),
                )
                TextButton(onClick = onPutBack) { Text("Put them back") }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}
