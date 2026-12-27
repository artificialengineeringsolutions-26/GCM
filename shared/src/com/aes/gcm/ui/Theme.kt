package com.aes.gcm.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object GcmColors {
    val Blue = Color(0xFF4F7CF0)
    val BlueLight = Color(0xFF6FA3F5)
    val Teal = Color(0xFF8FD3D0)
    val Band = Color(0xFFEFF3FE)
    val Low = Color(0xFFE5534B)
    val High = Color(0xFFF2B33D)
    val InRange = Color(0xFF3FB27F)
    val Grid = Color(0xFFDADDE3)
    /** White on either is above 6 to 1, and so is [StoppedPage] on white. */
    val Stopped = Color(0xFFB3261E)
    val StoppedPage = Color(0xFF414853)
    val TextMuted = Color(0xFF8A8F98)
    val Page = Color(0xFFF3F6FB)
}

@Composable
fun GcmTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(primary = GcmColors.Blue, background = GcmColors.Page),
        content = content,
    )
}
