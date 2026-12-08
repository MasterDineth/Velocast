package com.mastersoft.velocast.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoveryMode
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import java.text.NumberFormat

private val DockButtonHeight = 48.dp
private const val DOCK_BADGE_ALPHA = 0.20f

@Composable
internal fun RecoveryFloatingDock(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val isTransferring = state.transferPhase == RecoveryTransferPhase.TRANSFERRING
    val hasSelection = state.activeSelectionCount > 0
    val visible = !state.isBusyScanning && (hasSelection || isTransferring)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = modifier
    ) {
        if (isTransferring) {
            Button(
                onClick = { onAction(FileRecoveryAction.OpenTransferSheet) },
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = DockButtonHeight)
            ) {
                Text(
                    text = stringResource(
                        R.string.file_recovery_transfer_active_chip,
                        state.progress.completedFiles,
                        state.progress.totalFiles
                    ),
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            SelectionActionDock(state = state, onAction = onAction)
        }
    }
}

@Composable
private fun SelectionActionDock(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    val discardAction = when {
        state.mode == RecoveryMode.ADVANCED -> FileRecoveryAction.DiscardExplorerSelection
        state.openAlbumPath != null -> FileRecoveryAction.DiscardPhotoSelection
        else -> FileRecoveryAction.DiscardFolderSelection
    }
    val discardCd = stringResource(R.string.file_recovery_dock_discard_cd)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = { onAction(discardAction) },
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            ),
            contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm),
            modifier = Modifier
                .defaultMinSize(minHeight = DockButtonHeight)
                .semantics { contentDescription = discardCd }
        ) {
            Text(
                text = stringResource(R.string.file_recovery_dock_discard),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
        }
        DockCopyButton(
            label = resolveDockPrimaryLabel(state),
            onClick = {
                val next = if (state.canResumeRecovery) {
                    FileRecoveryAction.ResumeRecovery
                } else {
                    FileRecoveryAction.StartCopy
                }
                onAction(next)
            },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun DockCopyButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm),
        modifier = modifier.defaultMinSize(minHeight = DockButtonHeight)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = Spacing.xs)
            )
            Surface(
                shape = RoundedCornerShape(Spacing.lg),
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = DOCK_BADGE_ALPHA)
            ) {
                Text(
                    text = stringResource(R.string.file_recovery_dock_copy_badge),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xxs)
                )
            }
        }
    }
}

@Composable
private fun resolveDockPrimaryLabel(state: FileRecoveryUiState): String {
    val numFmt = NumberFormat.getIntegerInstance()
    return when {
        state.mode == RecoveryMode.ADVANCED -> {
            val count = state.selectedExplorerPaths.size
            val noun = stringResource(
                if (count ==
                    1
                ) {
                    R.string.file_recovery_word_item
                } else {
                    R.string.file_recovery_word_items
                }
            )
            stringResource(R.string.file_recovery_dock_copy_explorer, count, noun)
        }

        state.openAlbumPath != null -> {
            val count = state.selectedPhotoCount
            val noun = stringResource(
                if (count ==
                    1
                ) {
                    R.string.file_recovery_word_item
                } else {
                    R.string.file_recovery_word_items
                }
            )
            val dest = state.destinationLabel
                ?: stringResource(R.string.file_recovery_dest_pill_unset)
            stringResource(R.string.file_recovery_dock_save_items, count, noun, dest)
        }

        else -> {
            val count = state.selectedFolderCount
            val noun = stringResource(
                if (count == 1) {
                    R.string.file_recovery_word_folder
                } else {
                    R.string.file_recovery_word_folders
                }
            )
            stringResource(
                R.string.file_recovery_dock_save_folders,
                count,
                noun,
                numFmt.format(state.selectedFolderItemCount),
                formatByteSize(state.selectedFolderBytes)
            )
        }
    }
}
