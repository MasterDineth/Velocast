package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.designsystem.components.ChoiceOption
import com.mastersoft.velocast.designsystem.components.ChoiceRow
import com.mastersoft.velocast.designsystem.components.Hud
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.SettingsEvent
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsTelemetryUi
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsUnlockAction
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel

private val HudPreviewHeight = 76.dp
private const val DIVIDER_ALPHA = 0.4f
private const val HUD_PREVIEW_OPACITY = 0.85f
private const val BITS_PER_BYTE = 8f

/** Stateful Settings destination wired to [SettingsViewModel] (`S13B`). */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onReopenOnboarding: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenPrivacyAndLicences: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                SettingsEvent.NavigateToOnboarding -> onReopenOnboarding()
                SettingsEvent.NavigateToDiagnostics -> onOpenDiagnostics()
                SettingsEvent.NavigateToPrivacyAndLicences -> onOpenPrivacyAndLicences()
            }
        }
    }

    SettingsContent(
        state = state,
        onPreferenceAction = viewModel::onPreferenceAction,
        onUnlockAction = viewModel::onUnlockAction,
        onRequestRevoke = viewModel::onRequestRevoke,
        onConfirmRevoke = viewModel::onConfirmRevoke,
        onOpenPrivacyAndLicences = viewModel::onOpenPrivacyAndLicences,
        onReopenOnboarding = viewModel::onOpenOnboarding,
        onOpenDiagnostics = viewModel::onOpenDiagnostics,
        modifier = modifier
    )
}

/** Stateless Settings screen covering connection, quality, HUD/telemetry (`FUN-12`), Unlock, Paired, About. */
@Composable
fun SettingsContent(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit,
    onUnlockAction: (SettingsUnlockAction) -> Unit,
    onRequestRevoke: (String?) -> Unit,
    onConfirmRevoke: () -> Unit,
    onOpenPrivacyAndLicences: () -> Unit,
    onReopenOnboarding: () -> Unit,
    onOpenDiagnostics: () -> Unit,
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
        item(key = "connection_and_quality") {
            ConnectionAndQualitySection(state = state, onPreferenceAction = onPreferenceAction)
        }
        item(key = "overlay_and_telemetry") {
            OverlayAndTelemetrySection(state = state, onPreferenceAction = onPreferenceAction)
        }
        item(key = "mirror_toolbox") {
            ToolboxCustomizationSection(state = state, onPreferenceAction = onPreferenceAction)
        }
        item(key = "stream_and_recording") {
            StreamAndRecordingSection(state = state, onPreferenceAction = onPreferenceAction)
        }
        item(key = "unlock_helper") {
            UnlockHelperSection(devices = state.pairedDevices, onUnlockAction = onUnlockAction)
        }
        item(key = "paired_phones") {
            PairedPhonesSection(devices = state.pairedDevices, onRequestRevoke = onRequestRevoke)
        }
        item(key = "tools_and_advanced") {
            ToolsAndAdvancedSection(
                state = state,
                onPreferenceAction = onPreferenceAction,
                onOpenDiagnostics = onOpenDiagnostics,
                onReopenOnboarding = onReopenOnboarding
            )
        }
        item(key = "about_and_licences") {
            AboutAndLicencesSection(
                appVersion = state.appVersion,
                onOpenLicences = onOpenPrivacyAndLicences
            )
        }
    }

    SettingsDialogs(
        unlockDialog = state.unlockSetupDialog,
        revokeDevice = state.revokeDialogDevice,
        onUnlockAction = onUnlockAction,
        onConfirmRevoke = onConfirmRevoke,
        onDismissRevoke = { onRequestRevoke(null) }
    )
}

@Composable
private fun ConnectionAndQualitySection(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    val qualityOptions = listOf(
        ChoiceOption(
            value = StreamQualityPreset.AUTO,
            label = stringResource(R.string.settings_quality_auto_label),
            supportingText = stringResource(R.string.settings_quality_auto_desc)
        ),
        ChoiceOption(
            value = StreamQualityPreset.BALANCED,
            label = stringResource(R.string.settings_quality_balanced_label),
            supportingText = stringResource(R.string.settings_quality_balanced_desc)
        ),
        ChoiceOption(
            value = StreamQualityPreset.MAX,
            label = stringResource(R.string.settings_quality_max_label),
            supportingText = stringResource(R.string.settings_quality_max_desc)
        )
    )

    SettingsExpressiveCard {
        Column {
            ToggleRow(
                title = stringResource(R.string.settings_auto_connect_title),
                supportingText = stringResource(R.string.settings_auto_connect_subtitle),
                checked = state.autoConnectEnabled,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetAutoConnect(it))
                }
            )
            SettingsSubtleDivider()
            ToggleRow(
                title = stringResource(R.string.settings_keep_awake_title),
                supportingText = stringResource(R.string.settings_keep_awake_subtitle),
                checked = state.keepOldPhoneAwake,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetKeepOldPhoneAwake(it))
                }
            )
            SettingsSubtleDivider()
            ChoiceRow(
                title = stringResource(R.string.settings_quality_title),
                supportingText = stringResource(R.string.settings_quality_subtitle),
                options = qualityOptions,
                selectedValue = state.qualityPreset,
                onSelect = {
                    onPreferenceAction(SettingsPreferenceAction.SetQualityPreset(it))
                }
            )
        }
    }
}

@Composable
private fun OverlayAndTelemetrySection(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    SettingsExpressiveCard {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            OverlaySectionHeader(isLive = state.telemetry.isLive)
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
            if (state.hudEnabled) {
                HudCustomizationControls(state = state, onPreferenceAction = onPreferenceAction)
            }
        }
    }
}

@Composable
private fun OverlaySectionHeader(isLive: Boolean) {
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
            }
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
private fun HudCustomizationControls(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    val cornerOptions = listOf(
        ChoiceOption(HudCorner.TopStart, stringResource(R.string.settings_hud_corner_top_start)),
        ChoiceOption(HudCorner.TopEnd, stringResource(R.string.settings_hud_corner_top_end)),
        ChoiceOption(
            HudCorner.BottomStart,
            stringResource(R.string.settings_hud_corner_bottom_start)
        ),
        ChoiceOption(HudCorner.BottomEnd, stringResource(R.string.settings_hud_corner_bottom_end))
    )
    val bitrateUnitOptions = listOf(
        ChoiceOption(
            HudBitrateUnit.MBPS,
            stringResource(R.string.settings_hud_bitrate_unit_mbps)
        ),
        ChoiceOption(
            HudBitrateUnit.MB_PER_SEC,
            stringResource(R.string.settings_hud_bitrate_unit_mbs)
        )
    )
    SettingsSubtleDivider()
    ChoiceRow(
        title = stringResource(R.string.settings_hud_corner_title),
        options = cornerOptions,
        selectedValue = state.hudCorner,
        onSelect = { onPreferenceAction(SettingsPreferenceAction.SetHudCorner(it)) }
    )
    SettingsSubtleDivider()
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
        ChoiceRow(
            title = stringResource(R.string.settings_hud_bitrate_unit_title),
            options = bitrateUnitOptions,
            selectedValue = state.hudBitrateUnit,
            onSelect = { onPreferenceAction(SettingsPreferenceAction.SetHudBitrateUnit(it)) }
        )
    }
}

@Composable
private fun TelemetryPreviewCard(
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
        color = MaterialTheme.colorScheme.surfaceContainer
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
        color = MaterialTheme.colorScheme.surfaceContainerHighest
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
