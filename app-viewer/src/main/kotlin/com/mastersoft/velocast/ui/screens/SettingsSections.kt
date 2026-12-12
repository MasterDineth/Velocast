package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.viewmodel.PairedDeviceSettingsItem
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsUnlockAction

private val ChevronIconSize = 18.dp
private const val DIVIDER_ALPHA = 0.4f

@Composable
internal fun SettingsExpressiveCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        content = content
    )
}

@Composable
internal fun SettingsSubtleDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DIVIDER_ALPHA)
    )
}

@Composable
internal fun UnlockHelperSection(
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
        color = MaterialTheme.colorScheme.surfaceContainer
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
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        FilledTonalButton(
            onClick = { onUnlockAction(SettingsUnlockAction.StartSetup(device.id)) },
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
                onClick = { onUnlockAction(SettingsUnlockAction.RequestRemovePin(device.id)) },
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
internal fun PairedPhonesSection(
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
                    PairedPhoneRow(device = device, onRequestRevoke = onRequestRevoke)
                }
            }
        }
    }
}

@Composable
private fun PairedPhoneRow(device: PairedDeviceSettingsItem, onRequestRevoke: (String?) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer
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

@Composable
internal fun ToolsAndAdvancedSection(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onReopenOnboarding: () -> Unit
) {
    SettingsExpressiveCard {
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
            SettingsSubtleDivider()
            val haptics = rememberVeloCastHaptics()
            TextButton(
                onClick = {
                    haptics.tick()
                    onPreferenceAction(SettingsPreferenceAction.ToggleAdvanced)
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(text = stringResource(R.string.settings_advanced_section))
                Icon(
                    painter = painterResource(
                        if (state.advancedExpanded) {
                            VeloCastIcons.ExpandLess
                        } else {
                            VeloCastIcons.ExpandMore
                        }
                    ),
                    contentDescription = null,
                    modifier = Modifier
                        .padding(start = Spacing.xxs)
                        .size(ChevronIconSize)
                )
            }
            if (state.advancedExpanded) {
                AdvancedSettingsOptions(
                    state = state,
                    onPreferenceAction = onPreferenceAction
                )
            }
        }
    }
}

@Composable
private fun AdvancedSettingsOptions(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    ToggleRow(
        title = stringResource(R.string.settings_clipboard_host_to_viewer_title),
        supportingText = stringResource(R.string.settings_clipboard_host_to_viewer_subtitle),
        checked = state.clipboardHostToViewerEnabled,
        onCheckedChange = {
            haptics.tick()
            onPreferenceAction(SettingsPreferenceAction.SetClipboardHostToViewer(it))
        }
    )
    SettingsSubtleDivider()
    ToggleRow(
        title = stringResource(R.string.settings_file_recovery_title),
        supportingText = stringResource(R.string.settings_file_recovery_subtitle),
        checked = state.fileRecoveryEnabled,
        onCheckedChange = {
            haptics.tick()
            onPreferenceAction(SettingsPreferenceAction.SetFileRecoveryEnabled(it))
        }
    )
    SettingsSubtleDivider()
    ToggleRow(
        title = stringResource(R.string.settings_audio_forwarding_title),
        supportingText = stringResource(R.string.settings_audio_forwarding_subtitle),
        checked = state.audioForwardingEnabled,
        onCheckedChange = {
            haptics.tick()
            onPreferenceAction(SettingsPreferenceAction.SetAudioForwardingEnabled(it))
        }
    )
    Text(
        text = stringResource(R.string.settings_advanced_methods_note),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs)
    )
}

@Composable
private fun SettingsActionButton(label: String, outlined: Boolean, onClick: () -> Unit) {
    val modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
    if (outlined) {
        FilledTonalButton(
            onClick = onClick,
            shape = CircleShape,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            modifier = modifier
        ) {
            Text(text = label)
        }
    } else {
        TextButton(onClick = onClick, shape = CircleShape, modifier = modifier) {
            Text(text = label)
        }
    }
}

@Composable
internal fun AboutAndLicencesSection(appVersion: String, onOpenLicences: () -> Unit) {
    SettingsExpressiveCard {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(
                text = stringResource(R.string.settings_about_section),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.settings_about_version, appVersion),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = FontFamily.Monospace
                ),
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.settings_about_licence_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FilledTonalButton(
                onClick = onOpenLicences,
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.xs)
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
