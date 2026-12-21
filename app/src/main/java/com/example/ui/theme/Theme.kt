package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val VoxModDarkColorScheme = darkColorScheme(
    primary = SignalCyan,
    onPrimary = InkOnAccent,
    primaryContainer = SignalCyanDim,
    onPrimaryContainer = SignalCyan,
    secondary = SignalAmber,
    onSecondary = InkOnAccent,
    secondaryContainer = SignalAmberDim,
    onSecondaryContainer = SignalAmber,
    tertiary = SignalCoral,
    onTertiary = InkPrimary,
    tertiaryContainer = SignalCoralDim,
    onTertiaryContainer = SignalCoral,
    background = StudioBg,
    onBackground = InkPrimary,
    surface = StudioSurface,
    onSurface = InkPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = StudioBg,
    surfaceContainerLow = StudioSurface,
    surfaceContainer = StudioSurfaceElevated,
    surfaceContainerHigh = StudioSurfaceHigh,
    surfaceContainerHighest = StudioOutline,
    outline = StudioOutline,
    outlineVariant = StudioOutlineBright,
    error = SignalCoral,
    onError = InkPrimary,
    errorContainer = SignalCoralDim,
    onErrorContainer = SignalCoral
)

val VoxModShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun VoxModTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VoxModDarkColorScheme,
        typography = VoxModTypography,
        shapes = VoxModShapes,
        content = content
    )
}
