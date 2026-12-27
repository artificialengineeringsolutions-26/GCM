package com.aes.gcm.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aes.gcm.data.Basis
import com.aes.gcm.data.Glucose
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Glucose chart of [basis], the readings of the last [spanMs], with the 70–180 target band, grid lines and a
 * touch cursor that shows the reading under your finger.
 */
@Composable
fun GlucoseChart(
    basis: Basis,
    spanMs: Long,
    nowMs: Long,
    unit: Glucose.Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    var touchX by remember { mutableStateOf<Float?>(null) }
    val start = nowMs - spanMs
    // The finger picks from these only. What was left out is drawn apart, and never read out as a value.
    val visible = basis.used
    val yMax = max(250.0, ((visible + basis.leftOut).maxOfOrNull { it.mgdl } ?: 0.0) + 20.0)
    val gridValues = if (unit == Glucose.Unit.MGDL) listOf(50.0, 100.0, 150.0, 200.0, 250.0, 300.0, 350.0, 400.0)
    else listOf(3.0, 6.0, 9.0, 12.0, 15.0, 18.0, 21.0).map { it * Glucose.MGDL_PER_MMOL }
    val labelStyle = TextStyle(color = GcmColors.TextMuted, fontSize = 11.sp)
    val timeFmt = remember { SimpleDateFormat("H:mm", Locale.getDefault()) }

    Box(modifier.fillMaxWidth().height(260.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(260.dp)
                .pointerInput(Unit) {
                    detectTapGestures(onPress = { touchX = it.x; tryAwaitRelease(); touchX = null })
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { touchX = it.x },
                        onDragEnd = { touchX = null },
                        onDragCancel = { touchX = null },
                    ) { change, _ -> touchX = change.position.x }
                },
        ) {
            val axisW = 36.dp.toPx()
            val bottomH = 22.dp.toPx()
            val plotW = size.width - axisW
            val plotH = size.height - bottomH
            fun x(t: Long) = ((t - start).toFloat() / spanMs) * plotW
            fun y(v: Double) = (plotH - (v / yMax) * plotH).toFloat()

            // Target band
            drawRect(GcmColors.Band, Offset(0f, y(Glucose.HIGH_MGDL)), Size(plotW, y(Glucose.LOW_MGDL) - y(Glucose.HIGH_MGDL)))
            drawLimit(y(Glucose.HIGH_MGDL), plotW, GcmColors.High)
            drawLimit(y(Glucose.LOW_MGDL), plotW, GcmColors.Low)

            // Grid + right-side labels
            for (g in gridValues) {
                if (g > yMax) continue
                val gy = y(g)
                drawLine(GcmColors.Grid, Offset(0f, gy), Offset(plotW, gy), 1f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
                val layout = measurer.measure(Glucose.format(g, unit), labelStyle)
                drawText(layout, topLeft = Offset(plotW + 6.dp.toPx(), gy - layout.size.height / 2f))
            }
            drawLine(GcmColors.Grid, Offset(0f, plotH), Offset(plotW, plotH), 2f)

            // Time labels: about four, on whole hours
            val stepH = when {
                spanMs <= 3 * 3_600_000L -> 1
                spanMs <= 8 * 3_600_000L -> 2
                spanMs <= 12 * 3_600_000L -> 3
                else -> 6
            }
            val stepMs = stepH * 3_600_000L
            val tz = java.util.TimeZone.getDefault()
            var t = ((start + tz.getOffset(start)) / stepMs + 1) * stepMs - tz.getOffset(start)
            while (t < nowMs) {
                val tx = x(t)
                drawLine(GcmColors.Grid, Offset(tx, plotH), Offset(tx, plotH + 4.dp.toPx()), 2f)
                val layout = measurer.measure(timeFmt.format(Date(t)), labelStyle)
                drawText(layout, topLeft = Offset(tx - layout.size.width / 2f, plotH + 6.dp.toPx()))
                t += stepMs
            }

            // Readings
            val dot = if (spanMs <= 3 * 3_600_000L) 3.dp.toPx() else 2.dp.toPx()
            for (r in basis.leftOut) {
                drawCircle(Color(0xFF9AA0A8), dot, Offset(x(r.timeMs), y(r.mgdl)), style = Stroke(width = 1.dp.toPx()))
            }
            for (r in visible) {
                drawCircle(colorFor(r.mgdl), dot, Offset(x(r.timeMs), y(r.mgdl)))
            }

            // Touch cursor
            val tx = touchX
            if (tx != null && visible.isNotEmpty() && tx <= plotW) {
                val target = start + (tx / plotW * spanMs).toLong()
                val r = visible.minBy { abs(it.timeMs - target) }
                val rx = x(r.timeMs)
                drawLine(GcmColors.Blue, Offset(rx, 0f), Offset(rx, plotH), 2f)
                drawCircle(Color.White, dot * 2.2f, Offset(rx, y(r.mgdl)))
                drawCircle(colorFor(r.mgdl), dot * 1.6f, Offset(rx, y(r.mgdl)))
                val text = "${timeFmt.format(Date(r.timeMs))}  ${Glucose.format(r.mgdl, unit)} ${unit.label}"
                val layout = measurer.measure(text, TextStyle(color = Color(0xFF222222), fontSize = 13.sp))
                val pad = 8.dp.toPx()
                val boxW = layout.size.width + pad * 2
                val boxX = (rx - boxW / 2).coerceIn(0f, plotW - boxW)
                drawRoundRect(Color.White, Offset(boxX, 0f), Size(boxW, layout.size.height + pad * 2), CornerRadius(12f))
                drawText(layout, topLeft = Offset(boxX + pad, pad))
            }
        }
    }
}

private fun DrawScope.drawLimit(y: Float, w: Float, color: Color) {
    drawLine(color.copy(alpha = 0.6f), Offset(0f, y), Offset(w, y), 2f)
}

fun colorFor(mgdl: Double): Color = when {
    mgdl < Glucose.LOW_MGDL -> GcmColors.Low
    mgdl > Glucose.HIGH_MGDL -> GcmColors.High
    else -> GcmColors.InRange
}
