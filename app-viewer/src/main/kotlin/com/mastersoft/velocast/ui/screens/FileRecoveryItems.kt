package com.mastersoft.velocast.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.viewmodel.FileItemTransferStatus
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.RecoverableItemUi
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.RecoveryDateGroup
import com.mastersoft.velocast.ui.viewmodel.RecoveryDateSectionUi
import com.mastersoft.velocast.ui.viewmodel.ThumbnailBytes
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import com.mastersoft.velocast.ui.viewmodel.formatDurationSeconds
import com.mastersoft.velocast.ui.viewmodel.formatShortTimestamp
import java.util.Locale

private const val GRID_COLUMNS = 3
private const val SELECTED_THUMB_SCALE = 0.90f
private const val UNSELECTED_BADGE_ALPHA = 0.35f
private val GridSpacing = 4.dp
private val ListThumbSize = 48.dp
private val PlaceholderIconSize = 24.dp
private val StatusIconSize = 14.dp
private val CheckBadgeSize = 20.dp
private val CheckGlyphSize = 12.dp
private val PlayBadgeIconSize = 10.dp
private val SelectedBorderWidth = 2.dp
private val UnselectedBadgeBorder = 1.5.dp
private val BottomFabClearance = 88.dp

@Composable
internal fun RecoveryDateGroupedGrid(
    sections: List<RecoveryDateSectionUi>,
    onToggleSelection: (String) -> Unit,
    onToggleGroupSelection: (RecoveryDateGroup) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(GRID_COLUMNS),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.sm,
            end = Spacing.sm,
            top = Spacing.xs,
            bottom = BottomFabClearance
        ),
        horizontalArrangement = Arrangement.spacedBy(GridSpacing),
        verticalArrangement = Arrangement.spacedBy(GridSpacing)
    ) {
        sections.forEach { section ->
            item(
                key = "header_${section.group.name}",
                span = { GridItemSpan(GRID_COLUMNS) }
            ) {
                DateGroupHeaderRow(
                    section = section,
                    onToggleGroup = { onToggleGroupSelection(section.group) }
                )
            }
            items(items = section.items, key = { it.item.remotePath }) { itemUi ->
                LaunchedEffect(itemUi.item.remotePath) {
                    onThumbnailRequested(itemUi.item.remotePath)
                }
                RecoveryGridTile(
                    itemUi = itemUi,
                    onClick = { onToggleSelection(itemUi.item.remotePath) }
                )
            }
        }
    }
}

@Composable
internal fun RecoveryDateGroupedList(
    sections: List<RecoveryDateSectionUi>,
    onToggleSelection: (String) -> Unit,
    onToggleGroupSelection: (RecoveryDateGroup) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = BottomFabClearance
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        sections.forEach { section ->
            item(key = "header_${section.group.name}") {
                DateGroupHeaderRow(
                    section = section,
                    onToggleGroup = { onToggleGroupSelection(section.group) }
                )
            }
            items(items = section.items, key = { it.item.remotePath }) { itemUi ->
                LaunchedEffect(itemUi.item.remotePath) {
                    onThumbnailRequested(itemUi.item.remotePath)
                }
                RecoveryListRow(
                    itemUi = itemUi,
                    onClick = { onToggleSelection(itemUi.item.remotePath) }
                )
            }
        }
    }
}

@Composable
private fun DateGroupHeaderRow(section: RecoveryDateSectionUi, onToggleGroup: () -> Unit) {
    val groupLabelRes = when (section.group) {
        RecoveryDateGroup.TODAY -> R.string.file_recovery_group_today
        RecoveryDateGroup.YESTERDAY -> R.string.file_recovery_group_yesterday
        RecoveryDateGroup.EARLIER -> R.string.file_recovery_group_earlier
    }
    val actionLabelRes = if (section.allSelectedInGroup) {
        R.string.file_recovery_group_clear
    } else {
        R.string.file_recovery_group_select
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.xxs, vertical = Spacing.xxs),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(groupLabelRes),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(actionLabelRes),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(onClick = onToggleGroup)
                .padding(horizontal = Spacing.xs, vertical = Spacing.xxs)
        )
    }
}

@Composable
private fun RecoveryGridTile(itemUi: RecoverableItemUi, onClick: () -> Unit) {
    val item = itemUi.item
    val thumbScale by animateFloatAsState(
        targetValue = if (itemUi.isSelected) SELECTED_THUMB_SCALE else 1f,
        label = "thumbScale"
    )
    val selectedBorder = if (itemUi.isSelected) {
        Modifier.border(
            SelectedBorderWidth,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.shapes.medium
        )
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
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
                .clip(MaterialTheme.shapes.medium)
                .then(selectedBorder)
        ) {
            RecoveryThumbnailOrPlaceholder(item, itemUi.thumbnail, true, Modifier.fillMaxSize())
            if (item.mediaKind == RecoverableMediaKind.VIDEO) {
                VideoDurationBadge(
                    item.durationSeconds,
                    Modifier.align(Alignment.BottomEnd).padding(Spacing.xxs)
                )
            }
        }
        GridCheckBadge(
            itemUi.isSelected,
            Modifier.align(Alignment.TopStart).padding(Spacing.xs)
        )
        ItemStatusBadge(
            itemUi.transferStatus,
            Modifier.align(Alignment.TopEnd).padding(Spacing.xs)
        )
    }
}

@Composable
private fun GridCheckBadge(selected: Boolean, modifier: Modifier = Modifier) {
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        Color.Black.copy(alpha = UNSELECTED_BADGE_ALPHA)
    }
    val borderMod = if (selected) {
        Modifier
    } else {
        Modifier.border(width = UnselectedBadgeBorder, color = Color.White, shape = CircleShape)
    }
    Box(
        modifier = modifier
            .size(CheckBadgeSize)
            .clip(CircleShape)
            .background(bgColor)
            .then(borderMod),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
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
private fun VideoDurationBadge(durationSeconds: Long?, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraSmall,
        color = VeloCastTheme.colors.hudScrim,
        contentColor = VeloCastTheme.colors.onHudScrim
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.xxs, vertical = 2.dp),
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
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun RecoveryListRow(itemUi: RecoverableItemUi, onClick: () -> Unit) {
    val item = itemUi.item
    val metaText = formatListMeta(item)
    val rowBg = if (itemUi.isSelected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = rowBg,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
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
            Box(modifier = Modifier.size(ListThumbSize).clip(MaterialTheme.shapes.medium)) {
                RecoveryThumbnailOrPlaceholder(
                    item,
                    itemUi.thumbnail,
                    false,
                    Modifier.fillMaxSize()
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            ItemStatusBadge(status = itemUi.transferStatus)
            GridCheckBadge(selected = itemUi.isSelected)
        }
    }
}

@Composable
private fun formatListMeta(item: RecoverableFileItem): String {
    val folder = item.parentFolder.ifBlank { item.relativePath.substringBeforeLast('/', "") }
        .ifBlank { "/" }
    val timestamp = formatShortTimestamp(item.modifiedEpochSeconds)
    return if (timestamp.isNotEmpty()) {
        stringResource(
            R.string.file_recovery_item_meta_with_time,
            folder,
            formatByteSize(item.sizeBytes),
            timestamp
        )
    } else {
        stringResource(R.string.file_recovery_item_meta, folder, formatByteSize(item.sizeBytes))
    }
}

@Composable
private fun RecoveryThumbnailOrPlaceholder(
    item: RecoverableFileItem,
    thumbnail: ThumbnailBytes?,
    isGrid: Boolean,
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
        val ext = item.name.substringAfterLast('.', "").uppercase(Locale.ROOT).take(4)
        val isDoc = item.mediaKind == RecoverableMediaKind.DOCUMENT ||
            item.mediaKind == RecoverableMediaKind.OTHER
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            if (isDoc && ext.isNotEmpty()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
                    modifier = Modifier.padding(horizontal = Spacing.xs)
                ) {
                    Text(
                        text = ext,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    if (isGrid) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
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
}

@Composable
private fun rememberDecodedBitmap(thumbnail: ThumbnailBytes?): ImageBitmap? = remember(thumbnail) {
    if (thumbnail == null || thumbnail.bytes.isEmpty()) {
        null
    } else {
        runCatching {
            BitmapFactory.decodeByteArray(thumbnail.bytes, 0, thumbnail.bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
}

@Composable
private fun ItemStatusBadge(status: FileItemTransferStatus, modifier: Modifier = Modifier) {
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
        is FileItemTransferStatus.Completed ->
            stringResource(R.string.file_recovery_badge_verified)

        is FileItemTransferStatus.PausedPartial ->
            stringResource(R.string.file_recovery_badge_partial)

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
            modifier = Modifier
                .padding(Spacing.xxs)
                .size(StatusIconSize)
        )
    }
}
