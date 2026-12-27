package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val AmoledDarkColorScheme = darkColorScheme(
    primary = EmeraldSpeedBright,
    onPrimary = Color(0xFF00210B),
    primaryContainer = EmeraldContainerDark,
    onPrimaryContainer = Color(0xFFA7F3C9),
    secondary = CobaltBright,
    onSecondary = Color(0xFF001B3E),
    secondaryContainer = CobaltContainerDark,
    onSecondaryContainer = Color(0xFFD0E4FF),
    tertiary = CyanTelemetry,
    onTertiary = Color(0xFF001F25),
    background = AmoledBlack,
    onBackground = AmoledOnSurface,
    surface = AmoledBlack,
    onSurface = AmoledOnSurface,
    surfaceVariant = AmoledSurface,
    onSurfaceVariant = AmoledOnSurfaceVariant,
    surfaceContainerLowest = AmoledBlack,
    surfaceContainerLow = AmoledSurfaceLow,
    surfaceContainer = AmoledSurface,
    surfaceContainerHigh = AmoledSurfaceHigh,
    surfaceContainerHighest = Color(0xFF222222),
    outline = AmoledOutline,
    outlineVariant = Color(0xFF1F1F1F),
    error = CrimsonAccent,
    onError = Color(0xFF3B0004)
)

private val LightColorScheme = lightColorScheme(
    primary = EmeraldSpeed,
    onPrimary = Color.White,
    primaryContainer = EmeraldContainerLight,
    onPrimaryContainer = Color(0xFF003915),
    secondary = CobaltPrimary,
    onSecondary = Color.White,
    secondaryContainer = CobaltContainerLight,
    onSecondaryContainer = Color(0xFF001D3D),
    tertiary = CyanTelemetry,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLow = LightSurfaceElevated,
    surfaceContainer = LightSurfaceVariant,
    surfaceContainerHigh = Color(0xFFE1E8F2),
    outline = LightOutline,
    error = Color(0xFFD32F2F),
    onError = Color.White
)

val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

enum class ThemeMode {
    SYSTEM, DARK, LIGHT
}

@Composable
fun DownloadManagerTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    language: AppLanguage = AppLanguage.VI,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val colorScheme = if (darkTheme) AmoledDarkColorScheme else LightColorScheme
    val strings = stringsForLanguage(language)

    CompositionLocalProvider(LocalAppStrings provides strings) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content
        )
    }
}
