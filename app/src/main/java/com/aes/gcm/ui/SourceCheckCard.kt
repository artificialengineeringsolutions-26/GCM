package com.aes.gcm.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aes.gcm.source.SourceCheck

/** The switch and the list of allowed apps. [nowMs] ticks, so refused readings show up while the screen is open. */
@Composable
internal fun SourceCheckCard(nowMs: Long) {
    val context = LocalContext.current
    val settings = remember { SourceCheck.Settings(context) }
    var changes by remember { mutableIntStateOf(0) }
    val state = remember(nowMs, changes) { State(settings.checkOn, settings.allowed.sorted(), settings.refused, settings.refusedApp) }
    var confirm by remember { mutableStateOf(false) }

    WhiteCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Only take readings from apps I allow", fontSize = 17.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Switch(checked = state.on, onCheckedChange = { on ->
                if (on) confirm = true else { settings.checkOn = false; confirm = false; changes++ }
            })
        }
        if (confirm && !state.on) {
            Note(
                "Turn on? If you read through JugglucoNG or xDrip+, new readings can stop: Android 14 or later is " +
                    "needed, and the other app must let Android share its name. Import history stops too. " +
                    "Direct reading from the sensor is not affected.",
            )
            Row {
                TextButton(onClick = { settings.checkOn = true; confirm = false; changes++ }) { Text("Turn on") }
                TextButton(onClick = { confirm = false }) { Text("Cancel") }
            }
        } else if (!state.on) {
            Note("Off: any app on this phone can send a reading to GCM Reader.")
        } else {
            Note(if (state.allowed.isEmpty()) "On. No app is allowed, so only the directly connected sensor is read." else "On. Allowed apps:")
            state.allowed.forEach { app ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(app, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { settings.remove(app); changes++ }) { Text("Remove") }
                }
            }
            if (state.refused > 0) Note("${state.refused} readings from other apps were refused.")
            state.refusedApp?.let { app ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "$app wants to send readings. Allow it only if you installed it to read your sensor.",
                        fontSize = 14.sp, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { settings.allow(app); changes++ }) { Text("Allow") }
                }
            }
        }
    }
}

private data class State(val on: Boolean, val allowed: List<String>, val refused: Int, val refusedApp: String?)

@Composable
private fun Note(text: String) =
    Text(text, color = Color(0xFF444A52), fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 6.dp))
