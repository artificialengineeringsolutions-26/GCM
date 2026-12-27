package com.aes.gcm.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aes.gcm.data.Basis
import com.aes.gcm.data.Glucose

import com.aes.gcm.data.Reading

private val SPANS = CHART_HOURS.map { "${it}h" to it }

@Composable
fun ChartCard(readings: List<Reading>, now: Long, unit: Glucose.Unit) {
    var spanHours by remember { mutableStateOf(CHART_HOURS.first()) }
    val basis = remember(readings, spanHours, now) { Basis(readings.filter { it.timeMs in (now - spanHours * 3_600_000L)..now }) }
    WhiteCard {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for ((label, hours) in SPANS) {
                val selected = hours == spanHours
                Box(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 3.dp)
                        .background(if (selected) GcmColors.Band else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { spanHours = hours }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (selected) GcmColors.Blue else Color(0xFF555A63),
                        fontSize = 17.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
        Text("Current glucose", fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Text(
            if (basis.used.isEmpty()) "● No data in view" else "● ${basis.used.size} readings in view. ${basis.note.orEmpty()}",
            color = GcmColors.TextMuted,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        if (basis.leftOut.isNotEmpty()) {
            Text(
                "○ ${basis.leftOut.size} from another app or imported: drawn as grey rings, in no figure",
                color = GcmColors.TextMuted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        GlucoseChart(basis, spanHours * 3_600_000L, now, unit)
    }
}

/**
 * Draws what is inside only while it was worked out for the real time, see [ScreenTime]. Otherwise dashes, and
 * [again] is called so that it is worked out anew. This is the last check before anything reaches the screen.
 */
@Composable
fun Modifier.onlyAtTheRealTime(workedOutForMs: Long, again: () -> Unit): Modifier {
    val measurer = rememberTextMeasurer()
    return drawWithContent {
        if (ScreenTime.mayDraw(workedOutForMs, System.currentTimeMillis())) {
            drawContent()
        } else {
            drawRect(GcmColors.StoppedPage)
            drawText(measurer.measure("– –", TextStyle(color = Color.White, fontSize = 76.sp)), topLeft = Offset(22.dp.toPx(), 96.dp.toPx()))
            again()
        }
    }
}

@Composable
fun Header(
    value: String?,
    arrow: String,
    unit: Glucose.Unit,
    ageText: String?,
    source: String?,
    onToggleUnit: () -> Unit,
    stopped: String? = null,
    why: String? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(
                // Grey, not the app's colours, for as long as the sensor has stopped.
                Brush.linearGradient(
                    if (stopped != null) listOf(GcmColors.StoppedPage, GcmColors.StoppedPage) else listOf(GcmColors.Teal, GcmColors.BlueLight, GcmColors.Blue),
                    start = Offset(0f, 1200f),
                    end = Offset(1200f, 0f),
                ),
            )
            .statusBarsPadding()
            .padding(horizontal = 22.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("GCM", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onToggleUnit) {
                Text(unit.label, color = Color.White, fontSize = 15.sp)
            }
        }
        if (stopped != null) {
            StoppedTop(stopped, value, arrow, unit, ageText, source, why)
            return@Column
        }
        Spacer(Modifier.height(36.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value ?: "– –",
                color = Color.White,
                fontSize = 76.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (arrow.isNotEmpty()) {
                Text(arrow, color = Color.White, fontSize = 44.sp, modifier = Modifier.padding(start = 10.dp, bottom = 12.dp))
            }
        }
        Text(unit.label, color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp)
        if (source != null) {
            Text(source, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
        }
        Text(
            when {
                why != null -> why
                ageText == null -> "Waiting for the first reading"
                value == null -> "Last reading $ageText. Is JugglucoNG connected to the sensor?"
                else -> "Updated $ageText"
            },
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 6.dp, bottom = 22.dp),
        )
    }
}

/**
 * The top while the sensor has stopped. First the words, as large as they need to be. A number from another app
 * stands in a white box, smaller and dark, under the name of its source, so it cannot pass for the sensor's.
 */
@Composable
private fun StoppedTop(stopped: String, value: String?, arrow: String, unit: Glucose.Unit, ageText: String?, source: String?, why: String?) {
    Text(
        stopped,
        color = Color.White,
        fontSize = 24.sp,
        lineHeight = 31.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .background(GcmColors.Stopped, RoundedCornerShape(12.dp))
            .padding(16.dp),
    )
    if (value == null) {
        Text("– –", color = Color.White, fontSize = 76.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
        Text("There is no current reading." + (why?.let { " $it" } ?: ""), color = Color.White, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp, bottom = 22.dp))
        return
    }
    Column(
        Modifier
            .padding(top = 14.dp, bottom = 22.dp)
            .fillMaxWidth()
            .background(Color.White, RoundedCornerShape(12.dp))
            .padding(16.dp),
    ) {
        Text(source.orEmpty(), color = GcmColors.StoppedPage, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
        Text("$value ${unit.label} $arrow".trim(), color = GcmColors.StoppedPage, fontSize = 36.sp, lineHeight = 44.sp, modifier = Modifier.padding(top = 6.dp))
        Text(ageText.orEmpty(), color = GcmColors.StoppedPage, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
fun TirCard(readings: List<Reading>, now: Long) {
    val basis = remember(readings, now) { Basis(Glucose.today(readings, now)) }
    val stats = Glucose.stats(basis.used)
    WhiteCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "TIR",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .background(GcmColors.Blue, RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                    Text("  Today's TIR", fontSize = 19.sp, fontWeight = FontWeight.Medium)
                }
                Text(
                    if (stats.count == 0) "70–180 mg/dL · no readings yet"
                    else "70–180 mg/dL · low ${stats.lowPercent}% · high ${stats.highPercent}%",
                    color = GcmColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
                // How much the percentage rests on. Not in grey: one reading alone can say 100%.
                coveredText(basis.used, now)?.let {
                    Text(it, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp, end = 8.dp))
                }
                basis.note?.let {
                    Text(it, color = GcmColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp, end = 8.dp))
                }
            }
            Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                val pct = stats.tirPercent
                Canvas(Modifier.size(70.dp)) {
                    val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(GcmColors.Band, 0f, 360f, false, style = stroke)
                    if (pct != null) drawArc(GcmColors.InRange, -90f, 360f * pct / 100f, false, style = stroke)
                }
                Text(if (pct == null) "– –%" else "$pct%", color = GcmColors.Blue, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun WhiteCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) { content() }
    }
}
