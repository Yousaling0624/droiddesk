package com.droiddesk.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DroidColors = darkColorScheme(
    primary = Color(0xFF6EE7FF),
    onPrimary = Color(0xFF001018),
    secondary = Color(0xFFA78BFA),
    onSecondary = Color(0xFF14002A),
    tertiary = Color(0xFF34D399),
    background = Color(0xFF070B12),
    onBackground = Color(0xFFE6EDF7),
    surface = Color(0xFF0E1522),
    onSurface = Color(0xFFE6EDF7),
    surfaceVariant = Color(0xFF182233),
    onSurfaceVariant = Color(0xFF9FB0C7),
    outline = Color(0xFF2B3A50),
    error = Color(0xFFFF6B81),
)

@Composable
fun DroidDeskTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DroidColors, content = content)
}
