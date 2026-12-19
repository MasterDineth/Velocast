package com.mastersoft.velocast.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.RecordingState
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import java.util.Locale

private val RecordingDotSize = 8.dp
private val RecordingStopIconSize = 16.dp
private val RecordingPillBorderWidth = 1.dp
private const val RECORDING_PILL_BORDER_ALPHA = 0.45f
private const val RECORDING_PULSE_MIN_ALPHA = 0.35f
private const val RECORDING_PULSE_DURATION_MS = 750
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3_600L
private const val MILLIS_PER_SECOND = 1_000L

/** Formats elapsed recording milliseconds as `MM:SS` (or `H:MM:SS` at >= 1 hour). */
internal fun formatRecordingDuration(elapsedMs: Long): String {
    val totalSec = (elapsedMs / MILLIS_PER_SECOND).coerceAtLeast(0L)
    val hours = totalSec / SECONDS_PER_HOUR
    val minutes = (totalSec % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val seconds = totalSec % SECONDS_PER_MINUTE
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

/** Compact live recording timer pill at the top edge of `MirrorViewerScreen` (`S18C`). */
@Composable
internal fun MirrorRecordingPill(
    recordingState: RecordingState,
    elapsedMs: Long,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberVeloCastHaptics()
    val motion = VeloCastTheme.motion
    val formatted = formatRecordingDuration(elapsedMs)
    val pillDescription = stringResource(R.string.viewer_recording_pill_description, formatted)
    val pillState = stringResource(R.string.viewer_recording_pill_state)
    val shouldPulse = !motion.reduceMotion && recordingState is RecordingState.Recording
    val dotAlpha = rememberRecordingDotAlpha(shouldPulse)

    Surface(
        onClick = {
            haptics.tick()
            onStop()
        },
        shape = CircleShape,
        color = VeloCastTheme.colors.hudScrim,
        contentColor = VeloCastTheme.colors.onHudScrim,
        border = BorderStroke(
            width = RecordingPillBorderWidth,
            color = MaterialTheme.colorScheme.error.copy(alpha = RECORDING_PILL_BORDER_ALPHA)
        ),
        modifier = modifier
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
            .focusable()
            .semantics(mergeDescendants = true) {
                contentDescription = pillDescription
                stateDescription = pillState
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(RecordingDotSize)
                    .alpha(dotAlpha)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error)
            )
            Text(
                text = formatted,
                style = MaterialTheme.typography.labelLarge
            )
            Icon(
                painter = painterResource(VeloCastIcons.StopCircle),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(RecordingStopIconSize)
            )
        }
    }
}

@Composable
private fun rememberRecordingDotAlpha(shouldPulse: Boolean): Float = if (shouldPulse) {
    val transition = rememberInfiniteTransition(label = "recording_dot_pulse")
    transition.animateFloat(
        initialValue = 1f,
        targetValue = RECORDING_PULSE_MIN_ALPHA,
        animationSpec = infiniteRepeatable(
            animation = tween(RECORDING_PULSE_DURATION_MS),
            repeatMode = RepeatMode.Reverse
        ),
        label = "recording_dot_alpha"
    ).value
} else {
    1f
}
