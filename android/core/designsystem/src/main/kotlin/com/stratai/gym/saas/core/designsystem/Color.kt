package com.stratai.gym.saas.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/** Brand and status colors that are not part of the Material 3 scheme. Values come from the prototype in `proto/`. */
object BrandColors {
    val orange = Color(0xFFEA580C)
    val teal = Color(0xFF0D9488)
    val primaryTint = Color(0xFFFFEDE7)
    val success = Color(0xFF059669)
    val onSuccess = Color(0xFF1C1C1C)
    val warning = Color(0xFFB45309)
    val onWarning = Color(0xFFFFFFFF)
}

internal val LightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFFA33900),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCC4900),
    onPrimaryContainer = Color(0xFFFFFBFF),
    secondary = Color(0xFF006A61),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF86F2E4),
    onSecondaryContainer = Color(0xFF004D46),
    tertiary = Color(0xFF005DA8),
    onTertiary = Color(0xFFFFFFFF),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF9F9F9),
    onBackground = Color(0xFF1A1C1C),
    surface = Color(0xFFF9F9F9),
    onSurface = Color(0xFF1A1C1C),
    surfaceVariant = Color(0xFFFFDBCE),
    onSurfaceVariant = Color(0xFF5A4138),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3F3),
    surfaceContainer = Color(0xFFEEEEEE),
    surfaceContainerHigh = Color(0xFFE8E8E8),
    surfaceContainerHighest = Color(0xFFE2E2E2),
    outline = Color(0xFF73584E),
    outlineVariant = Color(0xFFE2BFB2),
)

internal val DarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFFFFB599),
    onPrimary = Color(0xFF5A1C00),
    primaryContainer = Color(0xFFF66018),
    onPrimaryContainer = Color(0xFF401100),
    secondary = Color(0xFF6BD8CB),
    onSecondary = Color(0xFF003732),
    secondaryContainer = Color(0xFF29A195),
    onSecondaryContainer = Color(0xFF001D1A),
    tertiary = Color(0xFFA4C9FF),
    onTertiary = Color(0xFF00315D),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF121414),
    onBackground = Color(0xFFE2E2E2),
    surface = Color(0xFF121414),
    onSurface = Color(0xFFE2E2E2),
    surfaceVariant = Color(0xFF5A4138),
    onSurfaceVariant = Color(0xFFE2BFB2),
    surfaceContainerLowest = Color(0xFF0C0F0F),
    surfaceContainerLow = Color(0xFF1A1C1C),
    surfaceContainer = Color(0xFF1E2020),
    surfaceContainerHigh = Color(0xFF282A2B),
    surfaceContainerHighest = Color(0xFF333535),
    outline = Color(0xFFA98A7E),
    outlineVariant = Color(0xFF5A4138),
)
