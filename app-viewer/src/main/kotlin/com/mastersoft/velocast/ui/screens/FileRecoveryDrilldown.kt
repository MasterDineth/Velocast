package com.mastersoft.velocast.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoverableItemUi
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import com.mastersoft.velocast.ui.viewmodel.formatDurationSeconds
import com.mastersoft.velocast.ui.viewmodel.formatShortTimestamp
import java.text.NumberFormat

private const val MEDIA_GRID_COLUMNS = 3
private const val SELECTED_THUMB_SCALE = 0.88f
private const val SCRIM_PILL_ALPHA = 0.55f

private val TopButtonSize = 40.dp
private val BackIconSize = 20.dp
private val LayoutIconSize = 18.dp
private val GridSpacing = 6.dp
private val ListThumbSize = 48.dp
private val PreviewBtnSize = 26.dp
private val PreviewIconSize = 14.dp
private val PlayBadgeIconSize = 10.dp
private val ListPreviewIconSize = 20.dp
private val BottomDockClearance = 96.dp

@Composable
internal fun RecoveryAlbumDrilldownContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val allSelected = state.albumItems.isNotEmpty() && state.albumItems.all { it.isSelected }
    Column(modifier = modifier.fillMaxSize()) {
        DrilldownHeaderBar(state = state, onAction = onAction)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.file_recovery_drilldown_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val haptics = rememberVeloCastHaptics()
            TextButton(
                onClick = {
                    haptics.tick()
                    onAction(
                        if (allSelected) {
                            FileRecoveryAction.DiscardPhotoSelection
                        } else {
                            FileRecoveryAction.SelectAllPhotos
                        }
                    )
                }
            ) {
                Text(
                    text = stringResource(
                        if (allSelected) {
                            R.string.file_recovery_deselect_all
                        } else {
                            R.string.file_recovery_select_all
                        }
                    ),
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (state.viewMode == RecoveryViewMode.GRID) {
            DrilldownGrid(
                items = state.albumItems,
                onAction = onAction,
                onThumbnailRequested = onThumbnailRequested,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        } else {
            DrilldownList(
                items = state.albumItems,
                onAction = onAction,
                onThumbnailRequested = onThumbnailRequested,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }
    }
}

@Composable
private fun DrilldownHeaderBar(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    val numFmt = NumberFormat.getIntegerInstance()
    val haptics = rememberVeloCastHaptics()
    val isGrid = state.viewMode == RecoveryViewMode.GRID
    val nextMode = if (isGrid) RecoveryViewMode.LIST else RecoveryViewMode.GRID
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        DrilldownCircleButton(
            iconRes = VeloCastIcons.ArrowBack,
            contentDesc = stringResource(R.string.file_recovery_back_cd),
            iconSize = BackIconSize,
            onClick = { onAction(FileRecoveryAction.CloseAlbum) }
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = state.openAlbumTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(
                    R.string.file_recovery_album_subtitle,
                    numFmt.format(state.openAlbumItemCount),
                    formatByteSize(state.openAlbumTotalBytes)
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SortPillButton(state.sortField, state.sortAscending) {
            haptics.tick()
            onAction(FileRecoveryAction.OpenSortSheet)
        }
        DrilldownCircleButton(
            iconRes = if (isGrid) R.drawable.ic_view_list else R.drawable.ic_view_grid,
            contentDesc = stringResource(
                if (isGrid) R.string.file_recovery_view_list else R.string.file_recovery_view_grid
            ),
            iconSize = LayoutIconSize,
            onClick = { onAction(FileRecoveryAction.SetViewMode(nextMode)) }
        )
    }
}

@Composable
private fun DrilldownCircleButton(
    iconRes: Int,
    contentDesc: String,
    iconSize: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    Surface(
        onClick = {
            haptics.tick()
            onClick()
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.size(TopButtonSize)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDesc,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
private fun DrilldownGrid(
    items: List<RecoverableItemUi>,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    LazyVerticalGrid(
        columns = GridCells.Fixed(MEDIA_GRID_COLUMNS),
        modifier = modifier.scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.sm,
            end = Spacing.sm,
            top = Spacing.xxs,
            bottom = BottomDockClearance + bottomOverlayPadding
        ),
        horizontalArrangement = Arrangement.spacedBy(GridSpacing),
        verticalArrangement = Arrangement.spacedBy(GridSpacing)
    ) {
        items(items = items, key = { it.item.remotePath }) { itemUi ->
            LaunchedEffect(itemUi.item.remotePath) {
                onThumbnailRequested(itemUi.item.remotePath)
            }
            MediaGridTile(
                itemUi = itemUi,
                onToggleSelect = {
                    haptics.tick()
                    onAction(FileRecoveryAction.TogglePhotoSelection(itemUi.item.remotePath))
                },
                onLongClickPreview = {
                    haptics.longPress()
                    onAction(FileRecoveryAction.OpenLightbox(itemUi.item))
                },
                onTapPreview = {
                    haptics.tick()
                    onAction(FileRecoveryAction.OpenLightbox(itemUi.item))
                }
            )
        }
    }
}

@Composable
private fun DrilldownList(
    items: List<RecoverableItemUi>,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    LazyColumn(
        modifier = modifier.scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xxs,
            bottom = BottomDockClearance + bottomOverlayPadding
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        items(items = items, key = { it.item.remotePath }) { itemUi ->
            LaunchedEffect(itemUi.item.remotePath) {
                onThumbnailRequested(itemUi.item.remotePath)
            }
            MediaListRow(
                itemUi = itemUi,
                onToggleSelect = {
                    haptics.tick()
                    onAction(FileRecoveryAction.TogglePhotoSelection(itemUi.item.remotePath))
                },
                onLongClickPreview = {
                    haptics.longPress()
                    onAction(FileRecoveryAction.OpenLightbox(itemUi.item))
                },
                onTapPreview = {
                    haptics.tick()
                    onAction(FileRecoveryAction.OpenLightbox(itemUi.item))
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaGridTile(
    itemUi: RecoverableItemUi,
    onToggleSelect: () -> Unit,
    onLongClickPreview: () -> Unit,
    onTapPreview: () -> Unit
) {
    val item = itemUi.item
    val animSpec = if (VeloCastTheme.motion.reduceMotion) {
        snap()
    } else {
        tween<Float>(VeloCastTheme.motion.shortDurationMs)
    }
    val thumbScale by animateFloatAsState(
        targetValue = if (itemUi.isSelected) SELECTED_THUMB_SCALE else 1f,
        animationSpec = animSpec,
        label = "thumbScale"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .combinedClickable(onClick = onToggleSelect, onLongClick = onLongClickPreview)
            .semantics {
                role = Role.Checkbox
                contentDescription = "${item.name}, ${formatByteSize(item.sizeBytes)}"
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = thumbScale
                    scaleY = thumbScale
                }
                .clip(MaterialTheme.shapes.large)
        ) {
            MediaThumbnailOrPlaceholder(item, itemUi.thumbnail, Modifier.fillMaxSize())
            if (item.mediaKind == RecoverableMediaKind.VIDEO) {
                VideoDurationBadge(
                    item.durationSeconds,
                    Modifier.align(Alignment.BottomStart).padding(Spacing.xxs)
                )
            }
        }
        Box(modifier = Modifier.align(Alignment.TopStart).padding(Spacing.xs)) {
            SelectionCheckBadge(selected = itemUi.isSelected, onDarkMedia = true)
        }
        MediaGridPreviewButton(item.name, onTapPreview, Modifier.align(Alignment.TopEnd))
        ItemStatusBadge(
            status = itemUi.transferStatus,
            modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.xs)
        )
    }
}

@Composable
private fun MediaGridPreviewButton(
    itemName: String,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onPreview,
        shape = CircleShape,
        color = Color.Black.copy(alpha = SCRIM_PILL_ALPHA),
        contentColor = Color.White,
        modifier = modifier.padding(Spacing.xs).size(PreviewBtnSize)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(R.drawable.ic_visibility),
                contentDescription = stringResource(R.string.file_recovery_preview_cd, itemName),
                modifier = Modifier.size(PreviewIconSize)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaListRow(
    itemUi: RecoverableItemUi,
    onToggleSelect: () -> Unit,
    onLongClickPreview: () -> Unit,
    onTapPreview: () -> Unit
) {
    val item = itemUi.item
    val rowBg = if (itemUi.isSelected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = rowBg,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .combinedClickable(onClick = onToggleSelect, onLongClick = onLongClickPreview)
            .semantics { role = Role.Checkbox }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = Spacing.sm,
                vertical = Spacing.xs
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            SelectionCheckBadge(selected = itemUi.isSelected, onDarkMedia = false)
            Box(
                modifier = Modifier.size(ListThumbSize).clip(MaterialTheme.shapes.medium)
                    .clickable(onClick = onTapPreview)
            ) { MediaThumbnailOrPlaceholder(item, itemUi.thumbnail, Modifier.fillMaxSize()) }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatMediaListMeta(item.modifiedEpochSeconds, item.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            ItemStatusBadge(status = itemUi.transferStatus)
            IconButton(onClick = onTapPreview) {
                Icon(
                    painter = painterResource(R.drawable.ic_visibility),
                    contentDescription = stringResource(
                        R.string.file_recovery_preview_cd,
                        item.name
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(ListPreviewIconSize)
                )
            }
        }
    }
}

@Composable
private fun formatMediaListMeta(modifiedEpochSeconds: Long, sizeBytes: Long): String {
    val dateLabel = formatShortTimestamp(modifiedEpochSeconds)
    return if (dateLabel.isNotEmpty()) {
        stringResource(
            R.string.file_recovery_item_meta_with_time,
            dateLabel,
            formatByteSize(sizeBytes)
        )
    } else {
        stringResource(R.string.file_recovery_item_meta, formatByteSize(sizeBytes))
    }
}

@Composable
private fun VideoDurationBadge(durationSeconds: Long?, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = Color.Black.copy(alpha = SCRIM_PILL_ALPHA),
        contentColor = Color.White
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.xs, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_play_arrow),
                contentDescription = if (durationSeconds == null) {
                    stringResource(R.string.file_recovery_video_badge)
                } else {
                    null
                },
                modifier = Modifier.size(PlayBadgeIconSize)
            )
            if (durationSeconds != null && durationSeconds > 0L) {
                Text(
                    text = formatDurationSeconds(durationSeconds),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
