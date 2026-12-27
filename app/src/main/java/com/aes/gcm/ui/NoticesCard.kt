package com.aes.gcm.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aes.gcm.data.Glucose
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.source.SourceCheck

private const val LONGEST = 100

@Composable
internal fun NoticesCard(state: SourceCheck.State, ahead: ReadingRepository.Ahead, unit: Glucose.Unit, onPutBack: () -> Unit, onHide: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val lines = notices(state, ahead)
    val inList = ahead.setAside + ahead.waiting
    if (lines.isEmpty() && inList == 0) return
    Column {
        WhiteCard {
            lines.forEachIndexed { i, line ->
                Text(line, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = if (i == 0) 0.dp else 10.dp))
            }
            // The list stays within reach when its notice is hidden.
            if (canHide(ahead)) TextButton(onClick = onHide) { Text("Hide the notice, keep the readings") }
            if (inList > 0) {
                TextButton(onClick = { open = !open }) { Text(if (open) "Close the list" else "List of wrongly dated readings ($inList)") }
            }
            if (open && inList > 0) {
                val all = asideLines(ahead, unit)
                // The newest first. The list can be long after a wrong clock.
                all.asReversed().take(LONGEST).forEach {
                    Text(it.what, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
                    Text(it.why, fontSize = 13.sp, lineHeight = 18.sp, color = GcmColors.TextMuted)
                }
                if (all.size > LONGEST) Text("and ${all.size - LONGEST} older ones", fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
            // Offered only with the list open, so the user has seen what would come back.
            if (open && ahead.canPutBack > 0) {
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
