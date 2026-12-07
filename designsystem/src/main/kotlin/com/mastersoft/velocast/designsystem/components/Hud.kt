package com.mastersoft.velocast.designsystem.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private const val MIN_HUD_OPACITY = 0.2f
private const val MAX_HUD_OPACITY = 1f
private const val DEFAULT_HUD_OPACITY = 0.85f
private const val BITS_PER_BYTE = 8f
private const val HUD_SEPARATOR = " · "

/**
 * Corner placement for the optional mirror performance [Hud].
 */
enum class HudCorner {
    TopStart,
    TopEnd,
    BottomStart,
    BottomEnd
}

/**
 * Compact overlay chip showing FPS, bitrate (`Mbps`), and latency (`ms`).
 * Hidden by default (`visible = false`) in rescue mode.
 */
@Composable
fun Hud(
    latencyMs: Int,
    bitrateMbps: Float,
    modifier: Modifier = Modifier,
    fps: Int = 0,
    visible: Boolean = false,
    opacity: Float = DEFAULT_HUD_OPACITY,
    corner: HudCorner = HudCorner.TopEnd,
    showFps: Boolean = true,
    showLatency: Boolean = true,
    showBitrate: Boolean = true,
    useMegabytesPerSecond: Boolean = false
) {
    val hasAnyMetric = showFps || showLatency || showBitrate
    if (!visible || !hasAnyMetric) return

    val alignment = hudAlignment(corner)
    val readout = formatHudReadout(
        fps = fps,
        bitrateMbps = bitrateMbps,
        latencyMs = latencyMs,
        showFps = showFps,
        showLatency = showLatency,
        showBitrate = showBitrate,
        useMegabytesPerSecond = useMegabytesPerSecond
    )
    val accessibilityLabel = formatHudDescription(
        fps = fps,
        bitrateMbps = bitrateMbps,
        latencyMs = latencyMs,
        showFps = showFps,
        showLatency = showLatency,
        showBitrate = showBitrate,
        useMegabytesPerSecond = useMegabytesPerSecond
    )
    val clampedOpacity = opacity.coerceIn(MIN_HUD_OPACITY, MAX_HUD_OPACITY)

    Box(modifier = modifier.padding(Spacing.sm)) {
        Surface(
            modifier = Modifier
                .align(alignment)
                .alpha(clampedOpacity)
                .semantics(mergeDescendants = true) {
                    contentDescription = accessibilityLabel
                },
            shape = MaterialTheme.shapes.small,
            color = VeloCastTheme.colors.hudScrim,
            contentColor = VeloCastTheme.colors.onHudScrim
        ) {
            Text(
                text = readout,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xxs)
            )
        }
    }
}

private fun hudAlignment(corner: HudCorner): Alignment = when (corner) {
    HudCorner.TopStart -> Alignment.TopStart
    HudCorner.TopEnd -> Alignment.TopEnd
    HudCorner.BottomStart -> Alignment.BottomStart
    HudCorner.BottomEnd -> Alignment.BottomEnd
}

@Composable
private fun formatHudReadout(
    fps: Int,
    bitrateMbps: Float,
    latencyMs: Int,
    showFps: Boolean,
    showLatency: Boolean,
    showBitrate: Boolean,
    useMegabytesPerSecond: Boolean
): String {
    val parts = buildList {
        if (showFps) add(stringResource(R.string.vc_hud_fps_part, fps))
        if (showBitrate) {
            add(
                if (useMegabytesPerSecond) {
                    stringResource(R.string.vc_hud_bitrate_mbs_part, bitrateMbps / BITS_PER_BYTE)
                } else {
                    stringResource(R.string.vc_hud_bitrate_mbps_part, bitrateMbps)
                }
            )
        }
        if (showLatency) add(stringResource(R.string.vc_hud_latency_part, latencyMs))
    }
    return parts.joinToString(HUD_SEPARATOR)
}

@Composable
private fun formatHudDescription(
    fps: Int,
    bitrateMbps: Float,
    latencyMs: Int,
    showFps: Boolean,
    showLatency: Boolean,
    showBitrate: Boolean,
    useMegabytesPerSecond: Boolean
): String {
    val parts = buildList {
        if (showFps) add(stringResource(R.string.vc_hud_fps_desc, fps))
        if (showBitrate) {
            add(
                if (useMegabytesPerSecond) {
                    stringResource(R.string.vc_hud_bitrate_mbs_desc, bitrateMbps / BITS_PER_BYTE)
                } else {
                    stringResource(R.string.vc_hud_bitrate_mbps_desc, bitrateMbps)
                }
            )
        }
        if (showLatency) add(stringResource(R.string.vc_hud_latency_desc, latencyMs))
    }
    return stringResource(R.string.vc_hud_description_parts, parts.joinToString(", "))
}
