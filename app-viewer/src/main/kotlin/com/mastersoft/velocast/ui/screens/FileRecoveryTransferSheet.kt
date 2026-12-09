package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoveryProgressUi
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import com.mastersoft.velocast.ui.viewmodel.formatEtaText

private val StatusBadgeSize = 44.dp
private val StatusBadgeRadius = 16.dp
private val StatusBadgeIconSize = 24.dp
private val FileRowIconBoxSize = 36.dp
private val FileRowIconBoxRadius = 8.dp
private val FileRowIconSize = 18.dp
private val StatTileRadius = 16.dp
private val PercentTextSize = 32.sp
private const val PERCENT_MAX = 100
private const val BYTES_PER_MB = 1_048_576.0

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveTransferBottomSheet(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = { onAction(FileRecoveryAction.DismissTransferSheet) },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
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
    val fraction = computeTransferFraction(state.transferPhase, progress)
    val percent = (fraction * PERCENT_MAX).toInt().coerceIn(0, PERCENT_MAX)
    val destName = state.destinationLabel
        ?: stringResource(R.string.file_recovery_dest_pill_unset)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        TransferProgressHeader(
            phase = state.transferPhase,
            destName = destName,
            percent = percent
        )
        WavyTransferProgressBar(fraction = fraction, phase = state.transferPhase)
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            if (progress.activeFileName.isNotBlank()) {
                ActiveFileCard(
                    fileName = progress.activeFileName,
                    fileTotalBytes = progress.activeFileTotalBytes
                )
            }
            TransferStatsGrid(phase = state.transferPhase, progress = progress)
        }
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

private data class SheetHeaderVisualSpec(
    val titleRes: Int,
    val subtitle: String,
    val badgeContainer: Color,
    val badgeContent: Color,
    val iconRes: Int,
    val percentColor: Color
)

@Composable
private fun resolveSheetHeaderSpec(
    phase: RecoveryTransferPhase,
    destName: String
): SheetHeaderVisualSpec = when (phase) {
    RecoveryTransferPhase.COMPLETED -> SheetHeaderVisualSpec(
        titleRes = R.string.file_recovery_transfer_sheet_completed,
        subtitle = stringResource(R.string.file_recovery_transfer_done_hint, destName),
        badgeContainer = VeloCastTheme.colors.successContainer,
        badgeContent = VeloCastTheme.colors.onSuccessContainer,
        iconRes = VeloCastIcons.CheckCircle,
        percentColor = VeloCastTheme.colors.success
    )

    RecoveryTransferPhase.PAUSED -> SheetHeaderVisualSpec(
        titleRes = R.string.file_recovery_transfer_sheet_paused,
        subtitle = stringResource(R.string.file_recovery_transfer_paused_hint),
        badgeContainer = MaterialTheme.colorScheme.surfaceContainerHighest,
        badgeContent = MaterialTheme.colorScheme.onSurfaceVariant,
        iconRes = R.drawable.ic_pause,
        percentColor = MaterialTheme.colorScheme.onSurfaceVariant
    )

    RecoveryTransferPhase.ERROR -> SheetHeaderVisualSpec(
        titleRes = R.string.file_recovery_transfer_sheet_error,
        subtitle = stringResource(R.string.file_recovery_transfer_sheet_error_hint),
        badgeContainer = MaterialTheme.colorScheme.errorContainer,
        badgeContent = MaterialTheme.colorScheme.onErrorContainer,
        iconRes = VeloCastIcons.Error,
        percentColor = MaterialTheme.colorScheme.error
    )

    else -> SheetHeaderVisualSpec(
        titleRes = R.string.file_recovery_transfer_sheet_title,
        subtitle = stringResource(R.string.file_recovery_transfer_saving_to, destName),
        badgeContainer = MaterialTheme.colorScheme.secondaryContainer,
        badgeContent = MaterialTheme.colorScheme.onSecondaryContainer,
        iconRes = R.drawable.ic_download,
        percentColor = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun TransferProgressHeader(phase: RecoveryTransferPhase, destName: String, percent: Int) {
    val spec = resolveSheetHeaderSpec(phase, destName)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(end = Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(StatusBadgeSize),
                shape = RoundedCornerShape(StatusBadgeRadius),
                color = spec.badgeContainer,
                contentColor = spec.badgeContent
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(spec.iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(StatusBadgeIconSize)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(spec.titleRes),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = spec.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            text = "$percent%",
            style = MaterialTheme.typography.headlineMedium.copy(
                fontSize = PercentTextSize,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = spec.percentColor
        )
    }
}

@Composable
private fun ActiveFileCard(fileName: String, fileTotalBytes: Long) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(StatTileRadius),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = Spacing.sm),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier.size(FileRowIconBoxSize),
                    shape = RoundedCornerShape(FileRowIconBoxRadius),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.primary
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_file),
                            contentDescription = null,
                            modifier = Modifier.size(FileRowIconSize)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.file_recovery_transfer_stat_current_file),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (fileTotalBytes > 0L) {
                Text(
                    text = formatByteSize(fileTotalBytes),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TransferStatsGrid(phase: RecoveryTransferPhase, progress: RecoveryProgressUi) {
    val filesLabel = stringResource(
        R.string.file_recovery_transfer_items_only,
        progress.completedFiles,
        progress.totalFiles
    )
    val copiedLabel = stringResource(
        R.string.file_recovery_transfer_stat_copied_value,
        formatByteSize(progress.overallBytesTransferred),
        formatByteSize(progress.overallTotalBytes)
    )
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            TransferStatTile(
                label = stringResource(R.string.file_recovery_transfer_stat_speed),
                value = formatSpeedLabel(phase, progress.bytesPerSecond),
                modifier = Modifier.weight(1f)
            )
            TransferStatTile(
                label = stringResource(R.string.file_recovery_transfer_stat_eta),
                value = formatEtaLabel(phase, progress.estimatedSecondsRemaining),
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            TransferStatTile(
                label = stringResource(R.string.file_recovery_transfer_stat_files),
                value = filesLabel,
                modifier = Modifier.weight(1f)
            )
            TransferStatTile(
                label = stringResource(R.string.file_recovery_transfer_stat_copied),
                value = copiedLabel,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun TransferStatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(StatTileRadius),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                ),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun formatSpeedLabel(phase: RecoveryTransferPhase, bytesPerSecond: Long): String =
    when (phase) {
        RecoveryTransferPhase.COMPLETED ->
            stringResource(R.string.file_recovery_transfer_stat_done)

        RecoveryTransferPhase.PAUSED ->
            stringResource(R.string.file_recovery_transfer_stat_speed_value, 0f)

        RecoveryTransferPhase.ERROR ->
            stringResource(R.string.file_recovery_transfer_stat_interrupted)

        else -> if (bytesPerSecond > 0L) {
            stringResource(
                R.string.file_recovery_transfer_stat_speed_value,
                bytesPerSecond / BYTES_PER_MB
            )
        } else {
            stringResource(R.string.file_recovery_transfer_stat_dash)
        }
    }

@Composable
private fun formatEtaLabel(phase: RecoveryTransferPhase, etaSeconds: Long?): String = when (phase) {
    RecoveryTransferPhase.COMPLETED -> formatEtaText(0L)

    RecoveryTransferPhase.PAUSED -> stringResource(R.string.file_recovery_transfer_stat_paused)

    RecoveryTransferPhase.ERROR -> stringResource(R.string.file_recovery_transfer_stat_dash)

    else -> etaSeconds?.let { formatEtaText(it) }
        ?: stringResource(R.string.file_recovery_transfer_stat_dash)
}

@Composable
private fun TransferSheetActions(
    phase: RecoveryTransferPhase,
    onAction: (FileRecoveryAction) -> Unit
) {
    val minHeightMod = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        if (phase == RecoveryTransferPhase.COMPLETED) {
            Button(
                onClick = {
                    haptics.confirm()
                    onAction(FileRecoveryAction.DismissTransferSheet)
                },
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().then(minHeightMod)
            ) {
                Text(
                    text = stringResource(R.string.file_recovery_action_done),
                    fontWeight = FontWeight.Medium
                )
            }
        } else {
            TransferActiveOrPausedActions(
                phase = phase,
                haptics = haptics,
                minHeightMod = minHeightMod,
                onAction = onAction
            )
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TransferActiveOrPausedActions(
    phase: RecoveryTransferPhase,
    haptics: com.mastersoft.velocast.designsystem.theme.VeloCastHaptics,
    minHeightMod: Modifier,
    onAction: (FileRecoveryAction) -> Unit
) {
    val pausedOrErr = phase == RecoveryTransferPhase.PAUSED || phase == RecoveryTransferPhase.ERROR
    if (pausedOrErr) {
        Button(
            onClick = {
                haptics.confirm()
                onAction(FileRecoveryAction.ResumeRecovery)
            },
            shape = CircleShape,
            modifier = Modifier.weight(1f).then(minHeightMod)
        ) {
            Text(
                text = stringResource(R.string.file_recovery_action_resume),
                fontWeight = FontWeight.Medium
            )
        }
    } else {
        FilledTonalButton(
            onClick = {
                haptics.tick()
                onAction(FileRecoveryAction.PauseRecovery)
            },
            shape = CircleShape,
            modifier = Modifier.weight(1f).then(minHeightMod)
        ) {
            Text(
                text = stringResource(R.string.file_recovery_action_pause),
                fontWeight = FontWeight.Medium
            )
        }
    }
    FilledTonalButton(
        onClick = {
            haptics.reject()
            onAction(FileRecoveryAction.CancelRecovery)
        },
        shape = CircleShape,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = minHeightMod
    ) {
        Text(text = stringResource(R.string.action_cancel), fontWeight = FontWeight.Medium)
    }
}
