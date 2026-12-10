package com.mastersoft.velocast.ui.screens

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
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
import com.mastersoft.velocast.ui.viewmodel.FileItemTransferStatus
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.MediaFolderUi
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.ThumbnailBytes
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ALBUM_GRID_COLUMNS = 2
private const val ALBUM_COVER_RATIO = 4f / 3f
private const val UNSELECTED_BADGE_ALPHA = 0.35f
private const val SELECTED_CARD_SCALE = 0.98f
private const val TONE_BUCKET_COUNT = 4

private val AlbumCardRadius = 20.dp
private val AlbumListRadius = 20.dp
private val AlbumCoverRadius = 16.dp
private val AlbumListThumbSize = 56.dp
private val CheckBadgeSize = 24.dp
private val CheckGlyphSize = 14.dp
private val PlaceholderIconSize = 24.dp
private val StatusIconSize = 14.dp
private val UnselectedBadgeBorder = 1.5.dp
private val BottomDockClearance = 96.dp

@Composable
internal fun RecoveryMediaAlbumsContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    listState: LazyListState = rememberLazyListState()
) {
    if (state.viewMode == RecoveryViewMode.GRID) {
        AlbumsGridView(state, onAction, onThumbnailRequested, gridState, modifier)
    } else {
        AlbumsListView(state, onAction, onThumbnailRequested, listState, modifier)
    }
}

@Composable
private fun AlbumsGridView(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    gridState: LazyGridState,
    modifier: Modifier = Modifier
) {
    val allSelected = state.mediaFolders.isNotEmpty() && state.mediaFolders.all { it.isSelected }
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(ALBUM_GRID_COLUMNS),
        modifier = modifier.fillMaxSize().scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = BottomDockClearance + bottomOverlayPadding
        ),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        item(span = { GridItemSpan(ALBUM_GRID_COLUMNS) }) {
            RecoveryHeroSummaryCard(
                folderCount = state.mediaFolders.size,
                totalItemCount = state.totalMediaItemCount,
                totalBytes = state.totalMediaBytes,
                allSelected = allSelected,
                onToggleSelectAll = { onAction(FileRecoveryAction.ToggleSelectAllFolders) }
            )
        }
        item(span = { GridItemSpan(ALBUM_GRID_COLUMNS) }) {
            RecoveryControlsRow(
                title = stringResource(R.string.file_recovery_folders_heading),
                sortField = state.sortField,
                sortAscending = state.sortAscending,
                viewMode = state.viewMode,
                onOpenSort = { onAction(FileRecoveryAction.OpenSortSheet) },
                onToggleViewMode = {
                    onAction(FileRecoveryAction.SetViewMode(RecoveryViewMode.LIST))
                }
            )
        }
        itemsIndexed(
            items = state.mediaFolders,
            key = { _, folder -> folder.summary.remotePath }
        ) { index, folder ->
            LaunchedEffect(folder.summary.coverItem.remotePath) {
                onThumbnailRequested(folder.summary.coverItem.remotePath)
            }
            val haptics = rememberVeloCastHaptics()
            AlbumGridCard(
                folder = folder,
                toneIndex = index,
                onOpenAlbum = { onAction(FileRecoveryAction.OpenAlbum(folder.summary.remotePath)) },
                onToggleSelect = {
                    haptics.tick()
                    onAction(FileRecoveryAction.ToggleFolderSelection(folder.summary.remotePath))
                }
            )
        }
    }
}

@Composable
private fun AlbumsListView(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    listState: LazyListState,
    modifier: Modifier = Modifier
) {
    val allSelected = state.mediaFolders.isNotEmpty() && state.mediaFolders.all { it.isSelected }
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = BottomDockClearance + bottomOverlayPadding
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        item {
            RecoveryHeroSummaryCard(
                folderCount = state.mediaFolders.size,
                totalItemCount = state.totalMediaItemCount,
                totalBytes = state.totalMediaBytes,
                allSelected = allSelected,
                onToggleSelectAll = { onAction(FileRecoveryAction.ToggleSelectAllFolders) },
                modifier = Modifier.padding(bottom = Spacing.xxs)
            )
        }
        item {
            RecoveryControlsRow(
                title = stringResource(R.string.file_recovery_folders_heading),
                sortField = state.sortField,
                sortAscending = state.sortAscending,
                viewMode = state.viewMode,
                onOpenSort = { onAction(FileRecoveryAction.OpenSortSheet) },
                onToggleViewMode = {
                    onAction(FileRecoveryAction.SetViewMode(RecoveryViewMode.GRID))
                },
                modifier = Modifier.padding(bottom = Spacing.xxs)
            )
        }
        itemsIndexed(
            items = state.mediaFolders,
            key = { _, folder -> folder.summary.remotePath }
        ) { index, folder ->
            LaunchedEffect(folder.summary.coverItem.remotePath) {
                onThumbnailRequested(folder.summary.coverItem.remotePath)
            }
            val haptics = rememberVeloCastHaptics()
            AlbumListRow(
                folder = folder,
                toneIndex = index,
                onOpenAlbum = { onAction(FileRecoveryAction.OpenAlbum(folder.summary.remotePath)) },
                onToggleSelect = {
                    haptics.tick()
                    onAction(FileRecoveryAction.ToggleFolderSelection(folder.summary.remotePath))
                }
            )
        }
    }
}

@Composable
private fun AlbumGridCard(
    folder: MediaFolderUi,
    toneIndex: Int,
    onOpenAlbum: () -> Unit,
    onToggleSelect: () -> Unit
) {
    val (targetBg, targetFg) = resolveHarmonizedTone(folder.isSelected, toneIndex)
    val reduceMotion = VeloCastTheme.motion.reduceMotion
    val animSpec = if (reduceMotion) snap<Color>() else tween(VeloCastTheme.motion.shortDurationMs)
    val bgColor by animateColorAsState(targetBg, animSpec, label = "albumCardBg")
    val fgColor by animateColorAsState(targetFg, animSpec, label = "albumCardFg")
    val scale by animateFloatAsState(
        targetValue = if (folder.isSelected) SELECTED_CARD_SCALE else 1f,
        animationSpec = if (reduceMotion) snap() else tween(VeloCastTheme.motion.shortDurationMs),
        label = "albumCardScale"
    )
    Surface(
        shape = RoundedCornerShape(AlbumCardRadius),
        color = bgColor,
        contentColor = fgColor,
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            AlbumCoverBox(folder, onOpenAlbum, onToggleSelect)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenAlbum)
                    .padding(horizontal = Spacing.xxs, vertical = 2.dp)
            ) {
                Text(
                    text = folder.summary.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(
                        R.string.file_recovery_folder_meta_grid,
                        formatByteSize(folder.summary.totalBytes)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = fgColor.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AlbumCoverBox(
    folder: MediaFolderUi,
    onOpenAlbum: () -> Unit,
    onToggleSelect: () -> Unit
) {
    val numFmt = NumberFormat.getIntegerInstance()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ALBUM_COVER_RATIO)
            .clip(RoundedCornerShape(AlbumCoverRadius))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onOpenAlbum)
    ) {
        MediaThumbnailOrPlaceholder(
            item = folder.summary.coverItem,
            thumbnail = folder.coverThumbnail,
            modifier = Modifier.fillMaxSize()
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            modifier = Modifier.align(Alignment.BottomStart).padding(Spacing.xs)
        ) {
            Text(
                text = numFmt.format(folder.summary.itemCount),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                ),
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = Spacing.xs, vertical = 2.dp)
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(Spacing.minTouchTarget)
                .clickable(onClick = onToggleSelect)
                .padding(Spacing.xs)
                .semantics {
                    role = Role.Checkbox
                    contentDescription = folder.summary.name
                },
            contentAlignment = Alignment.TopEnd
        ) {
            SelectionCheckBadge(selected = folder.isSelected, onDarkMedia = true)
        }
    }
}

@Composable
private fun AlbumListRow(
    folder: MediaFolderUi,
    toneIndex: Int,
    onOpenAlbum: () -> Unit,
    onToggleSelect: () -> Unit
) {
    val numFmt = NumberFormat.getIntegerInstance()
    val (bgColor, fgColor) = resolveHarmonizedTone(folder.isSelected, toneIndex)
    val meta = stringResource(
        R.string.file_recovery_folder_meta_list,
        numFmt.format(folder.summary.itemCount),
        formatByteSize(folder.summary.totalBytes),
        folder.summary.remotePath.removePrefix("/sdcard/")
    )
    Surface(
        shape = RoundedCornerShape(AlbumListRadius),
        color = bgColor,
        contentColor = fgColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenAlbum).padding(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Box(
                modifier = Modifier.size(AlbumListThumbSize).clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                MediaThumbnailOrPlaceholder(
                    folder.summary.coverItem,
                    folder.coverThumbnail,
                    Modifier.fillMaxSize()
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.summary.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = fgColor.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TouchTargetPillBox(folder.summary.name, onToggleSelect, role = Role.Checkbox) {
                SelectionCheckBadge(selected = folder.isSelected, onDarkMedia = false)
            }
        }
    }
}

@Composable
internal fun SelectionCheckBadge(selected: Boolean, onDarkMedia: Boolean) {
    val reduceMotion = VeloCastTheme.motion.reduceMotion
    val durationMs = VeloCastTheme.motion.shortDurationMs
    val targetBg = when {
        selected -> MaterialTheme.colorScheme.primary
        onDarkMedia -> Color.Black.copy(alpha = UNSELECTED_BADGE_ALPHA)
        else -> Color.Transparent
    }
    val bgColor by animateColorAsState(
        targetValue = targetBg,
        animationSpec = if (reduceMotion) snap() else tween(durationMs),
        label = "checkBadgeBg"
    )
    val borderMod = when {
        selected -> Modifier

        onDarkMedia -> Modifier.border(UnselectedBadgeBorder, Color.White, CircleShape)

        else -> Modifier.border(
            UnselectedBadgeBorder,
            MaterialTheme.colorScheme.outline,
            CircleShape
        )
    }
    Box(
        modifier = Modifier
            .size(CheckBadgeSize)
            .clip(CircleShape)
            .background(bgColor)
            .then(borderMod),
        contentAlignment = Alignment.Center
    ) {
        AnimatedVisibility(
            visible = selected,
            enter = if (reduceMotion) {
                EnterTransition.None
            } else {
                scaleIn(tween(durationMs)) + fadeIn(tween(durationMs))
            },
            exit = if (reduceMotion) {
                ExitTransition.None
            } else {
                scaleOut(tween(durationMs)) + fadeOut(tween(durationMs))
            }
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(CheckGlyphSize)
            )
        }
    }
}

@Composable
internal fun MediaThumbnailOrPlaceholder(
    item: RecoverableFileItem,
    thumbnail: ThumbnailBytes?,
    modifier: Modifier = Modifier
) {
    val bitmap = rememberDecodedBitmap(thumbnail)
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            val iconRes = when (item.mediaKind) {
                RecoverableMediaKind.IMAGE -> VeloCastIcons.Screenshot
                RecoverableMediaKind.VIDEO -> R.drawable.ic_play_arrow
                else -> VeloCastIcons.Copy
            }
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(PlaceholderIconSize)
            )
        }
    }
}

private const val THUMBNAIL_CACHE_MAX_ENTRIES = 64
private val decodedThumbnailCache =
    LruCache<ThumbnailBytes, ImageBitmap>(THUMBNAIL_CACHE_MAX_ENTRIES)

@Composable
internal fun rememberDecodedBitmap(thumbnail: ThumbnailBytes?): ImageBitmap? {
    if (thumbnail == null || thumbnail.bytes.isEmpty()) return null
    val cached = remember(thumbnail) { decodedThumbnailCache.get(thumbnail) }
    val decoded by produceState<ImageBitmap?>(initialValue = cached, key1 = thumbnail) {
        val hit = decodedThumbnailCache.get(thumbnail)
        if (hit != null) {
            value = hit
        } else {
            val bitmap = withContext(Dispatchers.Default) {
                runCatching {
                    BitmapFactory.decodeByteArray(thumbnail.bytes, 0, thumbnail.bytes.size)
                        ?.asImageBitmap()
                }.getOrNull()
            }
            if (bitmap != null) {
                decodedThumbnailCache.put(thumbnail, bitmap)
            }
            value = bitmap
        }
    }
    return decoded
}

@Composable
internal fun ItemStatusBadge(status: FileItemTransferStatus, modifier: Modifier = Modifier) {
    val spec = when (status) {
        FileItemTransferStatus.Idle -> null

        is FileItemTransferStatus.InProgress -> Triple(
            VeloCastIcons.Sync,
            VeloCastTheme.colors.infoContainer,
            VeloCastTheme.colors.onInfoContainer
        )

        is FileItemTransferStatus.PausedPartial -> Triple(
            VeloCastIcons.Warning,
            VeloCastTheme.colors.warningContainer,
            VeloCastTheme.colors.onWarningContainer
        )

        is FileItemTransferStatus.Completed -> Triple(
            VeloCastIcons.CheckCircle,
            VeloCastTheme.colors.successContainer,
            VeloCastTheme.colors.onSuccessContainer
        )

        FileItemTransferStatus.Failed -> Triple(
            VeloCastIcons.Error,
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
    } ?: return

    val statusText = when (status) {
        is FileItemTransferStatus.Completed -> stringResource(R.string.file_recovery_badge_verified)

        is FileItemTransferStatus.PausedPartial -> stringResource(
            R.string.file_recovery_badge_partial
        )

        FileItemTransferStatus.Failed -> stringResource(R.string.file_recovery_badge_failed)

        else -> ""
    }

    Surface(
        modifier = modifier.semantics {
            if (statusText.isNotEmpty()) stateDescription = statusText
        },
        shape = CircleShape,
        color = spec.second,
        contentColor = spec.third
    ) {
        Icon(
            painter = painterResource(spec.first),
            contentDescription = null,
            modifier = Modifier.padding(Spacing.xxs).size(StatusIconSize)
        )
    }
}

@Composable
private fun resolveHarmonizedTone(selected: Boolean, index: Int): Pair<Color, Color> {
    if (!selected) {
        return MaterialTheme.colorScheme.surfaceContainerLow to
            MaterialTheme.colorScheme.onSurface
    }
    return when (index % TONE_BUCKET_COUNT) {
        0 ->
            MaterialTheme.colorScheme.primaryContainer to
                MaterialTheme.colorScheme.onPrimaryContainer

        1 ->
            MaterialTheme.colorScheme.secondaryContainer to
                MaterialTheme.colorScheme.onSecondaryContainer

        2 ->
            MaterialTheme.colorScheme.tertiaryContainer to
                MaterialTheme.colorScheme.onTertiaryContainer

        else ->
            MaterialTheme.colorScheme.surfaceContainerHigh to
                MaterialTheme.colorScheme.onSurface
    }
}
