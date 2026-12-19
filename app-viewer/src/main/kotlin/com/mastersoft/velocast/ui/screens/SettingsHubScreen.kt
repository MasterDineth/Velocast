package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.PairedDeviceSettingsItem
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel

private val PairedAvatarSize = 48.dp
private val PairedAvatarIconSize = 24.dp
private val PairedCheckBadgeSize = 18.dp
private val PairedCheckIconSize = 12.dp
private val PairedCardMinHeight = 64.dp
private val PairedChevronSize = 20.dp

/** Navigation callbacks from the Settings Hub to its 5 categorized sub-screens. */
data class SettingsHubNavigation(
    val onOpenConnectionStream: () -> Unit = {},
    val onOpenRecordingOverlay: () -> Unit = {},
    val onOpenDevicesSecurity: () -> Unit = {},
    val onOpenDataDiagnostics: () -> Unit = {},
    val onOpenAppLegal: () -> Unit = {}
)

/** Stateful Settings Hub destination wired to the shared [SettingsViewModel] (`S18C`). */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    navigation: SettingsHubNavigation,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsHubContent(state = state, navigation = navigation, modifier = modifier)
}

/** Stateless categorized M3 Expressive Settings Hub (`S18C`). */
@Composable
fun SettingsHubContent(
    state: SettingsUiState,
    navigation: SettingsHubNavigation,
    modifier: Modifier = Modifier
) {
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    val primaryDevice = state.primaryPairedDevice

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.lg,
            bottom = Spacing.xxl + bottomOverlayPadding
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg)
    ) {
        item(key = "hub_header") {
            SettingsHubHeader()
        }
        if (primaryDevice != null) {
            item(key = "paired_host_summary") {
                PairedHostSummaryCard(
                    device = primaryDevice,
                    onClick = navigation.onOpenDevicesSecurity
                )
            }
        }
        item(key = "group_stream_mirroring") {
            StreamMirroringHubGroup(
                state = state,
                onOpenConnectionStream = navigation.onOpenConnectionStream,
                onOpenRecordingOverlay = navigation.onOpenRecordingOverlay
            )
        }
        item(key = "group_devices_security") {
            DevicesSecurityHubGroup(
                deviceCount = state.pairedDevices.size,
                onOpenDevicesSecurity = navigation.onOpenDevicesSecurity
            )
        }
        item(key = "group_data_diagnostics") {
            DataDiagnosticsHubGroup(
                fileRecoveryEnabled = state.fileRecoveryEnabled,
                onOpenDataDiagnostics = navigation.onOpenDataDiagnostics
            )
        }
        item(key = "group_app_legal") {
            AppLegalHubGroup(
                appVersion = state.appVersion,
                onOpenAppLegal = navigation.onOpenAppLegal
            )
        }
    }
}

@Composable
private fun SettingsHubHeader() {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            text = stringResource(R.string.settings_hub_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PairedHostSummaryCard(device: PairedDeviceSettingsItem, onClick: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    val modelLabel = device.modelName ?: stringResource(R.string.devices_unknown_model)
    SettingsExpressiveCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = PairedCardMinHeight)
                .clickable(role = Role.Button) {
                    haptics.tick()
                    onClick()
                }
                .padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            PairedHostAvatar()
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
            ) {
                Text(
                    text = device.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.settings_hub_paired_host_meta, modelLabel),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(PairedChevronSize)
            )
        }
    }
}

@Composable
private fun PairedHostAvatar() {
    Box(modifier = Modifier.size(PairedAvatarSize)) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shadowElevation = 0.dp,
            modifier = Modifier.fillMaxSize()
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(VeloCastIcons.PhoneRescue),
                    contentDescription = null,
                    modifier = Modifier.size(PairedAvatarIconSize)
                )
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(PairedCheckBadgeSize)
                .background(VeloCastTheme.colors.success, CircleShape)
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Check),
                contentDescription = null,
                tint = VeloCastTheme.colors.onSuccess,
                modifier = Modifier.size(PairedCheckIconSize)
            )
        }
    }
}

@Composable
private fun StreamMirroringHubGroup(
    state: SettingsUiState,
    onOpenConnectionStream: () -> Unit,
    onOpenRecordingOverlay: () -> Unit
) {
    val qualityLabel = when (state.qualityPreset) {
        StreamQualityPreset.AUTO -> stringResource(R.string.settings_quality_auto_label)
        StreamQualityPreset.BALANCED -> stringResource(R.string.settings_quality_balanced_label)
        StreamQualityPreset.MAX -> stringResource(R.string.settings_quality_max_label)
    }
    val audioLabel = stringResource(
        if (state.audioForwardingEnabled) {
            R.string.settings_summary_audio_on
        } else {
            R.string.settings_summary_audio_off
        }
    )
    val streamSummary = stringResource(R.string.settings_summary_stream, qualityLabel, audioLabel)
    val hudSummary = stringResource(
        if (state.hudEnabled) {
            R.string.settings_summary_hud_on
        } else {
            R.string.settings_summary_hud_off
        }
    )

    SettingsHubGroup(titleRes = R.string.settings_group_stream_mirroring) {
        SettingsHubRow(
            spec = SettingsHubRowSpec(
                iconRes = R.drawable.ic_cast_connected,
                iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                iconTint = MaterialTheme.colorScheme.primary,
                title = stringResource(R.string.settings_cat_connection_stream),
                subtitle = stringResource(R.string.settings_cat_connection_stream_sub),
                trailingSummary = streamSummary,
                trailingHighlight = true
            ),
            onClick = onOpenConnectionStream
        )
        SettingsSubtleDivider()
        SettingsHubRow(
            spec = SettingsHubRowSpec(
                iconRes = VeloCastIcons.Tune,
                iconContainer = VeloCastTheme.colors.successContainer,
                iconTint = VeloCastTheme.colors.success,
                title = stringResource(R.string.settings_cat_recording_overlay),
                subtitle = stringResource(R.string.settings_cat_recording_overlay_sub),
                trailingSummary = hudSummary,
                trailingHighlight = state.hudEnabled
            ),
            onClick = onOpenRecordingOverlay
        )
    }
}

@Composable
private fun DevicesSecurityHubGroup(deviceCount: Int, onOpenDevicesSecurity: () -> Unit) {
    val countSummary = when (deviceCount) {
        0 -> stringResource(R.string.settings_summary_devices_none)
        1 -> stringResource(R.string.settings_summary_devices_one)
        else -> stringResource(R.string.settings_summary_devices_many, deviceCount)
    }
    SettingsHubGroup(titleRes = R.string.settings_group_devices_security) {
        SettingsHubRow(
            spec = SettingsHubRowSpec(
                iconRes = R.drawable.ic_lock,
                iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                title = stringResource(R.string.settings_cat_devices_unlock_title),
                subtitle = stringResource(R.string.settings_cat_devices_unlock_sub),
                trailingSummary = countSummary
            ),
            onClick = onOpenDevicesSecurity
        )
    }
}

@Composable
private fun DataDiagnosticsHubGroup(
    fileRecoveryEnabled: Boolean,
    onOpenDataDiagnostics: () -> Unit
) {
    val recoverySummary = stringResource(
        if (fileRecoveryEnabled) R.string.settings_summary_on else R.string.settings_summary_off
    )
    SettingsHubGroup(titleRes = R.string.settings_group_data_diagnostics) {
        SettingsHubRow(
            spec = SettingsHubRowSpec(
                iconRes = R.drawable.ic_build,
                iconContainer = MaterialTheme.colorScheme.surfaceContainerHigh,
                iconTint = MaterialTheme.colorScheme.primary,
                title = stringResource(R.string.settings_cat_data_diagnostics),
                subtitle = stringResource(R.string.settings_cat_data_diagnostics_sub),
                trailingSummary = recoverySummary,
                trailingHighlight = fileRecoveryEnabled
            ),
            onClick = onOpenDataDiagnostics
        )
    }
}

@Composable
private fun AppLegalHubGroup(appVersion: String, onOpenAppLegal: () -> Unit) {
    SettingsHubGroup(titleRes = R.string.settings_group_app_legal) {
        SettingsHubRow(
            spec = SettingsHubRowSpec(
                iconRes = VeloCastIcons.Info,
                iconContainer = MaterialTheme.colorScheme.surfaceContainerHigh,
                iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                title = stringResource(R.string.settings_cat_app_legal),
                subtitle = stringResource(R.string.settings_cat_app_legal_sub),
                trailingSummary = appVersion,
                trailingMonospace = true
            ),
            onClick = onOpenAppLegal
        )
    }
}
