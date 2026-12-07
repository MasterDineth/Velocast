package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.viewmodel.PairedDeviceSettingsItem
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsUnlockAction

@Composable
internal fun UnlockHelperSection(
    devices: List<PairedDeviceSettingsItem>,
    onUnlockAction: (SettingsUnlockAction) -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.settings_unlock_section),
                style = MaterialTheme.typography.titleMedium,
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
                devices.forEachIndexed { index, device ->
                    UnlockDeviceRow(device = device, onUnlockAction = onUnlockAction)
                    if (index < devices.lastIndex) {
                        HorizontalDivider()
                    }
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
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = device.displayName, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(statusRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (device.hasUnlockPin) {
                Switch(
                    checked = device.unlockPinEnabled,
                    onCheckedChange = {
                        onUnlockAction(SettingsUnlockAction.TogglePinEnabled(device.id, it))
                    }
                )
            }
        }
        UnlockDeviceActions(device = device, onUnlockAction = onUnlockAction)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnlockDeviceActions(
    device: PairedDeviceSettingsItem,
    onUnlockAction: (SettingsUnlockAction) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        OutlinedButton(
            onClick = { onUnlockAction(SettingsUnlockAction.StartSetup(device.id)) },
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
                onClick = { onUnlockAction(SettingsUnlockAction.RequestRemovePin(device.id)) },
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
internal fun PairedPhonesSection(
    devices: List<PairedDeviceSettingsItem>,
    onRequestRevoke: (String?) -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.settings_paired_section),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            if (devices.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_paired_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                devices.forEachIndexed { index, device ->
                    PairedPhoneRow(device = device, onRequestRevoke = onRequestRevoke)
                    if (index < devices.lastIndex) HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun PairedPhoneRow(device: PairedDeviceSettingsItem, onRequestRevoke: (String?) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = device.displayName, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = device.modelName ?: stringResource(R.string.devices_unknown_model),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(
            onClick = { onRequestRevoke(device.id) },
            colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.error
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

@Composable
internal fun ToolsAndAdvancedSection(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onReopenOnboarding: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            SettingsActionButton(
                label = stringResource(R.string.settings_open_diagnostics),
                outlined = true,
                onClick = onOpenDiagnostics
            )
            SettingsActionButton(
                label = stringResource(R.string.settings_reopen_onboarding),
                outlined = false,
                onClick = onReopenOnboarding
            )
            HorizontalDivider()
            SettingsActionButton(
                label = stringResource(R.string.settings_advanced_section),
                outlined = false,
                onClick = { onPreferenceAction(SettingsPreferenceAction.ToggleAdvanced) }
            )
            if (state.advancedExpanded) {
                ToggleRow(
                    title = stringResource(R.string.settings_clipboard_host_to_viewer_title),
                    supportingText = stringResource(
                        R.string.settings_clipboard_host_to_viewer_subtitle
                    ),
                    checked = state.clipboardHostToViewerEnabled,
                    onCheckedChange = {
                        onPreferenceAction(SettingsPreferenceAction.SetClipboardHostToViewer(it))
                    }
                )
                HorizontalDivider()
                ToggleRow(
                    title = stringResource(R.string.settings_file_recovery_title),
                    supportingText = stringResource(R.string.settings_file_recovery_subtitle),
                    checked = state.fileRecoveryEnabled,
                    onCheckedChange = {
                        onPreferenceAction(SettingsPreferenceAction.SetFileRecoveryEnabled(it))
                    }
                )
                Text(
                    text = stringResource(R.string.settings_advanced_methods_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs)
                )
            }
        }
    }
}

@Composable
private fun SettingsActionButton(label: String, outlined: Boolean, onClick: () -> Unit) {
    val modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
    if (outlined) {
        OutlinedButton(onClick = onClick, modifier = modifier) { Text(text = label) }
    } else {
        TextButton(onClick = onClick, modifier = modifier) { Text(text = label) }
    }
}

@Composable
internal fun AboutAndLicencesSection(appVersion: String, onOpenLicences: () -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(
                text = stringResource(R.string.settings_about_section),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.settings_about_version, appVersion),
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = stringResource(R.string.settings_about_licence_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onOpenLicences,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(text = stringResource(R.string.settings_about_open_licences))
            }
        }
    }
}
