package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.PairedDeviceSettingsItem
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsUnlockAction
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel

/** Stateful Devices & Security settings screen (`S18C`). */
@Composable
fun SettingsDevicesSecurityScreen(viewModel: SettingsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsDevicesSecurityContent(
        state = state,
        onUnlockAction = viewModel::onUnlockAction,
        onRequestRevoke = viewModel::onRequestRevoke,
        onConfirmRevoke = viewModel::onConfirmRevoke,
        modifier = modifier
    )
}

/** Stateless Devices & Security settings screen covering Unlock helper and Paired devices. */
@Composable
fun SettingsDevicesSecurityContent(
    state: SettingsUiState,
    onUnlockAction: (SettingsUnlockAction) -> Unit,
    onRequestRevoke: (String?) -> Unit,
    onConfirmRevoke: () -> Unit,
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
        item(key = "unlock_helper") {
            UnlockHelperCard(devices = state.pairedDevices, onUnlockAction = onUnlockAction)
        }
        item(key = "paired_devices") {
            PairedDevicesCard(devices = state.pairedDevices, onRequestRevoke = onRequestRevoke)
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
private fun UnlockHelperCard(
    devices: List<PairedDeviceSettingsItem>,
    onUnlockAction: (SettingsUnlockAction) -> Unit
) {
    SettingsExpressiveCard {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.settings_unlock_section),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.settings_unlock_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (devices.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_paired_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                devices.forEach { device ->
                    UnlockDeviceRow(device = device, onUnlockAction = onUnlockAction)
                }
            }
        }
    }
}

@Composable
private fun UnlockDeviceRow(
    device: PairedDeviceSettingsItem,
    onUnlockAction: (SettingsUnlockAction) -> Unit
) {
    val statusRes = when {
        !device.hasUnlockPin -> R.string.settings_unlock_status_none
        device.unlockPinEnabled -> R.string.settings_unlock_status_enabled
        else -> R.string.settings_unlock_status_paused
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device.displayName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(statusRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (device.hasUnlockPin) {
                    val haptics = rememberVeloCastHaptics()
                    Switch(
                        checked = device.unlockPinEnabled,
                        onCheckedChange = {
                            haptics.tick()
                            onUnlockAction(SettingsUnlockAction.TogglePinEnabled(device.id, it))
                        }
                    )
                }
            }
            UnlockDeviceActions(device = device, onUnlockAction = onUnlockAction)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnlockDeviceActions(
    device: PairedDeviceSettingsItem,
    onUnlockAction: (SettingsUnlockAction) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        FilledTonalButton(
            onClick = {
                haptics.tick()
                onUnlockAction(SettingsUnlockAction.StartSetup(device.id))
            },
            shape = CircleShape,
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(
                text = stringResource(
                    if (device.hasUnlockPin) {
                        R.string.settings_unlock_change
                    } else {
                        R.string.settings_unlock_setup
                    }
                )
            )
        }
        if (device.hasUnlockPin) {
            TextButton(
                onClick = {
                    haptics.tick()
                    onUnlockAction(SettingsUnlockAction.RequestRemovePin(device.id))
                },
                shape = CircleShape,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.settings_unlock_remove))
            }
        }
    }
}

@Composable
private fun PairedDevicesCard(
    devices: List<PairedDeviceSettingsItem>,
    onRequestRevoke: (String?) -> Unit
) {
    SettingsExpressiveCard {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.settings_paired_section),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            if (devices.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_paired_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                devices.forEach { device ->
                    PairedDeviceRow(device = device, onRequestRevoke = onRequestRevoke)
                }
            }
        }
    }
}

@Composable
private fun PairedDeviceRow(device: PairedDeviceSettingsItem, onRequestRevoke: (String?) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = device.modelName ?: stringResource(R.string.devices_unknown_model),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val haptics = rememberVeloCastHaptics()
            FilledTonalButton(
                onClick = {
                    haptics.reject()
                    onRequestRevoke(device.id)
                },
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.settings_paired_revoke))
            }
        }
    }
}
