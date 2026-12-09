package com.mastersoft.velocast.ui.screens

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupKind

@Composable
internal fun BackupConfirmationDialog(
    kind: DeviceDataBackupKind,
    destinationLabel: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    val isContacts = kind == DeviceDataBackupKind.CONTACTS
    val titleRes = if (isContacts) {
        R.string.file_recovery_backup_confirm_contacts_title
    } else {
        R.string.file_recovery_backup_confirm_sms_title
    }
    val dataNoun = stringResource(
        if (isContacts) {
            R.string.file_recovery_backup_confirm_contacts_noun
        } else {
            R.string.file_recovery_backup_confirm_sms_noun
        }
    )
    val body = if (!destinationLabel.isNullOrBlank()) {
        stringResource(
            R.string.file_recovery_backup_confirm_body_with_dest,
            dataNoun,
            destinationLabel
        )
    } else {
        stringResource(R.string.file_recovery_backup_confirm_body_no_dest, dataNoun)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(titleRes)) },
        text = { Text(text = body) },
        confirmButton = {
            Button(
                onClick = {
                    haptics.confirm()
                    onConfirm()
                }
            ) {
                Text(text = stringResource(R.string.file_recovery_backup_confirm_action))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    haptics.tick()
                    onDismiss()
                }
            ) {
                Text(text = stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
internal fun DiscardSelectionWarningDialog(
    selectedCount: Int,
    onKeep: () -> Unit,
    onDiscard: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    val noun = stringResource(
        if (selectedCount == 1) {
            R.string.file_recovery_word_item
        } else {
            R.string.file_recovery_word_items
        }
    )
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(text = stringResource(R.string.file_recovery_discard_selection_title)) },
        text = {
            Text(
                text = stringResource(
                    R.string.file_recovery_discard_selection_body,
                    selectedCount,
                    noun
                )
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    haptics.reject()
                    onDiscard()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                )
            ) {
                Text(text = stringResource(R.string.file_recovery_discard_selection_discard))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    haptics.tick()
                    onKeep()
                }
            ) {
                Text(text = stringResource(R.string.file_recovery_discard_selection_keep))
            }
        }
    )
}
