package com.aes.gcm.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.aes.gcm.data.Glucose
import com.aes.gcm.data.LastSensor
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.data.ReadingSource
import com.aes.gcm.data.ReadingTime
import com.aes.gcm.source.HistoryImport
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
    var historyStatus by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val sourceSettings = remember { SourceCheck.Settings(context) }
    var sourceState by remember { mutableStateOf(sourceSettings.state) }

    // The screen keeps no time of its own. Each time it is worked out, it reads the clock (`now`, below). A look only
    // says that it is time to work it out again.
    var looks by remember { mutableIntStateOf(0) }
    fun look() {
        looks++
        sourceState = sourceSettings.state
        if (ReadingRepository.clockMoved() || looks % 15 == 0) ReadingRepository.checkClock()
    }

    // While the app is in front, every 2 seconds, and at once when it comes to the front.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                look()
                delay(ScreenTime.LOOK_EVERY_MS)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { look() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { look() }

    // And at once when the phone wakes, is unlocked, or its clock is changed: the wait above does not count in sleep.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = look()
        }
        val wakes = IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        context.registerReceiver(receiver, wakes)
        onDispose { context.unregisterReceiver(receiver) }
    }

    val ahead by ReadingRepository.ahead.collectAsStateWithLifecycle()
    val historyImport = remember { HistoryImport({ sourceSettings.state == SourceCheck.State.OFF }) }

    fun importHistory() {
        historyStatus = "Importing…"
        scope.launch { historyStatus = withContext(Dispatchers.IO) { historyImport.byTheButton() } }
    }

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { historyImport.whenTheAppOpens() } }

    val storedFrom by ReadingRepository.currentFrom.collectAsStateWithLifecycle()
    // Until the readings were gone through again after a change of the clock, none of them is the current one.
    val currentFrom = if (ReadingRepository.clockMoved()) Long.MAX_VALUE else storedFrom
    val now = System.currentTimeMillis().also { looks }
    val latest = ReadingTime.current(readings, now, currentFrom)
    val lastSensor by ReadingRepository.lastSensor.collectAsStateWithLifecycle()
    val lastIsInReadings by ReadingRepository.lastIsInReadings.collectAsStateWithLifecycle()
    val top = shown(readings, now, unit, currentFrom, lastSensor, lastIsInReadings && !ReadingRepository.clockMoved())

    Column(
        Modifier
            .fillMaxSize()
            .onlyAtTheRealTime(now) { scope.launch { look() } }
            .background(GcmColors.Page)
            .verticalScroll(rememberScrollState()),
    ) {
        Header(
            value = top.value,
            arrow = top.arrow,
            unit = unit,
            ageText = top.age,
            source = top.source,
            stopped = top.stopped,
            why = top.why,
            onToggleUnit = {
                unit = if (unit == Glucose.Unit.MGDL) Glucose.Unit.MMOL else Glucose.Unit.MGDL
                prefs.edit().putString("unit", if (unit == Glucose.Unit.MMOL) "mmol" else "mgdl").apply()
            },
        )

        Column(Modifier.padding(horizontal = 14.dp)) {
            Spacer(Modifier.height(14.dp))
            if (lastSensor?.lost == LastSensor.Lost.USER_NOT_ASKED) SensorQuestionCard(ReadingRepository::readsSensor)
            NoticesCard(sourceState, ahead, unit, onPutBack = ReadingRepository::putBack, onHide = ReadingRepository::hideWronglyDated)
            if (top.stopped != null && lastSensor?.lost != LastSensor.Lost.USER_NOT_ASKED) {
                NoSensorCard(hadOne = lastSensor?.lost == null || lastSensor?.lost == LastSensor.Lost.ITS_READINGS, onConfirm = ReadingRepository::noSensorAnyMore)
            }
            TirCard(readings, now)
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
                source = latest?.source,
                historyStatus = historyStatus,
                onImport = ::importHistory,
            )
            Spacer(Modifier.height(14.dp))
            SourceCheckCard(now, sourceSettings, sourceState) { sourceState = sourceSettings.state }
            Text(
                "Not a medical device. Check with a finger-prick meter or the official Ottai app before treatment decisions.",
                color = GcmColors.TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 18.dp, horizontal = 4.dp),
            )
        }
    }
}


/** Asked once, at the first start. A card among the others, not a dialog: a number that comes in shows above it. */
@Composable
private fun SensorQuestionCard(onAnswer: (Boolean?) -> Unit) {
    WhiteCard {
        Text("Does this phone read a glucose sensor directly?", fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
        Text(
            "Yes: this app connects to the sensor itself. No: the readings come from another app, such as JugglucoNG or xDrip+.",
            fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 6.dp),
        )
        Row(Modifier.padding(top = 8.dp)) {
            Button(onClick = { onAnswer(true) }) { Text("Yes") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { onAnswer(false) }) { Text("No") }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { onAnswer(null) }) { Text("Not sure") }
        }
    }
    Spacer(Modifier.height(14.dp))
}

/** For someone who has stopped using a sensor on this phone for good. Two taps, so it is not done by accident. */
@Composable
private fun NoSensorCard(hadOne: Boolean, onConfirm: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    WhiteCard {
        if (!asking) {
            TextButton(onClick = { asking = true }) { Text(if (hadOne) "I no longer use a sensor on this phone" else "I do not use a sensor on this phone", fontSize = 15.sp) }
        } else {
            Text(
                "The red message will go away. If you do still use a sensor, you will not be told that it has stopped. " +
                    "The message comes back by itself after the next reading from a sensor.",
                fontSize = 15.sp, lineHeight = 21.sp,
            )
            Row(Modifier.padding(top = 8.dp)) {
                Button(onClick = { asking = false; onConfirm() }) { Text("I use no sensor") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { asking = false }) { Text("Keep the message") }
            }
        }
    }
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun SetupCard(
    sourceInfo: String?,
    sensorStartedMs: Long,
    nowMs: Long,
    source: String?,
    historyStatus: String?,
    onImport: () -> Unit,
) {
    WhiteCard {
        Text(if (source != null) "Reading source" else "Or read through JugglucoNG / xDrip+", fontSize = 17.sp, fontWeight = FontWeight.Medium)
        if (source == ReadingSource.SENSOR || source == ReadingSource.IMPORTED) {
            Text(
                if (source == ReadingSource.SENSOR) "The sensor connected to this phone" else "Imported from an app on this phone",
                color = GcmColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp),
            )
        } else if (source != null) {
            val day = if (sensorStartedMs > 0L && sensorStartedMs < nowMs) (nowMs - sensorStartedMs) / 86_400_000L + 1 else null
            Text(
                listOfNotNull("Another app", sourceInfo?.let { "it calls itself \"${it.take(60)}\"" }, day?.let { "sensor day $it" }).joinToString(" · "),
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

