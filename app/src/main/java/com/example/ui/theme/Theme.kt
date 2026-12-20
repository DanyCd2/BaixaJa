package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.example.domain.model.ThemeMode

private val BaixaJaLightColorScheme = lightColorScheme(
    primary = ElectricBlue,
    onPrimary = Color.White,
    primaryContainer = ElectricBlueContainerLight,
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = SignalTeal,
    onSecondary = Color.White,
    secondaryContainer = SignalTealContainerLight,
    onSecondaryContainer = Color(0xFF115E59),
    tertiary = WarmAmber,
    onTertiary = Color.White,
    tertiaryContainer = WarmAmberContainerLight,
    onTertiaryContainer = Color(0xFF92400E),
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceVariant,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = ErrorLight,
    onError = Color.White,
    errorContainer = ErrorContainerLight,
    onErrorContainer = Color(0xFF7F1D1D),
)

private val BaixaJaDarkColorScheme = darkColorScheme(
    primary = ElectricBlueLight,
    onPrimary = Color(0xFF0A192F),
    primaryContainer = ElectricBlueContainerDark,
    onPrimaryContainer = Color(0xFFBFDBFE),
    secondary = SignalTealLight,
    onSecondary = Color(0xFF042F2E),
    secondaryContainer = SignalTealContainerDark,
    onSecondaryContainer = Color(0xFF99F6E4),
    tertiary = WarmAmberLight,
    onTertiary = Color(0xFF2B1700),
    tertiaryContainer = WarmAmberContainerDark,
    onTertiaryContainer = Color(0xFFFDE68A),
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceVariant,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = ErrorDark,
    onError = Color(0xFF450A0A),
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFECACA),
)

@Composable
fun BaixaJaTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val useDarkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    MaterialTheme(
        colorScheme = if (useDarkTheme) BaixaJaDarkColorScheme else BaixaJaLightColorScheme,
        typography = BaixaJaTypography,
        shapes = BaixaJaShapes,
        content = content,
    )
}
