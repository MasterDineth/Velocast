package com.mastersoft.velocast.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.ExplorerEntry
import com.mastersoft.velocast.ui.viewmodel.ExplorerEntryUi
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import java.text.NumberFormat

private const val EXPLORER_GRID_COLUMNS = 3
private val GridTileRadius = 16.dp
private val GridVisualSize = 52.dp
private val GridFolderIconSize = 36.dp
private val GridFileIconSize = 24.dp
private val GridPreviewBtnSize = 26.dp
private val GridPreviewIconSize = 15.dp
private val ToggleChipSize = 32.dp
private val ToggleIconSize = 18.dp
private val BottomDockClearance = 96.dp
private const val TRAILING_SCALE_FROM = 0.8f

@Composable
internal fun RecoveryAdvancedGrid(
    state: FileRecoveryUiState,
    parentPath: String?,
    emptyDir: Boolean,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    gridState: LazyGridState,
    modifier: Modifier = Modifier
) {
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    val isSelectionMode = state.selectedExplorerPaths.isNotEmpty() ||
        state.explorerEntries.any { it.isSelected }
    LazyVerticalGrid(
        columns = GridCells.Fixed(EXPLORER_GRID_COLUMNS),
        state = gridState,
        modifier = modifier.fillMaxSize().scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = BottomDockClearance + bottomOverlayPadding
        ),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            DeviceDataBackupSection(state = state, onAction = onAction)
        }
        state.backupBannerKind?.let { kind ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                BackupRestrictedBanner(
                    kind = kind,
                    onDismiss = { onAction(FileRecoveryAction.DismissBackupBanner) }
                )
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            ExplorerHeaderRow(state = state, onAction = onAction)
        }
        if (parentPath != null) {
            item(key = "explorer_up", span = { GridItemSpan(maxLineSpan) }) {
                ExplorerUpRow(parentPath) { onAction(FileRecoveryAction.NavigateExplorerUp) }
            }
        }
        if (emptyDir) {
            item(span = { GridItemSpan(maxLineSpan) }) { ExplorerEmptyNotice() }
        } else {
            items(items = state.explorerEntries, key = { it.entry.remotePath }) { rowUi ->
                ExplorerGridTile(
                    rowUi = rowUi,
                    isSelectionMode = isSelectionMode,
                    onAction = onAction,
                    onThumbnailRequested = onThumbnailRequested
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExplorerGridTile(
    rowUi: ExplorerEntryUi,
    isSelectionMode: Boolean,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit
) {
    val entry = rowUi.entry
    val haptics = rememberVeloCastHaptics()
    val mediaItem = rowUi.mediaItemOrNull()
    if (mediaItem != null) {
        LaunchedEffect(entry.remotePath) { onThumbnailRequested(entry.remotePath) }
    }
    val onTapPreview: (() -> Unit)? = mediaItem?.let {
        {
            haptics.tick()
            onAction(FileRecoveryAction.OpenLightbox(it))
        }
    }
    val onTileClick: () -> Unit = {
        handleExplorerEntryClick(
            entry = entry,
            mediaItem = mediaItem,
            isSelectionMode = isSelectionMode,
            haptics = haptics,
            onAction = onAction
        )
    }
    val onTileLongClick: () -> Unit = {
        haptics.tick()
        onAction(FileRecoveryAction.ToggleExplorerSelection(entry.remotePath))
    }
    val tileBg = if (rowUi.isSelected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    Surface(
        shape = RoundedCornerShape(GridTileRadius),
        color = tileBg,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .combinedClickable(onClick = onTileClick, onLongClick = onTileLongClick)
    ) {
        ExplorerGridTileContent(
            rowUi = rowUi,
            isSelectionMode = isSelectionMode,
            onToggleSelection = {
                haptics.tick()
                onAction(FileRecoveryAction.ToggleExplorerSelection(entry.remotePath))
            },
            onPreview = onTapPreview
        )
    }
}

@Composable
private fun ExplorerGridTileContent(
    rowUi: ExplorerEntryUi,
    isSelectionMode: Boolean,
    onToggleSelection: () -> Unit,
    onPreview: (() -> Unit)?
) {
    val entry = rowUi.entry
    Column(
        modifier = Modifier.fillMaxWidth().padding(Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
    ) {
        ExplorerGridTileHeader(
            entryName = entry.name,
            isSelected = rowUi.isSelected,
            isSelectionMode = isSelectionMode,
            onToggleSelection = onToggleSelection,
            onPreview = onPreview
        )
        ExplorerGridCenterVisual(rowUi = rowUi)
        Text(
            text = entry.name,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = formatExplorerGridMeta(rowUi),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ExplorerGridTileHeader(
    entryName: String,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onToggleSelection: () -> Unit,
    onPreview: (() -> Unit)?
) {
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = GridPreviewBtnSize),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isSelectionMode) {
            Box(
                modifier = Modifier
                    .clickable(onClick = onToggleSelection)
                    .semantics {
                        role = Role.Checkbox
                        contentDescription = entryName
                    },
                contentAlignment = Alignment.Center
            ) {
                SelectionCheckBadge(selected = isSelected, onDarkMedia = false)
            }
        } else {
            Spacer(modifier = Modifier.size(1.dp))
        }
        if (onPreview != null && !isSelectionMode) {
            Surface(
                onClick = onPreview,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(GridPreviewBtnSize)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_visibility),
                        contentDescription = stringResource(
                            R.string.file_recovery_preview_cd,
                            entryName
                        ),
                        modifier = Modifier.size(GridPreviewIconSize)
                    )
                }
            }
        }
    }
}

@Composable
private fun ExplorerGridCenterVisual(rowUi: ExplorerEntryUi) {
    val entry = rowUi.entry
    if (entry.isDirectory) {
        Box(
            modifier = Modifier.size(GridVisualSize),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_folder),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(GridFolderIconSize)
            )
        }
    } else {
        ExplorerEntryLeadingVisual(
            isDirectory = false,
            thumbnail = rowUi.thumbnail,
            thumbSize = GridVisualSize,
            iconSize = GridFileIconSize
        )
    }
}

@Composable
private fun formatExplorerGridMeta(rowUi: ExplorerEntryUi): String {
    val entry = rowUi.entry
    if (!entry.isDirectory) return formatByteSize(entry.sizeBytes)
    val count = rowUi.calculatedItemCount
    val sizeBytes = rowUi.calculatedSizeBytes
    return when {
        rowUi.isCalculatingSize ->
            stringResource(R.string.file_recovery_explorer_calculating)

        sizeBytes != null -> formatByteSize(sizeBytes)

        count != null -> stringResource(
            R.string.file_recovery_explorer_dir_meta_items,
            NumberFormat.getIntegerInstance().format(count),
            formatByteSize(0L)
        )

        else -> stringResource(R.string.file_recovery_explorer_size_unavailable)
    }
}

internal fun handleExplorerEntryClick(
    entry: ExplorerEntry,
    mediaItem: RecoverableFileItem?,
    isSelectionMode: Boolean,
    haptics: VeloCastHaptics,
    onAction: (FileRecoveryAction) -> Unit
) {
    when {
        isSelectionMode -> {
            haptics.tick()
            onAction(FileRecoveryAction.ToggleExplorerSelection(entry.remotePath))
        }

        entry.isDirectory -> onAction(FileRecoveryAction.OpenExplorerDir(entry.remotePath))

        mediaItem != null -> {
            haptics.tick()
            onAction(FileRecoveryAction.OpenLightbox(mediaItem))
        }

        else -> {
            haptics.tick()
            onAction(FileRecoveryAction.ToggleExplorerSelection(entry.remotePath))
        }
    }
}

@Composable
internal fun ExplorerRowTrailingSlot(
    entryName: String,
    isDirectory: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    chevronSize: Dp,
    previewIconSize: Dp,
    onPreview: (() -> Unit)?
) {
    val reduceMotion = VeloCastTheme.motion.reduceMotion
    val durationMs = VeloCastTheme.motion.shortDurationMs
    AnimatedContent(
        targetState = isSelectionMode,
        transitionSpec = {
            if (reduceMotion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val enter = fadeIn(tween(durationMs)) +
                    scaleIn(tween(durationMs), initialScale = TRAILING_SCALE_FROM)
                val exit = fadeOut(tween(durationMs)) +
                    scaleOut(tween(durationMs), targetScale = TRAILING_SCALE_FROM)
                enter togetherWith exit
            }
        },
        label = "explorerTrailingSlot"
    ) { selecting ->
        when {
            selecting -> Box(
                modifier = Modifier
                    .defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
                    .semantics {
                        role = Role.Checkbox
                        contentDescription = entryName
                    },
                contentAlignment = Alignment.Center
            ) {
                SelectionCheckBadge(selected = isSelected, onDarkMedia = false)
            }

            isDirectory -> Box(
                modifier = Modifier.defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_chevron_right),
                    null,
                    Modifier.size(chevronSize),
                    MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            onPreview != null -> {
                val previewCd = stringResource(R.string.file_recovery_preview_cd, entryName)
                IconButton(onClick = onPreview) {
                    Icon(
                        painterResource(R.drawable.ic_visibility),
                        previewCd,
                        Modifier.size(previewIconSize),
                        MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            else -> Box(
                modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
            )
        }
    }
}

@Composable
internal fun ExplorerEmptyNotice() {
    Text(
        text = stringResource(R.string.file_recovery_explorer_empty),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = Spacing.md)
    )
}

@Composable
internal fun ExplorerViewToggleButton(isGrid: Boolean, onClick: () -> Unit) {
    TouchTargetPillBox(
        contentDescriptionText = stringResource(
            if (isGrid) {
                R.string.file_recovery_view_list
            } else {
                R.string.file_recovery_view_grid
            }
        ),
        onClick = onClick
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(ToggleChipSize)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(
                        if (isGrid) {
                            R.drawable.ic_view_list
                        } else {
                            R.drawable.ic_view_grid
                        }
                    ),
                    contentDescription = null,
                    modifier = Modifier.size(ToggleIconSize)
                )
            }
        }
    }
}
