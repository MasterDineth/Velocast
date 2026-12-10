package com.mastersoft.velocast.host.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedUiState

@Composable
internal fun AdvancedConfirmationDialogs(
    state: AdvancedUiState,
    onDismissRevoke: () -> Unit,
    onConfirmRevoke: () -> Unit,
    onDismissReset: () -> Unit,
    onConfirmReset: () -> Unit,
    onDismissShizukuGuide: () -> Unit,
    onOpenShizukuSetup: () -> Unit,
    onOpenShizukuDownload: () -> Unit
) {
    if (state.showRevokeConfirm) {
        DestructiveConfirmDialog(
            titleRes = R.string.advanced_revoke_dialog_title,
            bodyRes = R.string.advanced_revoke_dialog_body,
            confirmRes = R.string.advanced_revoke_confirm,
            onDismiss = onDismissRevoke,
            onConfirm = onConfirmRevoke
        )
    }
    if (state.showResetConfirm) {
        DestructiveConfirmDialog(
            titleRes = R.string.advanced_reset_dialog_title,
            bodyRes = R.string.advanced_reset_dialog_body,
            confirmRes = R.string.advanced_reset_confirm,
            onDismiss = onDismissReset,
            onConfirm = onConfirmReset
        )
    }
    if (state.showShizukuGuide) {
        ShizukuGuideDialog(
            onDismiss = onDismissShizukuGuide,
            onOpenSetup = onOpenShizukuSetup,
            onOpenDownload = onOpenShizukuDownload
        )
    }
}

@Composable
private fun DestructiveConfirmDialog(
    @StringRes titleRes: Int,
    @StringRes bodyRes: Int,
    @StringRes confirmRes: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(titleRes)) },
        text = { Text(text = stringResource(bodyRes)) },
        confirmButton = {
            Button(
                onClick = {
                    haptics.reject()
                    onConfirm()
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(confirmRes))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    haptics.tick()
                    onDismiss()
                },
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.dialog_cancel))
            }
        }
    )
}

@Composable
private fun ShizukuGuideDialog(
    onDismiss: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenDownload: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.shizuku_guide_dialog_title)) },
        text = { Text(text = stringResource(R.string.shizuku_guide_dialog_body)) },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    haptics.tick()
                    onOpenSetup()
                },
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.shizuku_guide_open_setup))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                TextButton(
                    onClick = {
                        haptics.tick()
                        onOpenDownload()
                    },
                    shape = CircleShape,
                    modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(text = stringResource(R.string.shizuku_guide_open_download))
                }
                TextButton(
                    onClick = {
                        haptics.tick()
                        onDismiss()
                    },
                    shape = CircleShape,
                    modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(text = stringResource(R.string.shizuku_guide_close))
                }
            }
        }
    )
}
