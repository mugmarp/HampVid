package com.hamp.vid.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hamp.vid.data.AppThemeMode

@Immutable
data class HampVidSemanticColors(
    val isDark: Boolean,
    val cardBackground: Color,
    val foregroundMuted: Color,
    val success: Color,
    val successAlt: Color,
    val destructive: Color,
    val destructiveSoftBg: Color,
    val destructiveSoftBorder: Color,
    val destructiveText: Color
)

private val HampVidDarkSemanticColors = HampVidSemanticColors(
    isDark = true,
    cardBackground = HampVidColors.CardBackground,
    foregroundMuted = HampVidColors.ForegroundMuted,
    success = HampVidColors.Success,
    successAlt = HampVidColors.SuccessAlt,
    destructive = HampVidColors.Destructive,
    destructiveSoftBg = HampVidColors.DestructiveSoftBg,
    destructiveSoftBorder = HampVidColors.DestructiveSoftBorder,
    destructiveText = HampVidColors.DestructiveText
)

private val HampVidLightSemanticColors = HampVidSemanticColors(
    isDark = false,
    cardBackground = HampVidLightColors.CardBackground,
    foregroundMuted = HampVidLightColors.ForegroundMuted,
    success = HampVidLightColors.Success,
    successAlt = HampVidLightColors.SuccessAlt,
    destructive = HampVidLightColors.Destructive,
    destructiveSoftBg = HampVidLightColors.DestructiveSoftBg,
    destructiveSoftBorder = HampVidLightColors.DestructiveSoftBorder,
    destructiveText = HampVidLightColors.DestructiveText
)

val LocalHampVidSemanticColors = staticCompositionLocalOf { HampVidDarkSemanticColors }

object HampVidSemantic {
    val colors: HampVidSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalHampVidSemanticColors.current
}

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

private val HampVidLightColorScheme = lightColorScheme(
    primary = HampVidLightColors.Primary,
    onPrimary = HampVidLightColors.PrimaryForeground,
    primaryContainer = HampVidLightColors.Primary.copy(alpha = 0.12f),
    onPrimaryContainer = HampVidLightColors.OnPrimaryContainer,
    secondary = HampVidLightColors.BackgroundHover,
    onSecondary = HampVidLightColors.Foreground,
    secondaryContainer = HampVidLightColors.BackgroundElevated,
    onSecondaryContainer = HampVidLightColors.ForegroundSecondary,
    background = HampVidLightColors.Background,
    onBackground = HampVidLightColors.Foreground,
    surface = HampVidLightColors.BackgroundElevated,
    onSurface = HampVidLightColors.Foreground,
    surfaceVariant = HampVidLightColors.BackgroundHover,
    onSurfaceVariant = HampVidLightColors.ForegroundSecondary,
    outline = HampVidLightColors.BorderLight,
    outlineVariant = HampVidLightColors.Border,
    error = HampVidLightColors.Destructive,
    onError = HampVidLightColors.PrimaryForeground
)

private val HampVidShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

fun resolveDarkTheme(themeMode: AppThemeMode, systemInDarkTheme: Boolean): Boolean = when (themeMode) {
    AppThemeMode.SYSTEM -> systemInDarkTheme
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
}

@Composable
fun HampVidTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    darkTheme: Boolean = resolveDarkTheme(themeMode, isSystemInDarkTheme()),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) HampVidDarkColorScheme else HampVidLightColorScheme
    val semanticColors = if (darkTheme) HampVidDarkSemanticColors else HampVidLightSemanticColors
    CompositionLocalProvider(LocalHampVidSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = HampVidTypography,
            shapes = HampVidShapes,
            content = content
        )
    }
}
