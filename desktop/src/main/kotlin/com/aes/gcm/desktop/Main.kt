package com.aes.gcm.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.aes.gcm.data.Glucose
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingTime
import com.aes.gcm.source.JugglucoHistory
import com.aes.gcm.ui.ChartCard
import com.aes.gcm.ui.GcmColors
import com.aes.gcm.ui.GcmTheme
import com.aes.gcm.ui.Header
import com.aes.gcm.ui.onlyAtTheRealTime
import com.aes.gcm.ui.ScreenTime
import com.aes.gcm.ui.TirCard
import com.aes.gcm.ui.WhiteCard
import com.aes.gcm.ui.shown
import java.util.prefs.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val prefs: Preferences = Preferences.userRoot().node("com/aes/gcm")

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "GCM Reader",
        state = rememberWindowState(size = DpSize(460.dp, 900.dp)),
    ) {
        GcmTheme { DesktopHome() }
    }
}

/**
 * Windows home screen. Polls a Nightscout-style server every minute: JugglucoNG's web server
 * on the phone over Wi-Fi (http://<phone-ip>:17580), xDrip+'s web service, or a Nightscout site.
 */
@Composable
fun DesktopHome() {
    var serverUrl by remember { mutableStateOf(prefs.get("server", "")) }
    var draftUrl by remember { mutableStateOf(serverUrl) }
    var unit by remember { mutableStateOf(if (prefs.get("unit", "mgdl") == "mmol") Glucose.Unit.MMOL else Glucose.Unit.MGDL) }
    var readings by remember { mutableStateOf<List<Reading>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var looks by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    var refreshKey by remember { mutableStateOf(0) }

    LaunchedEffect(serverUrl, refreshKey) {
        if (serverUrl.isBlank()) return@LaunchedEffect
        while (true) {
            status = "Updating…"
            val result = withContext(Dispatchers.IO) { JugglucoHistory.fetch(serverUrl, count = 1500) }
            result.fold(
                onSuccess = { got ->
                    val cutoff = System.currentTimeMillis() - 3 * 86_400_000L
                    // They were taken by now. When the newest is dated later, the two clocks differ by that much.
                    readings = ReadingTime.notLaterThan(System.currentTimeMillis(), got.readings).filter { it.timeMs >= cutoff }
                    status = if (got.aheadTimes.isEmpty()) null else
                        "${got.aheadTimes.size} readings left out: their time is later than this computer's clock."
                },
                onFailure = { status = "Can't reach the server. Is the phone on the same Wi-Fi and the web server on?" },
            )
            delay(60_000)
        }
    }
    LaunchedEffect(Unit) {
        var clock = System.currentTimeMillis()
        var real = System.nanoTime() / 1_000_000
        while (true) {
            val clockNow = System.currentTimeMillis()
            val realNow = System.nanoTime() / 1_000_000
            // This computer's clock was changed, or it slept: what was fetched before is not shown, and is fetched again.
            if (ReadingTime.clockWasChanged(clock, real, clockNow, realNow)) {
                readings = emptyList()
                refreshKey++
            }
            clock = clockNow
            real = realNow
            looks++
            delay(ScreenTime.LOOK_EVERY_MS)
        }
    }

    val now = System.currentTimeMillis().also { looks } // read each time the screen is worked out
    val top = shown(readings, now, unit)

    Column(
        Modifier
            .fillMaxSize()
            .onlyAtTheRealTime(now) { scope.launch { looks++ } }
            .background(GcmColors.Page)
            .verticalScroll(rememberScrollState()),
    ) {
        Header(
            value = top.value,
            arrow = top.arrow,
            unit = unit,
            ageText = top.age,
            source = top.source,
            onToggleUnit = {
                unit = if (unit == Glucose.Unit.MGDL) Glucose.Unit.MMOL else Glucose.Unit.MGDL
                prefs.put("unit", if (unit == Glucose.Unit.MMOL) "mmol" else "mgdl")
            },
        )
        Column(Modifier.padding(horizontal = 14.dp)) {
            Spacer(Modifier.height(14.dp))
            TirCard(Glucose.today(readings, now))
            Spacer(Modifier.height(14.dp))
            ChartCard(readings, now, unit)
            Spacer(Modifier.height(14.dp))
            WhiteCard {
                Text("Reading source", fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Phone running JugglucoNG: turn on Settings › Web server, untick \"Local only\", " +
                        "and enter http://<phone's Wi-Fi IP>:17580 below. " +
                        "Or enter a Nightscout address (add ?token=… if it needs one).",
                    color = Color(0xFF444A52),
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
                )
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    singleLine = true,
                    placeholder = { Text("http://192.168.1.20:17580") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        serverUrl = draftUrl.trim()
                        prefs.put("server", serverUrl)
                        refreshKey++
                    }) { Text(if (draftUrl.trim() == serverUrl && serverUrl.isNotBlank()) "Refresh" else "Connect") }
                    Spacer(Modifier.width(12.dp))
                    status?.let { Text(it, fontSize = 13.sp, color = GcmColors.TextMuted) }
                }
            }
            Text(
                "Not a medical device. Check with a finger-prick meter or the official Ottai app before treatment decisions.",
                color = GcmColors.TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 18.dp, horizontal = 4.dp),
            )
        }
    }
}
