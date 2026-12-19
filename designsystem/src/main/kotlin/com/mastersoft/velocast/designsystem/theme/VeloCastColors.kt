@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

val LightVeloCastColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF2563A8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E4F5),
    onPrimaryContainer = Color(0xFF0F2D52),
    secondary = Color(0xFF0F766E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF063834),
    tertiary = Color(0xFF0E7490),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCFFAFE),
    onTertiaryContainer = Color(0xFF083A4A),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF1E293B),
    surface = Color(0xFFF8FAFC),
    onSurface = Color(0xFF1E293B),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5F9),
    surfaceContainer = Color(0xFFE8EEF5),
    surfaceContainerHigh = Color(0xFFE2E8F0),
    surfaceContainerHighest = Color(0xFFCBD5E1),
    outline = Color(0xFF64748B),
    outlineVariant = Color(0xFFCBD5E1)
)

val DarkVeloCastColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF8DB4E8),
    onPrimary = Color(0xFF0B1D36),
    primaryContainer = Color(0xFF183E6B),
    onPrimaryContainer = Color(0xFFDCE9FA),
    secondary = Color(0xFF5EC8BC),
    onSecondary = Color(0xFF042522),
    secondaryContainer = Color(0xFF0B4A45),
    onSecondaryContainer = Color(0xFFC8F4EE),
    tertiary = Color(0xFF7CCBE0),
    onTertiary = Color(0xFF042630),
    tertiaryContainer = Color(0xFF094557),
    onTertiaryContainer = Color(0xFFD4F3FB),
    error = Color(0xFFF28B8B),
    onError = Color(0xFF410E0B),
    errorContainer = Color(0xFF6E1414),
    onErrorContainer = Color(0xFFFDE8E8),
    background = Color(0xFF0F172A),
    onBackground = Color(0xFFE2E8F0),
    surface = Color(0xFF0F172A),
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFCBD5E1),
    surfaceContainerLowest = Color(0xFF090E1A),
    surfaceContainerLow = Color(0xFF151F34),
    surfaceContainer = Color(0xFF1E293B),
    surfaceContainerHigh = Color(0xFF273449),
    surfaceContainerHighest = Color(0xFF334155),
    outline = Color(0xFF94A3B8),
    outlineVariant = Color(0xFF334155)
)

val LightVeloCastSemanticColors = VeloCastSemanticColors(
    success = Color(0xFF15803D),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFDCFCE7),
    onSuccessContainer = Color(0xFF0A401E),
    warning = Color(0xFFB45309),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFEF3C7),
    onWarningContainer = Color(0xFF5C2804),
    info = Color(0xFF0E7490),
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFCFFAFE),
    onInfoContainer = Color(0xFF083A4A),
    hudScrim = Color(0xD90F172A),
    onHudScrim = Color(0xFFF8FAFC),
    recordingBadge = Color(0xFFE53935),
    onRecordingBadge = Color(0xFFFFFFFF)
)

val DarkVeloCastSemanticColors = VeloCastSemanticColors(
    success = Color(0xFF6FD08C),
    onSuccess = Color(0xFF052E16),
    successContainer = Color(0xFF0E4D25),
    onSuccessContainer = Color(0xFFD3F9DF),
    warning = Color(0xFFF2B35E),
    onWarning = Color(0xFF361902),
    warningContainer = Color(0xFF633007),
    onWarningContainer = Color(0xFFFDE9CE),
    info = Color(0xFF7CCBE0),
    onInfo = Color(0xFF042630),
    infoContainer = Color(0xFF094557),
    onInfoContainer = Color(0xFFD4F3FB),
    hudScrim = Color(0xD9090E1A),
    onHudScrim = Color(0xFFF8FAFC),
    recordingBadge = Color(0xFFE53935),
    onRecordingBadge = Color(0xFFFFFFFF)
)

val LocalVeloCastColors = staticCompositionLocalOf { LightVeloCastSemanticColors }
