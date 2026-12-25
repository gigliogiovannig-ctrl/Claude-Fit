package it.giglio.claudefit.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF0B5C55),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB9ECE4),
    onPrimaryContainer = Color(0xFF00201D),
    secondaryContainer = Color(0xFFD3E6E2),
    onSecondaryContainer = Color(0xFF0C1F1C),
    tertiary = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7FD6CB),
    onPrimary = Color(0xFF003732),
    primaryContainer = Color(0xFF0B4F49),
    onPrimaryContainer = Color(0xFFB9ECE4),
    secondaryContainer = Color(0xFF334B47),
    onSecondaryContainer = Color(0xFFD3E6E2),
    tertiary = Color(0xFFFFB4AB),
)

@Composable
fun ClaudeFitTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
