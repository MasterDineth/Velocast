package com.mastersoft.velocast.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Semantic status colours beyond Material 3's primary/secondary/error palette.
 * Always pair with an icon and text; never convey status by colour alone.
 */
@Immutable
data class VeloCastSemanticColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
    val hudScrim: Color,
    val onHudScrim: Color,
    val recordingBadge: Color = Color(DEFAULT_RECORDING_BADGE_HEX),
    val onRecordingBadge: Color = Color(DEFAULT_ON_RECORDING_BADGE_HEX)
)

private const val DEFAULT_RECORDING_BADGE_HEX = 0xFFE53935
private const val DEFAULT_ON_RECORDING_BADGE_HEX = 0xFFFFFFFF
