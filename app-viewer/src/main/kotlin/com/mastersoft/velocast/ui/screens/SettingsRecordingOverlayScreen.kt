package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.HudBitrateUnit
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.recording.MediaStoreRecordingOutput
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel

/** Stateful Recording, Overlay & Toolbox settings screen (`S18C`). */
@Composable
fun SettingsRecordingOverlayScreen(viewModel: SettingsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsRecordingOverlayContent(
        state = state,
        onPreferenceAction = viewModel::onPreferenceAction,
        modifier = modifier
    )
}

/** Stateless Recording, Overlay & Toolbox screen (S18C recording, HUD, S18B toolbox). */
@Composable
fun SettingsRecordingOverlayContent(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.md,
            bottom = Spacing.xxl + bottomOverlayPadding
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "screen_recording") {
            ScreenRecordingCard(state = state, onPreferenceAction = onPreferenceAction)
        }
        item(key = "performance_hud") {
            PerformanceHudCard(state = state, onPreferenceAction = onPreferenceAction)
        }
        item(key = "mirror_toolbox") {
            MirrorToolboxCard(state = state, onPreferenceAction = onPreferenceAction)
        }
    }
}

@Composable
private fun ScreenRecordingCard(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    SettingsExpressiveCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.settings_recording_section),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(start = Spacing.md, top = Spacing.md, end = Spacing.md)
                    .semantics { heading() }
            )
            ToggleRow(
                title = stringResource(R.string.settings_recording_audio_title),
                supportingText = stringResource(R.string.settings_recording_audio_subtitle),
                checked = state.recordingIncludeAudio,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetRecordingIncludeAudio(it))
                }
            )
            SettingsSubtleDivider()
            RecordingFolderEditor(
                savedSubfolder = state.recordingSubfolder,
                onApplySubfolder = { sanitized ->
                    onPreferenceAction(SettingsPreferenceAction.SetRecordingSubfolder(sanitized))
                }
            )
        }
    }
}

@Composable
private fun RecordingFolderEditor(savedSubfolder: String, onApplySubfolder: (String) -> Unit) {
    val haptics = rememberVeloCastHaptics()
    var folderDraft by remember(savedSubfolder) { mutableStateOf(savedSubfolder) }
    val previewPath = MediaStoreRecordingOutput.buildRelativePath(folderDraft)
    val sanitizedDraft = MediaStoreRecordingOutput.sanitizeSubfolder(folderDraft)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = stringResource(R.string.settings_recording_folder_title),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = stringResource(R.string.settings_recording_folder_preview, previewPath),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = folderDraft,
            onValueChange = { folderDraft = it },
            singleLine = true,
            prefix = {
                Text(
                    text = stringResource(R.string.settings_recording_folder_prefix),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace
                    )
                )
            },
            label = { Text(text = stringResource(R.string.settings_recording_folder_label)) },
            modifier = Modifier.fillMaxWidth()
        )
        RecordingFolderActions(
            canApply = sanitizedDraft != savedSubfolder,
            canReset = savedSubfolder != MediaStoreRecordingOutput.DEFAULT_SUBFOLDER,
            onApply = {
                haptics.confirm()
                folderDraft = sanitizedDraft
                onApplySubfolder(sanitizedDraft)
            },
            onReset = {
                haptics.tick()
                folderDraft = MediaStoreRecordingOutput.DEFAULT_SUBFOLDER
                onApplySubfolder(MediaStoreRecordingOutput.DEFAULT_SUBFOLDER)
            }
        )
    }
}

@Composable
private fun RecordingFolderActions(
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
            modifier = Modifier.defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.settings_recording_folder_apply))
        }
        if (canReset) {
            TextButton(
                onClick = onReset,
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.settings_recording_folder_reset))
            }
        }
    }
}

@Composable
private fun PerformanceHudCard(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    SettingsExpressiveCard {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            HudSectionHeader(isLive = state.telemetry.isLive)
            TelemetryPreviewCard(
                telemetry = state.telemetry,
                hudCorner = state.hudCorner,
                hudEnabled = state.hudEnabled,
                hudShowFps = state.hudShowFps,
                hudShowLatency = state.hudShowLatency,
                hudShowBitrate = state.hudShowBitrate,
                useMegabytesPerSecond = state.hudBitrateUnit == HudBitrateUnit.MB_PER_SEC
            )
            ToggleRow(
                title = stringResource(R.string.settings_hud_title),
                supportingText = stringResource(R.string.settings_hud_subtitle),
                checked = state.hudEnabled,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetHudEnabled(it))
                }
            )
            SettingsSubtleDivider()
            HudCornerGrid(
                selectedCorner = state.hudCorner,
                onSelectCorner = { onPreferenceAction(SettingsPreferenceAction.SetHudCorner(it)) }
            )
            SettingsSubtleDivider()
            HudMetricToggles(state = state, onPreferenceAction = onPreferenceAction)
        }
    }
}

@Composable
private fun HudSectionHeader(isLive: Boolean) {
    val statusRes = if (isLive) {
        R.string.settings_telemetry_live_title
    } else {
        R.string.settings_telemetry_preview_title
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.md, top = Spacing.md, end = Spacing.md),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.settings_overlay_section),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() }
        )
        Surface(
            shape = CircleShape,
            color = if (isLive) {
                VeloCastTheme.colors.infoContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            contentColor = if (isLive) {
                VeloCastTheme.colors.onInfoContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            shadowElevation = 0.dp
        ) {
            Text(
                text = stringResource(statusRes),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs)
            )
        }
    }
}

@Composable
private fun HudCornerGrid(selectedCorner: HudCorner, onSelectCorner: (HudCorner) -> Unit) {
    val haptics = rememberVeloCastHaptics()
    val cornerRows = listOf(
        listOf(
            HudCorner.TopStart to R.string.settings_hud_corner_top_start,
            HudCorner.TopEnd to R.string.settings_hud_corner_top_end
        ),
        listOf(
            HudCorner.BottomStart to R.string.settings_hud_corner_bottom_start,
            HudCorner.BottomEnd to R.string.settings_hud_corner_bottom_end
        )
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = stringResource(R.string.settings_hud_corner_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            cornerRows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    rowItems.forEach { (corner, labelRes) ->
                        SettingsSelectablePill(
                            label = stringResource(labelRes),
                            selected = selectedCorner == corner,
                            onClick = {
                                haptics.tick()
                                onSelectCorner(corner)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HudMetricToggles(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    ToggleRow(
        title = stringResource(R.string.settings_hud_show_fps_title),
        checked = state.hudShowFps,
        onCheckedChange = { onPreferenceAction(SettingsPreferenceAction.SetHudShowFps(it)) }
    )
    SettingsSubtleDivider()
    ToggleRow(
        title = stringResource(R.string.settings_hud_show_latency_title),
        checked = state.hudShowLatency,
        onCheckedChange = { onPreferenceAction(SettingsPreferenceAction.SetHudShowLatency(it)) }
    )
    SettingsSubtleDivider()
    ToggleRow(
        title = stringResource(R.string.settings_hud_show_bitrate_title),
        checked = state.hudShowBitrate,
        onCheckedChange = { onPreferenceAction(SettingsPreferenceAction.SetHudShowBitrate(it)) }
    )
    if (state.hudShowBitrate) {
        SettingsSubtleDivider()
        HudBitrateUnitRow(
            selectedUnit = state.hudBitrateUnit,
            onSelectUnit = { onPreferenceAction(SettingsPreferenceAction.SetHudBitrateUnit(it)) }
        )
    }
}

@Composable
private fun HudBitrateUnitRow(
    selectedUnit: HudBitrateUnit,
    onSelectUnit: (HudBitrateUnit) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.settings_hud_bitrate_unit_title),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium
        )
        Row(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            SettingsSelectablePill(
                label = stringResource(R.string.settings_hud_bitrate_unit_mbps),
                selected = selectedUnit == HudBitrateUnit.MBPS,
                onClick = {
                    haptics.tick()
                    onSelectUnit(HudBitrateUnit.MBPS)
                }
            )
            SettingsSelectablePill(
                label = stringResource(R.string.settings_hud_bitrate_unit_mbs),
                selected = selectedUnit == HudBitrateUnit.MB_PER_SEC,
                onClick = {
                    haptics.tick()
                    onSelectUnit(HudBitrateUnit.MB_PER_SEC)
                }
            )
        }
    }
}
