package com.hamp.vid.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val HampVidDarkColorScheme = darkColorScheme(
    primary = HampVidColors.Primary,
    onPrimary = HampVidColors.PrimaryForeground,
    primaryContainer = HampVidColors.Primary.copy(alpha = 0.18f),
    onPrimaryContainer = HampVidColors.Foreground,
    secondary = HampVidColors.BackgroundHover,
    onSecondary = HampVidColors.Foreground,
    secondaryContainer = HampVidColors.BackgroundElevated,
    onSecondaryContainer = HampVidColors.ForegroundSecondary,
    background = HampVidColors.Background,
    onBackground = HampVidColors.Foreground,
    surface = HampVidColors.BackgroundElevated,
    onSurface = HampVidColors.Foreground,
    surfaceVariant = HampVidColors.BackgroundHover,
    onSurfaceVariant = HampVidColors.ForegroundSecondary,
    outline = HampVidColors.BorderLight,
    outlineVariant = HampVidColors.Border,
    error = HampVidColors.Destructive,
    onError = HampVidColors.PrimaryForeground
)

private val HampVidShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun HampVidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = HampVidDarkColorScheme,
        typography = HampVidTypography,
        shapes = HampVidShapes,
        content = content
    )
}
