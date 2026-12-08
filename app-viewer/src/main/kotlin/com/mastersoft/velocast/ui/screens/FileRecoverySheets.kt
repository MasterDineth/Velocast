package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoveryDeviceOptionUi
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.formatTransferSpeedMbPerSec

private val ProgressBarHeight = 10.dp
private val CheckIconSize = 16.dp
private const val OFFLINE_ROW_ALPHA = 0.6f
private const val PERCENT_MAX = 100

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicePickerBottomSheet(
    devices: List<RecoveryDeviceOptionUi>,
    onSelectDevice: (String) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        DevicePickerSheetContent(devices = devices, onSelectDevice = onSelectDevice)
    }
}

@Composable
internal fun DevicePickerSheetContent(
    devices: List<RecoveryDeviceOptionUi>,
    onSelectDevice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Text(
            text = stringResource(R.string.file_recovery_device_picker_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = stringResource(R.string.file_recovery_device_picker_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (devices.isEmpty()) {
            Text(
                text = stringResource(R.string.file_recovery_device_picker_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = Spacing.sm)
            )
        } else {
            devices.forEach { device ->
                DevicePickerRow(device = device, onClick = { onSelectDevice(device.id) })
            }
        }
    }
}

@Composable
private fun DevicePickerRow(device: RecoveryDeviceOptionUi, onClick: () -> Unit) {
    val isOffline = device.status == DeviceStatus.Offline
    val containerColor = if (device.isSelected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val contentColor = if (device.isSelected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val modelLabel = device.modelName ?: stringResource(R.string.devices_unknown_model)
    val meta = stringResource(
        R.string.file_recovery_device_meta,
        modelLabel,
        resolveMethodLabel(device.method),
        resolveStatusLabel(device.status)
    )

    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isOffline && !device.isSelected) OFFLINE_ROW_ALPHA else 1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            DevicePickerTrailingBadge(isSelected = device.isSelected, isOffline = isOffline)
        }
    }
}

@Composable
private fun DevicePickerTrailingBadge(isSelected: Boolean, isOffline: Boolean) {
    when {
        isSelected -> Icon(
            painter = painterResource(VeloCastIcons.Check),
            contentDescription = null,
            modifier = Modifier.size(CheckIconSize)
        )

        isOffline -> Text(
            text = stringResource(R.string.file_recovery_device_offline),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        else -> Text(
            text = stringResource(R.string.file_recovery_device_connect),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTransferBottomSheet(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    ModalBottomSheet(onDismissRequest = { onAction(FileRecoveryAction.DismissTransferSheet) }) {
        LiveTransferSheetContent(state = state, onAction = onAction)
    }
}

@Composable
internal fun LiveTransferSheetContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = state.progress
    val fraction = when {
        state.transferPhase == RecoveryTransferPhase.COMPLETED -> 1f

        progress.overallTotalBytes > 0L ->
            (progress.overallBytesTransferred.toFloat() / progress.overallTotalBytes.toFloat())
                .coerceIn(0f, 1f)

        else -> 0f
    }
    val percent = (fraction * PERCENT_MAX).toInt().coerceIn(0, PERCENT_MAX)
    val titleRes = when (state.transferPhase) {
        RecoveryTransferPhase.PAUSED -> R.string.file_recovery_transfer_sheet_paused
        RecoveryTransferPhase.COMPLETED -> R.string.file_recovery_transfer_sheet_completed
        RecoveryTransferPhase.ERROR -> R.string.file_recovery_transfer_sheet_error
        else -> R.string.file_recovery_transfer_sheet_title
    }
    val destName = state.destinationLabel
        ?: stringResource(R.string.file_recovery_dest_pill_unset)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        TransferSheetProgressDetails(titleRes, percent, fraction, state, destName)
        state.error?.let { err ->
            ViewerErrorPanel(
                error = err,
                onFixAction = { onAction(FileRecoveryAction.ErrorFix(it)) },
                onCopyDiagnostics = {
                    onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.CopyDiagnostics))
                }
            )
        }
        TransferSheetActions(phase = state.transferPhase, onAction = onAction)
    }
}

@Composable
private fun TransferSheetProgressDetails(
    titleRes: Int,
    percent: Int,
    fraction: Float,
    state: FileRecoveryUiState,
    destName: String
) {
    val progress = state.progress
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "$percent%",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )
    }
    if (progress.activeFileName.isNotEmpty()) {
        Text(
            text = stringResource(
                R.string.file_recovery_transfer_speed,
                progress.activeFileName,
                formatTransferSpeedMbPerSec(progress.bytesPerSecond)
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
    LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier.fillMaxWidth().height(ProgressBarHeight).clip(CircleShape)
    )
    TransferSheetSummaryRow(
        completedFiles = progress.completedFiles,
        totalFiles = progress.totalFiles,
        destName = destName,
        verifiedFiles = progress.verifiedFiles
    )
}

@Composable
private fun TransferSheetSummaryRow(
    completedFiles: Int,
    totalFiles: Int,
    destName: String,
    verifiedFiles: Int
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(
                R.string.file_recovery_transfer_files_dest,
                completedFiles,
                totalFiles,
                destName
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = stringResource(R.string.file_recovery_transfer_verified_count, verifiedFiles),
            style = MaterialTheme.typography.labelMedium,
            color = VeloCastTheme.colors.success,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun TransferSheetActions(
    phase: RecoveryTransferPhase,
    onAction: (FileRecoveryAction) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        when (phase) {
            RecoveryTransferPhase.COMPLETED -> Button(
                onClick = { onAction(FileRecoveryAction.DismissTransferSheet) },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.file_recovery_action_done))
            }

            RecoveryTransferPhase.PAUSED, RecoveryTransferPhase.ERROR -> {
                Button(
                    onClick = { onAction(FileRecoveryAction.ResumeRecovery) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(text = stringResource(R.string.file_recovery_action_resume))
                }
                OutlinedButton(
                    onClick = { onAction(FileRecoveryAction.CancelRecovery) },
                    modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(text = stringResource(R.string.action_cancel))
                }
            }

            else -> {
                FilledTonalButton(
                    onClick = { onAction(FileRecoveryAction.PauseRecovery) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(text = stringResource(R.string.file_recovery_action_pause))
                }
                OutlinedButton(
                    onClick = { onAction(FileRecoveryAction.CancelRecovery) },
                    modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(text = stringResource(R.string.action_cancel))
                }
            }
        }
    }
}

@Composable
private fun resolveMethodLabel(method: LaunchMethod): String = when (method) {
    LaunchMethod.ADB_WIFI -> stringResource(R.string.method_wifi)
    LaunchMethod.ADB_USB -> stringResource(R.string.method_usb)
    LaunchMethod.SHIZUKU -> stringResource(R.string.method_shizuku)
    LaunchMethod.ROOT -> stringResource(R.string.method_root)
}

@Composable
private fun resolveStatusLabel(status: DeviceStatus): String = when (status) {
    DeviceStatus.Ready -> stringResource(R.string.file_recovery_device_ready)

    DeviceStatus.NeedsAttention -> stringResource(R.string.file_recovery_device_needs_attention)

    DeviceStatus.Offline -> stringResource(R.string.file_recovery_device_offline)

    DeviceStatus.Connecting ->
        stringResource(com.mastersoft.velocast.designsystem.R.string.vc_status_connecting)
}
