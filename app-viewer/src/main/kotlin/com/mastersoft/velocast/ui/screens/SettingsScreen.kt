package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.designsystem.components.ChoiceOption
import com.mastersoft.velocast.designsystem.components.ChoiceRow
import com.mastersoft.velocast.designsystem.components.Hud
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.viewmodel.SettingsEvent
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsTelemetryUi
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsUnlockAction
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel

private val HudPreviewHeight = 76.dp
private const val HUD_PREVIEW_OPACITY = 0.85f

/** Stateful Settings destination wired to [SettingsViewModel] (`S13B`). */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onReopenOnboarding: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                SettingsEvent.NavigateToOnboarding -> onReopenOnboarding()
                SettingsEvent.NavigateToDiagnostics -> onOpenDiagnostics()
            }
        }
    }

    SettingsContent(
        state = state,
        onPreferenceAction = viewModel::onPreferenceAction,
        onUnlockAction = viewModel::onUnlockAction,
        onRequestRevoke = viewModel::onRequestRevoke,
        onConfirmRevoke = viewModel::onConfirmRevoke,
        onSetLicencesVisible = viewModel::onSetLicencesDialogVisible,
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
    onSetLicencesVisible: (Boolean) -> Unit,
    onReopenOnboarding: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        ConnectionAndQualitySection(state = state, onPreferenceAction = onPreferenceAction)
        OverlayAndTelemetrySection(state = state, onPreferenceAction = onPreferenceAction)
        UnlockHelperSection(devices = state.pairedDevices, onUnlockAction = onUnlockAction)
        PairedPhonesSection(devices = state.pairedDevices, onRequestRevoke = onRequestRevoke)
        ToolsAndAdvancedSection(
            state = state,
            onPreferenceAction = onPreferenceAction,
            onOpenDiagnostics = onOpenDiagnostics,
            onReopenOnboarding = onReopenOnboarding
        )
        AboutAndLicencesSection(
            appVersion = state.appVersion,
            onOpenLicences = { onSetLicencesVisible(true) }
        )
    }

    SettingsDialogs(
        unlockDialog = state.unlockSetupDialog,
        revokeDevice = state.revokeDialogDevice,
        showLicencesDialog = state.showLicencesDialog,
        onUnlockAction = onUnlockAction,
        onConfirmRevoke = onConfirmRevoke,
        onDismissRevoke = { onRequestRevoke(null) },
        onDismissLicences = { onSetLicencesVisible(false) }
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

    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column {
            ToggleRow(
                title = stringResource(R.string.settings_auto_connect_title),
                supportingText = stringResource(R.string.settings_auto_connect_subtitle),
                checked = state.autoConnectEnabled,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetAutoConnect(it))
                }
            )
            HorizontalDivider()
            ToggleRow(
                title = stringResource(R.string.settings_keep_awake_title),
                supportingText = stringResource(R.string.settings_keep_awake_subtitle),
                checked = state.keepOldPhoneAwake,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetKeepOldPhoneAwake(it))
                }
            )
            HorizontalDivider()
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
    val cornerOptions = listOf(
        ChoiceOption(HudCorner.TopStart, stringResource(R.string.settings_hud_corner_top_start)),
        ChoiceOption(HudCorner.TopEnd, stringResource(R.string.settings_hud_corner_top_end)),
        ChoiceOption(
            HudCorner.BottomStart,
            stringResource(R.string.settings_hud_corner_bottom_start)
        ),
        ChoiceOption(HudCorner.BottomEnd, stringResource(R.string.settings_hud_corner_bottom_end))
    )

    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                text = stringResource(R.string.settings_overlay_section),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(start = Spacing.md, top = Spacing.md, end = Spacing.md)
                    .semantics { heading() }
            )
            TelemetryPreviewCard(
                telemetry = state.telemetry,
                hudCorner = state.hudCorner,
                hudEnabled = state.hudEnabled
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
                HorizontalDivider()
                ChoiceRow(
                    title = stringResource(R.string.settings_hud_corner_title),
                    options = cornerOptions,
                    selectedValue = state.hudCorner,
                    onSelect = {
                        onPreferenceAction(SettingsPreferenceAction.SetHudCorner(it))
                    }
                )
            }
        }
    }
}

@Composable
private fun TelemetryPreviewCard(
    telemetry: SettingsTelemetryUi,
    hudCorner: HudCorner,
    hudEnabled: Boolean
) {
    val titleRes = if (telemetry.isLive) {
        R.string.settings_telemetry_live_title
    } else {
        R.string.settings_telemetry_preview_title
    }
    val dash = stringResource(R.string.settings_telemetry_dash)
    val latencyText = telemetry.latencyMs?.let {
        stringResource(R.string.settings_telemetry_ms_value, it)
    } ?: dash
    val fpsText = telemetry.fps?.let {
        stringResource(R.string.settings_telemetry_fps_value, it)
    } ?: dash
    val bitrateText = telemetry.bitrateMbps?.let {
        stringResource(R.string.settings_telemetry_mbps_value, it)
    } ?: dash

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TelemetryColumn(
                    stringResource(R.string.settings_telemetry_latency_label),
                    latencyText
                )
                TelemetryColumn(stringResource(R.string.settings_telemetry_fps_label), fpsText)
                TelemetryColumn(
                    stringResource(R.string.settings_telemetry_bitrate_label),
                    bitrateText
                )
            }
            if (hudEnabled) {
                HudCornerPreviewBox(telemetry = telemetry, hudCorner = hudCorner)
            }
        }
    }
}

@Composable
private fun HudCornerPreviewBox(telemetry: SettingsTelemetryUi, hudCorner: HudCorner) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(HudPreviewHeight),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Hud(
                latencyMs = telemetry.latencyMs ?: 0,
                bitrateMbps = telemetry.bitrateMbps ?: 0f,
                visible = true,
                opacity = HUD_PREVIEW_OPACITY,
                corner = hudCorner,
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
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = value, style = MaterialTheme.typography.titleMedium)
    }
}
