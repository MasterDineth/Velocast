package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.RecordingState
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import java.util.Locale

internal const val RECORDING_BADGE_VISUAL_TAG = "mirror_recording_badge_visual"
private val RecordingBadgeShape = RoundedCornerShape(10.dp)
private val RecordingBadgeHorizontalPadding = 10.dp
private const val TABULAR_NUMS_FEATURE = "tnum"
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

/**
 * Compact rounded-rectangle solid red recording timer badge at the top edge of
 * `MirrorViewerScreen`, preserving a `>= 48.dp` accessible outer tap target (`S18C`).
 */
@Composable
internal fun MirrorRecordingPill(
    @Suppress("UNUSED_PARAMETER") recordingState: RecordingState,
    elapsedMs: Long,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberVeloCastHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val formatted = formatRecordingDuration(elapsedMs)
    val pillDescription = stringResource(R.string.viewer_recording_pill_description, formatted)
    val pillState = stringResource(R.string.viewer_recording_pill_state)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    haptics.tick()
                    onStop()
                }
            )
            .semantics(mergeDescendants = true) {
                contentDescription = pillDescription
                stateDescription = pillState
            }
    ) {
        Surface(
            shape = RecordingBadgeShape,
            color = VeloCastTheme.colors.recordingBadge,
            contentColor = VeloCastTheme.colors.onRecordingBadge,
            modifier = Modifier
                .testTag(RECORDING_BADGE_VISUAL_TAG)
                .clip(RecordingBadgeShape)
                .indication(interactionSource, LocalIndication.current)
        ) {
            Text(
                text = formatted,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = TABULAR_NUMS_FEATURE
                ),
                modifier = Modifier.padding(
                    horizontal = RecordingBadgeHorizontalPadding,
                    vertical = Spacing.xxs
                )
            )
        }
    }
}
