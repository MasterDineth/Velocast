package com.mastersoft.velocast.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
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
    val reduceMotion = VeloCastTheme.motion.reduceMotion
    val animMs = VeloCastTheme.motion.shortDurationMs
    val haptics = rememberVeloCastHaptics()
    AnimatedVisibility(
        visible = visible,
        enter = if (reduceMotion) {
            EnterTransition.None
        } else {
            slideInVertically(tween(animMs, easing = FastOutSlowInEasing)) { it / 2 } +
                fadeIn(tween(animMs))
        },
        exit = if (reduceMotion) {
            ExitTransition.None
        } else {
            slideOutVertically(tween(animMs, easing = FastOutSlowInEasing)) { it / 2 } +
                fadeOut(tween(animMs))
        },
        modifier = modifier
    ) {
        if (isTransferring) {
            Button(
                onClick = {
                    haptics.tick()
                    onAction(FileRecoveryAction.OpenTransferSheet)
                },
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
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = {
                haptics.reject()
                onAction(discardAction)
            },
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
                haptics.confirm()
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
private fun resolveDockPrimaryLabel(state: FileRecoveryUiState): String = when {
    state.mode == RecoveryMode.ADVANCED -> {
        val count = state.selectedExplorerPaths.size
        val noun = stringResource(itemNounRes(count))
        stringResource(R.string.file_recovery_dock_copy_explorer, count, noun)
    }

    state.openAlbumPath != null ||
        (state.selectedPhotoCount > 0 && state.selectedFolderCount == 0) -> {
        val count = state.selectedPhotoCount
        val dest = state.destinationLabel ?: stringResource(R.string.file_recovery_dest_pill_unset)
        stringResource(
            R.string.file_recovery_dock_save_items,
            count,
            stringResource(itemNounRes(count)),
            dest
        )
    }

    else -> resolveMediaFoldersDockLabel(state)
}

@Composable
private fun resolveMediaFoldersDockLabel(state: FileRecoveryUiState): String {
    val folderNoun = stringResource(
        if (state.selectedFolderCount == 1) {
            R.string.file_recovery_word_folder
        } else {
            R.string.file_recovery_word_folders
        }
    )
    return if (state.selectedPhotoCount > 0) {
        stringResource(
            R.string.file_recovery_dock_save_mixed,
            state.selectedFolderCount,
            folderNoun,
            state.selectedPhotoCount,
            stringResource(itemNounRes(state.selectedPhotoCount))
        )
    } else {
        stringResource(
            R.string.file_recovery_dock_save_folders,
            state.selectedFolderCount,
            folderNoun,
            NumberFormat.getIntegerInstance().format(state.selectedFolderItemCount),
            formatByteSize(state.selectedFolderBytes)
        )
    }
}

private fun itemNounRes(count: Int): Int =
    if (count == 1) R.string.file_recovery_word_item else R.string.file_recovery_word_items

@Composable
internal fun SlidingModeSwitchTrack(
    mode: RecoveryMode,
    containerPadding: Dp,
    reduceMotion: Boolean,
    onSelectMode: (RecoveryMode) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(containerPadding)) {
        val segmentWidth = (maxWidth - containerPadding).coerceAtLeast(Dp.Hairline) / 2f
        val targetOffset = if (mode == RecoveryMode.MEDIA) {
            Dp.Hairline
        } else {
            segmentWidth + containerPadding
        }
        val pillSpec = if (reduceMotion) {
            snap()
        } else {
            spring<Dp>(stiffness = Spring.StiffnessMediumLow)
        }
        val indicatorOffset by animateDpAsState(
            targetOffset,
            pillSpec,
            label = "modeSwitchPillOffset"
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(segmentWidth)
                .height(Spacing.minTouchTarget)
        ) {}
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(containerPadding)
        ) {
            ModeSegmentPill(
                label = stringResource(R.string.file_recovery_mode_media),
                selected = mode == RecoveryMode.MEDIA,
                onClick = {
                    haptics.tick()
                    onSelectMode(RecoveryMode.MEDIA)
                },
                modifier = Modifier.weight(1f)
            )
            ModeSegmentPill(
                label = stringResource(R.string.file_recovery_mode_advanced),
                selected = mode == RecoveryMode.ADVANCED,
                onClick = {
                    haptics.tick()
                    onSelectMode(RecoveryMode.ADVANCED)
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}
