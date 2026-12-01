package com.mehedi364.radiolink.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = Gold400,
    onPrimary = Emerald900,
    secondary = Gold600,
    onSecondary = Slate100,
    tertiary = Gold500,
    onTertiary = Emerald900,
    background = Emerald900,
    onBackground = Slate100,
    surface = Emerald800,
    onSurface = Slate100,
    surfaceVariant = Emerald700,
    onSurfaceVariant = Slate300,
    error = Red500,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = Gold600,
    onPrimary = Color.White,
    secondary = Gold400,
    onSecondary = Emerald900,
    tertiary = Gold500,
    onTertiary = Emerald900,
    background = Color(0xFFF8FAFC),
    onBackground = Emerald900,
    surface = Color.White,
    onSurface = Emerald900,
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Emerald700,
    error = Red500,
    onError = Color.White
)

@Composable
fun RadioLinkTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = RadioLinkTypography,
        content = content
    )
}
