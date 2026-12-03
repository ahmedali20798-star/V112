package com.canon.multicampro.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val DarkStudioColorScheme = darkColorScheme(
    primary = FocusCyan,
    secondary = ChampagneAccent,
    tertiary = TallyRed,
    background = StudioObsidian,
    surface = StudioSurface,
    surfaceVariant = StudioSurfaceElevated,
    onPrimary = StudioObsidian,
    onSecondary = StudioIvory,
    onBackground = StudioIvory,
    onSurface = StudioIvory,
    outline = StudioBorder
)

@Composable
fun DarkStudioProTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkStudioColorScheme,
        content = content
    )
}
