package com.aes.gcm.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aes.gcm.data.Glucose
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.source.JugglucoHistory
import com.aes.gcm.source.SourceCheck
import com.aes.gcm.source.XdripBroadcastReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val readings by ReadingRepository.readings.collectAsStateWithLifecycle()
    var unit by remember {
        mutableStateOf(if (prefs.getString("unit", "mgdl") == "mmol") Glucose.Unit.MMOL else Glucose.Unit.MGDL)
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var historyStatus by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Tick every 30 s so "x min ago" and the chart's right edge stay current.
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }

    fun importHistory() {
        if (!SourceCheck.historyAllowed(SourceCheck.Settings(context).checkOn)) {
            historyStatus = "Not imported: \"Only take readings from apps I allow\" is on, and Android can't say which app answers."
            return
        }
        historyStatus = "Importing…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { JugglucoHistory.fetch() }
            historyStatus = result.fold(
                onSuccess = { list ->
                    // Ask again: the switch may have been turned on while the import was running.
                    if (SourceCheck.historyAllowed(SourceCheck.Settings(context).checkOn)) {
                        ReadingRepository.addAll(list)
                        "Imported ${list.size} readings."
                    } else {
                        "Not imported: the switch was turned on."
                    }
                },
                onFailure = { "Couldn't reach the web server on this phone. Turn it on in JugglucoNG or xDrip+." },
            )
        }
    }

    // Quietly try to fill history once when the screen opens; it's fine if the server is off.
    LaunchedEffect(Unit) {
        if (!SourceCheck.historyAllowed(SourceCheck.Settings(context).checkOn)) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) { JugglucoHistory.fetch(count = 300) }
        result.getOrNull()?.let {
            if (SourceCheck.historyAllowed(SourceCheck.Settings(context).checkOn)) ReadingRepository.addAll(it)
        }
    }

    val latest = readings.lastOrNull()
    val isStale = latest == null || now - latest.timeMs > Glucose.STALE_MS
    val todayStats = Glucose.stats(Glucose.today(readings, now))

    Column(
        Modifier
            .fillMaxSize()
            .background(GcmColors.Page)
            .verticalScroll(rememberScrollState()),
    ) {
        Header(
            value = latest?.takeUnless { isStale }?.let { Glucose.format(it.mgdl, unit) },
            arrow = latest?.takeUnless { isStale }?.let { Glucose.arrow(it.trend) }.orEmpty(),
            unit = unit,
            ageText = latest?.let { ageText(now - it.timeMs) },
            onToggleUnit = {
                unit = if (unit == Glucose.Unit.MGDL) Glucose.Unit.MMOL else Glucose.Unit.MGDL
                prefs.edit().putString("unit", if (unit == Glucose.Unit.MMOL) "mmol" else "mgdl").apply()
            },
        )

        Column(Modifier.padding(horizontal = 14.dp)) {
            Spacer(Modifier.height(14.dp))
            TirCard(todayStats)
            Spacer(Modifier.height(14.dp))
            ChartCard(readings, now, unit)
            Spacer(Modifier.height(14.dp))
            DirectSensorCard()
            Spacer(Modifier.height(14.dp))
            val sourcePrefs = remember { context.getSharedPreferences(XdripBroadcastReceiver.SOURCE_PREFS, Context.MODE_PRIVATE) }
            SetupCard(
                sourceInfo = remember(latest) { sourcePrefs.getString(XdripBroadcastReceiver.KEY_SOURCE_INFO, null) },
                sensorStartedMs = remember(latest) { sourcePrefs.getLong(XdripBroadcastReceiver.KEY_SENSOR_STARTED, 0L) },
                nowMs = now,
                hasData = latest != null,
                historyStatus = historyStatus,
                onImport = ::importHistory,
            )
            Spacer(Modifier.height(14.dp))
            SourceCheckCard(now)
            Text(
                "Not a medical device. Check with a finger-prick meter or the official Ottai app before treatment decisions.",
                color = GcmColors.TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 18.dp, horizontal = 4.dp),
            )
        }
    }
}


@Composable
private fun SetupCard(
    sourceInfo: String?,
    sensorStartedMs: Long,
    nowMs: Long,
    hasData: Boolean,
    historyStatus: String?,
    onImport: () -> Unit,
) {
    WhiteCard {
        Text(if (hasData) "Reading source" else "Or read through JugglucoNG / xDrip+", fontSize = 17.sp, fontWeight = FontWeight.Medium)
        if (hasData) {
            val day = if (sensorStartedMs > 0L && sensorStartedMs < nowMs) (nowMs - sensorStartedMs) / 86_400_000L + 1 else null
            Text(
                listOfNotNull(sourceInfo ?: "xDrip-format broadcast", day?.let { "sensor day $it" }).joinToString(" · "),
                color = GcmColors.TextMuted,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        } else {
            Text(
                "Works with any sensor that JugglucoNG or xDrip+ can read (Ottai, Libre, Dexcom and more).\n" +
                    "1. Install JugglucoNG and connect it to your sensor.\n" +
                    "2. In JugglucoNG: Settings > Broadcast > xDrip broadcast, and tick \"GCM Reader\".\n" +
                    "3. Optional, for past readings: Settings > Web server > on. Then tap Import history.",
                color = Color(0xFF444A52),
                fontSize = 14.sp,
                lineHeight = 21.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onImport) { Text("Import history") }
            Spacer(Modifier.width(12.dp))
            historyStatus?.let { Text(it, fontSize = 13.sp, color = GcmColors.TextMuted) }
        }
    }
}

