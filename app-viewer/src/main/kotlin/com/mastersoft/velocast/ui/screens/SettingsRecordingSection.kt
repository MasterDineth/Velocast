package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.MirrorPreferences
import com.mastersoft.velocast.R
import com.mastersoft.velocast.StreamCodecPreference
import com.mastersoft.velocast.designsystem.components.ChoiceOption
import com.mastersoft.velocast.designsystem.components.ChoiceRow
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.recording.MediaStoreRecordingOutput
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import kotlin.math.roundToInt

private val SectionChevronSize = 20.dp
private const val PERCENT_MULTIPLIER = 100
private const val SCALE_NATIVE = 1.0f

/**
 * Expandable Settings card exposing stream encoder tuning (codec, resolution scale, bitrate
 * override) and MP4 screen recording preferences (include audio, `Movies/<subfolder>`).
 */
@Composable
internal fun StreamAndRecordingSection(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    val isCustomized = state.streamCodecPreference != StreamCodecPreference.AUTO ||
        state.customBitrateMbps != null ||
        state.streamResolutionScale != state.qualityPreset.scale ||
        !state.recordingIncludeAudio ||
        state.recordingSubfolder != MediaStoreRecordingOutput.DEFAULT_SUBFOLDER

    SettingsExpressiveCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            StreamAndRecordingHeader(
                codecPreference = state.streamCodecPreference,
                isCustomized = isCustomized,
                expanded = state.streamAndRecordingExpanded,
                onToggle = {
                    haptics.tick()
                    onPreferenceAction(SettingsPreferenceAction.ToggleStreamAndRecordingSection)
                }
            )
            if (state.streamAndRecordingExpanded) {
                SettingsSubtleDivider()
                StreamTuningControls(state = state, onPreferenceAction = onPreferenceAction)
                SettingsSubtleDivider()
                RecordingPreferencesControls(state = state, onPreferenceAction = onPreferenceAction)
            }
        }
    }
}

@Composable
private fun StreamAndRecordingHeader(
    codecPreference: StreamCodecPreference,
    isCustomized: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val expandedState = stringResource(
        if (expanded) {
            com.mastersoft.velocast.designsystem.R.string.vc_state_expanded
        } else {
            com.mastersoft.velocast.designsystem.R.string.vc_state_collapsed
        }
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = expandedState }
            .padding(Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = stringResource(R.string.settings_stream_recording_section),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.settings_stream_recording_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        StreamCodecSummaryBadge(codecPreference = codecPreference, isCustomized = isCustomized)
        Icon(
            painter = painterResource(
                if (expanded) VeloCastIcons.ExpandLess else VeloCastIcons.ExpandMore
            ),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(SectionChevronSize)
        )
    }
}

@Composable
private fun StreamCodecSummaryBadge(codecPreference: StreamCodecPreference, isCustomized: Boolean) {
    val codecLabel = when (codecPreference) {
        StreamCodecPreference.AUTO -> stringResource(R.string.settings_codec_auto)
        StreamCodecPreference.H264 -> stringResource(R.string.settings_codec_h264)
        StreamCodecPreference.HEVC -> stringResource(R.string.settings_codec_hevc)
    }
    Surface(
        shape = CircleShape,
        color = if (isCustomized) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (isCustomized) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    ) {
        Text(
            text = codecLabel,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs)
        )
    }
}

@Composable
private fun StreamTuningControls(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    val codecOptions = listOf(
        ChoiceOption(StreamCodecPreference.AUTO, stringResource(R.string.settings_codec_auto)),
        ChoiceOption(StreamCodecPreference.H264, stringResource(R.string.settings_codec_h264)),
        ChoiceOption(StreamCodecPreference.HEVC, stringResource(R.string.settings_codec_hevc))
    )
    val scaleOptions = MirrorPreferences.RESOLUTION_SCALE_OPTIONS.map { scale ->
        val label = if (scale == SCALE_NATIVE) {
            stringResource(R.string.settings_scale_native)
        } else {
            stringResource(
                R.string.settings_scale_percent,
                (scale * PERCENT_MULTIPLIER).roundToInt()
            )
        }
        ChoiceOption(scale, label)
    }
    val bitrateOptions = buildList<ChoiceOption<Int?>> {
        add(ChoiceOption<Int?>(null, stringResource(R.string.settings_bitrate_preset)))
        MirrorPreferences.CUSTOM_BITRATE_OPTIONS_MBPS.forEach { mbps ->
            add(
                ChoiceOption<Int?>(
                    mbps,
                    stringResource(R.string.settings_bitrate_mbps_option, mbps)
                )
            )
        }
    }

    ChoiceRow(
        title = stringResource(R.string.settings_codec_title),
        supportingText = stringResource(R.string.settings_codec_subtitle),
        options = codecOptions,
        selectedValue = state.streamCodecPreference,
        onSelect = { onPreferenceAction(SettingsPreferenceAction.SetStreamCodecPreference(it)) }
    )
    SettingsSubtleDivider()
    ChoiceRow(
        title = stringResource(R.string.settings_scale_title),
        supportingText = stringResource(R.string.settings_scale_subtitle),
        options = scaleOptions,
        selectedValue = state.streamResolutionScale,
        onSelect = { onPreferenceAction(SettingsPreferenceAction.SetStreamResolutionScale(it)) }
    )
    SettingsSubtleDivider()
    ChoiceRow(
        title = stringResource(R.string.settings_bitrate_override_title),
        supportingText = stringResource(R.string.settings_bitrate_override_subtitle),
        options = bitrateOptions,
        selectedValue = state.customBitrateMbps,
        onSelect = { onPreferenceAction(SettingsPreferenceAction.SetCustomBitrateMbps(it)) }
    )
}

@Composable
private fun RecordingPreferencesControls(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    var folderDraft by remember(state.recordingSubfolder) {
        mutableStateOf(state.recordingSubfolder)
    }
    val previewPath = MediaStoreRecordingOutput.buildRelativePath(folderDraft)

    ToggleRow(
        title = stringResource(R.string.settings_recording_audio_title),
        supportingText = stringResource(R.string.settings_recording_audio_subtitle),
        checked = state.recordingIncludeAudio,
        onCheckedChange = {
            haptics.tick()
            onPreferenceAction(SettingsPreferenceAction.SetRecordingIncludeAudio(it))
        }
    )
    SettingsSubtleDivider()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = stringResource(R.string.settings_recording_folder_title),
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            text = stringResource(R.string.settings_recording_folder_preview, previewPath),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = folderDraft,
            onValueChange = { folderDraft = it },
            singleLine = true,
            label = { Text(text = stringResource(R.string.settings_recording_folder_label)) },
            modifier = Modifier.fillMaxWidth()
        )
        RecordingFolderActionRow(
            canApply = MediaStoreRecordingOutput.sanitizeSubfolder(folderDraft) !=
                state.recordingSubfolder,
            canReset = state.recordingSubfolder != MediaStoreRecordingOutput.DEFAULT_SUBFOLDER,
            onApply = {
                haptics.confirm()
                val sanitized = MediaStoreRecordingOutput.sanitizeSubfolder(folderDraft)
                folderDraft = sanitized
                onPreferenceAction(SettingsPreferenceAction.SetRecordingSubfolder(sanitized))
            },
            onReset = {
                haptics.tick()
                folderDraft = MediaStoreRecordingOutput.DEFAULT_SUBFOLDER
                onPreferenceAction(
                    SettingsPreferenceAction.SetRecordingSubfolder(
                        MediaStoreRecordingOutput.DEFAULT_SUBFOLDER
                    )
                )
            }
        )
    }
}

@Composable
private fun RecordingFolderActionRow(
    canApply: Boolean,
    canReset: Boolean,
    onApply: () -> Unit,
    onReset: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilledTonalButton(
            onClick = onApply,
            enabled = canApply,
            shape = CircleShape,
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.settings_recording_folder_apply))
        }
        if (canReset) {
            TextButton(
                onClick = onReset,
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.settings_toolbox_reset))
            }
        }
    }
}
