package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.Hud
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.viewmodel.SettingsTelemetryUi

private val HudPreviewHeight = 76.dp
private const val HUD_PREVIEW_OPACITY = 0.85f
private const val BITS_PER_BYTE = 8f

/** Honest live-or-preview telemetry card and optional live HUD corner preview (`FUN-12`). */
@Composable
internal fun TelemetryPreviewCard(
    telemetry: SettingsTelemetryUi,
    hudCorner: HudCorner,
    hudEnabled: Boolean,
    hudShowFps: Boolean,
    hudShowLatency: Boolean,
    hudShowBitrate: Boolean,
    useMegabytesPerSecond: Boolean
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            TelemetryRow(telemetry = telemetry, useMegabytesPerSecond = useMegabytesPerSecond)
            if (hudEnabled) {
                HudCornerPreviewBox(
                    telemetry = telemetry,
                    hudCorner = hudCorner,
                    showFps = hudShowFps,
                    showLatency = hudShowLatency,
                    showBitrate = hudShowBitrate,
                    useMegabytesPerSecond = useMegabytesPerSecond
                )
            }
        }
    }
}

@Composable
private fun TelemetryRow(telemetry: SettingsTelemetryUi, useMegabytesPerSecond: Boolean) {
    val dash = stringResource(R.string.settings_telemetry_dash)
    val latencyText = telemetry.latencyMs?.let {
        stringResource(R.string.settings_telemetry_ms_value, it)
    } ?: dash
    val fpsText = telemetry.fps?.let {
        stringResource(R.string.settings_telemetry_fps_value, it)
    } ?: dash
    val bitrateText = telemetry.bitrateMbps?.let {
        if (useMegabytesPerSecond) {
            stringResource(R.string.settings_telemetry_mbs_value, it / BITS_PER_BYTE)
        } else {
            stringResource(R.string.settings_telemetry_mbps_value, it)
        }
    } ?: dash
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        TelemetryColumn(stringResource(R.string.settings_telemetry_latency_label), latencyText)
        TelemetryColumn(stringResource(R.string.settings_telemetry_fps_label), fpsText)
        TelemetryColumn(stringResource(R.string.settings_telemetry_bitrate_label), bitrateText)
    }
}

@Composable
private fun HudCornerPreviewBox(
    telemetry: SettingsTelemetryUi,
    hudCorner: HudCorner,
    showFps: Boolean,
    showLatency: Boolean,
    showBitrate: Boolean,
    useMegabytesPerSecond: Boolean
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(HudPreviewHeight),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 0.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Hud(
                latencyMs = telemetry.latencyMs ?: 0,
                bitrateMbps = telemetry.bitrateMbps ?: 0f,
                fps = telemetry.fps ?: 0,
                visible = true,
                opacity = HUD_PREVIEW_OPACITY,
                corner = hudCorner,
                showFps = showFps,
                showLatency = showLatency,
                showBitrate = showBitrate,
                useMegabytesPerSecond = useMegabytesPerSecond,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun TelemetryColumn(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
        )
    }
}
