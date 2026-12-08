package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.formatEtaText

private val ProgressBarHeight = 12.dp
private const val PERCENT_MAX = 100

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
    val destName = state.destinationLabel
        ?: stringResource(R.string.file_recovery_dest_pill_unset)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        TransferProgressHeader(state.transferPhase, percent)
        Text(
            text = resolveTransferSubtitle(state, destName),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LinearProgressIndicator(
            progress = { fraction },
            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().height(ProgressBarHeight).clip(CircleShape)
        )
        TransferDestinationFooter(destName)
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
private fun TransferProgressHeader(phase: RecoveryTransferPhase, percent: Int) {
    val titleRes = when (phase) {
        RecoveryTransferPhase.PAUSED -> R.string.file_recovery_transfer_sheet_paused
        RecoveryTransferPhase.COMPLETED -> R.string.file_recovery_transfer_sheet_completed
        RecoveryTransferPhase.ERROR -> R.string.file_recovery_transfer_sheet_error
        else -> R.string.file_recovery_transfer_sheet_title
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold
        )
        Text(
            text = "$percent%",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
private fun resolveTransferSubtitle(state: FileRecoveryUiState, destName: String): String {
    val progress = state.progress
    return when (state.transferPhase) {
        RecoveryTransferPhase.COMPLETED ->
            stringResource(R.string.file_recovery_transfer_done_hint, destName)

        RecoveryTransferPhase.PAUSED ->
            stringResource(R.string.file_recovery_transfer_paused_hint)

        else -> {
            val eta = progress.estimatedSecondsRemaining
            if (eta != null) {
                stringResource(
                    R.string.file_recovery_transfer_eta,
                    progress.completedFiles,
                    progress.totalFiles,
                    formatEtaText(eta)
                )
            } else {
                stringResource(
                    R.string.file_recovery_transfer_items_only,
                    progress.completedFiles,
                    progress.totalFiles
                )
            }
        }
    }
}

@Composable
private fun TransferDestinationFooter(destName: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.file_recovery_transfer_saving_to, destName),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = stringResource(R.string.file_recovery_transfer_safe_local),
            style = MaterialTheme.typography.labelMedium,
            color = VeloCastTheme.colors.success,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun TransferSheetActions(
    phase: RecoveryTransferPhase,
    onAction: (FileRecoveryAction) -> Unit
) {
    val minHeightMod = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        if (phase == RecoveryTransferPhase.COMPLETED) {
            Button(
                onClick = { onAction(FileRecoveryAction.DismissTransferSheet) },
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().then(minHeightMod)
            ) {
                Text(
                    stringResource(R.string.file_recovery_action_done),
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            val pausedOrErr = phase == RecoveryTransferPhase.PAUSED ||
                phase == RecoveryTransferPhase.ERROR
            if (pausedOrErr) {
                Button(
                    onClick = { onAction(FileRecoveryAction.ResumeRecovery) },
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).then(minHeightMod)
                ) {
                    Text(
                        stringResource(R.string.file_recovery_action_resume),
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = { onAction(FileRecoveryAction.PauseRecovery) },
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).then(minHeightMod)
                ) {
                    Text(
                        stringResource(R.string.file_recovery_action_pause),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            OutlinedButton(
                onClick = { onAction(FileRecoveryAction.CancelRecovery) },
                shape = CircleShape,
                modifier = minHeightMod
            ) {
                Text(stringResource(R.string.action_cancel), fontWeight = FontWeight.Bold)
            }
        }
    }
}
