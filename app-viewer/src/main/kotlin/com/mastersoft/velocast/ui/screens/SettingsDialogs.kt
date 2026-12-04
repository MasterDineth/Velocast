package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.UnlockHelperSecurityWarning
import com.mastersoft.velocast.designsystem.components.PinPad
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.viewmodel.PairedDeviceSettingsItem
import com.mastersoft.velocast.ui.viewmodel.SettingsUnlockAction
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel
import com.mastersoft.velocast.ui.viewmodel.UnlockSetupDialogState

/** Dialogs presented from Settings: Unlock warning/PinPad/remove, Revoke device, and Licences. */
@Composable
internal fun SettingsDialogs(
    unlockDialog: UnlockSetupDialogState?,
    revokeDevice: PairedDeviceSettingsItem?,
    showLicencesDialog: Boolean,
    onUnlockAction: (SettingsUnlockAction) -> Unit,
    onConfirmRevoke: () -> Unit,
    onDismissRevoke: () -> Unit,
    onDismissLicences: () -> Unit
) {
    when (unlockDialog) {
        is UnlockSetupDialogState.Warning -> UnlockWarningDialog(
            state = unlockDialog,
            onToggleRequireAuth = {
                onUnlockAction(SettingsUnlockAction.ToggleRequireAuth(it))
            },
            onConfirm = { onUnlockAction(SettingsUnlockAction.AcknowledgeWarning) },
            onDismiss = { onUnlockAction(SettingsUnlockAction.DismissDialog) }
        )

        is UnlockSetupDialogState.PinEntry -> UnlockPinEntryDialog(
            state = unlockDialog,
            onDigit = { onUnlockAction(SettingsUnlockAction.AppendDigit(it)) },
            onBackspace = { onUnlockAction(SettingsUnlockAction.Backspace) },
            onConfirm = { onUnlockAction(SettingsUnlockAction.ConfirmPin) },
            onDismiss = { onUnlockAction(SettingsUnlockAction.DismissDialog) }
        )

        is UnlockSetupDialogState.ConfirmRemove -> RemoveUnlockPinDialog(
            deviceName = unlockDialog.deviceName,
            onConfirm = { onUnlockAction(SettingsUnlockAction.ConfirmRemovePin) },
            onDismiss = { onUnlockAction(SettingsUnlockAction.DismissDialog) }
        )

        null -> Unit
    }

    if (revokeDevice != null) {
        RevokePairedPhoneDialog(
            deviceName = revokeDevice.displayName,
            onConfirm = onConfirmRevoke,
            onDismiss = onDismissRevoke
        )
    }

    if (showLicencesDialog) {
        OpenSourceLicencesDialog(onDismiss = onDismissLicences)
    }
}

@Composable
private fun UnlockWarningDialog(
    state: UnlockSetupDialogState.Warning,
    onToggleRequireAuth: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(UnlockHelperSecurityWarning.titleResId)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    text = stringResource(UnlockHelperSecurityWarning.bodyResId),
                    style = MaterialTheme.typography.bodyMedium
                )
                ToggleRow(
                    title = stringResource(R.string.settings_unlock_require_auth_title),
                    supportingText = stringResource(
                        R.string.settings_unlock_require_auth_subtitle
                    ),
                    checked = state.requireUserAuth,
                    onCheckedChange = onToggleRequireAuth
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(UnlockHelperSecurityWarning.confirmResId))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun UnlockPinEntryDialog(
    state: UnlockSetupDialogState.PinEntry,
    onDigit: (Int) -> Unit,
    onBackspace: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = stringResource(R.string.settings_unlock_pin_title, state.deviceName))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                Text(
                    text = stringResource(R.string.settings_unlock_pin_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                state.errorRes?.let { errorRes ->
                    Text(
                        text = stringResource(errorRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                PinPad(
                    enteredLength = state.enteredLength,
                    maxLength = SettingsViewModel.MAX_PIN_LENGTH,
                    minLength = SettingsViewModel.MIN_PIN_LENGTH,
                    onDigitClick = onDigit,
                    onBackspaceClick = onBackspace,
                    onConfirmClick = onConfirm,
                    secureWindow = true
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun RemoveUnlockPinDialog(
    deviceName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.settings_unlock_remove_title, deviceName)) },
        text = { Text(text = stringResource(R.string.settings_unlock_remove_body)) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.settings_unlock_remove))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun RevokePairedPhoneDialog(
    deviceName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.settings_revoke_title, deviceName)) },
        text = { Text(text = stringResource(R.string.settings_revoke_body)) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.settings_paired_revoke))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun OpenSourceLicencesDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.settings_licences_dialog_title)) },
        text = {
            Text(
                text = stringResource(R.string.settings_licences_dialog_body),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_close))
            }
        }
    )
}
