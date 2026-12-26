package com.skydive.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SkyBg = Color(0xFF0A0E1A)
val SkySurface = Color(0xFF11182B)
val SkySurfaceVariant = Color(0xFF1A243D)
val SkyCyan = Color(0xFF38BDF8)
val SkyPurple = Color(0xFFC084FC)
val SkyGreen = Color(0xFF10B981)
val SkyAmber = Color(0xFFF59E0B)
val SkyRed = Color(0xFFEF4444)
val SkyTextPrimary = Color(0xFFF8FAFC)
val SkyTextMuted = Color(0xFF94A3B8)

private val SkydiveDarkScheme = darkColorScheme(
    primary = SkyCyan,
    onPrimary = Color(0xFF041421),
    secondary = SkyPurple,
    onSecondary = Color(0xFF1A0930),
    background = SkyBg,
    onBackground = SkyTextPrimary,
    surface = SkySurface,
    onSurface = SkyTextPrimary,
    surfaceVariant = SkySurfaceVariant,
    onSurfaceVariant = SkyTextMuted,
    error = SkyRed
)

@Composable
fun SkydiveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SkydiveDarkScheme,
        content = content
    )
}
