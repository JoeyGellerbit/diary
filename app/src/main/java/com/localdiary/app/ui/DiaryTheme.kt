package com.localdiary.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF386653),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBDF),
    onPrimaryContainer = Color(0xFF1C3A2B),
    secondaryContainer = Color(0xFFDFE8D8),
    onSecondaryContainer = Color(0xFF263D2B),
    background = Color(0xFFF8F7F2),
    surface = Color(0xFFF8F7F2),
    surfaceContainer = Color(0xFFF0EFE8),
    surfaceContainerLow = Color(0xFFFFFEFA),
    surfaceContainerHigh = Color(0xFFEDEFE7),
    surfaceContainerHighest = Color(0xFFE4E8DE),
    surfaceTint = Color(0xFF386653),
    onSurface = Color(0xFF242C27),
    onSurfaceVariant = Color(0xFF626B63),
    outlineVariant = Color(0xFFDDE1D8),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA5D1B8),
    primaryContainer = Color(0xFF284C3A),
    onPrimaryContainer = Color(0xFFD0EBDC),
    secondaryContainer = Color(0xFF37483B),
    onSecondaryContainer = Color(0xFFD7E8D7),
    background = Color(0xFF171D19),
    surface = Color(0xFF171D19),
    surfaceContainer = Color(0xFF222C24),
    surfaceContainerLow = Color(0xFF1E2721),
    surfaceContainerHigh = Color(0xFF2A352D),
    surfaceContainerHighest = Color(0xFF344238),
    surfaceTint = Color(0xFFA5D1B8),
    onSurface = Color(0xFFE1E7DF),
    onSurfaceVariant = Color(0xFFB5C0B5),
)

@Composable
fun DiaryTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}
