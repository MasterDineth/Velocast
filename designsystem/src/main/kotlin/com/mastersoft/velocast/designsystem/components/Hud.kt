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
    corner: HudCorner = HudCorner.TopEnd
) {
    if (!visible) return

    val alignment = when (corner) {
        HudCorner.TopStart -> Alignment.TopStart
        HudCorner.TopEnd -> Alignment.TopEnd
        HudCorner.BottomStart -> Alignment.BottomStart
        HudCorner.BottomEnd -> Alignment.BottomEnd
    }
    val readout = stringResource(R.string.vc_hud_metrics, fps, bitrateMbps, latencyMs)
    val accessibilityLabel = stringResource(
        R.string.vc_hud_description,
        fps,
        bitrateMbps,
        latencyMs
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
