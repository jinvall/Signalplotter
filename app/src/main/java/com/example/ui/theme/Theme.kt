package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val TacticalDarkColorScheme = darkColorScheme(
    primary = RadarCyan,
    onPrimary = ObsidianBg,
    primaryContainer = Color(0xFF003B47),
    onPrimaryContainer = Color(0xFF9DF0FF),
    secondary = SignalEmerald,
    onSecondary = ObsidianBg,
    secondaryContainer = Color(0xFF003D1F),
    onSecondaryContainer = Color(0xFF8CFFBC),
    tertiary = WarningAmber,
    onTertiary = ObsidianBg,
    tertiaryContainer = Color(0xFF473000),
    onTertiaryContainer = Color(0xFFFFDF99),
    error = WeakCoral,
    onError = ObsidianBg,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = RadarSurface,
    onSurface = TextPrimary,
    surfaceVariant = RadarSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerHigh = RadarSurfaceHigh,
    outline = OutlineSubtle
)

private val TacticalLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCBF3FA),
    onPrimaryContainer = Color(0xFF002026),
    secondary = LightSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC8F7DD),
    onSecondaryContainer = Color(0xFF002110),
    tertiary = LightTertiary,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE5B8),
    onTertiaryContainer = Color(0xFF2B1800),
    error = Color(0xFFC62828),
    onError = Color.White,
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    outline = LightOutline
)

@Composable
fun SignalLockTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) TacticalDarkColorScheme else TacticalLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = SignalLockTypography,
        content = content
    )
}
