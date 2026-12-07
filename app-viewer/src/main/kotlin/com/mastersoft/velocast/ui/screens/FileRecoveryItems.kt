package com.mastersoft.velocast.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.viewmodel.FileItemTransferStatus
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.RecoverableItemUi
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.ThumbnailBytes
import com.mastersoft.velocast.ui.viewmodel.formatByteSize

private val GridMinCellSize = 112.dp
private val ListThumbSize = 48.dp
private val PlaceholderIconSize = 24.dp
private val StatusIconSize = 16.dp
private val SelectedBorderWidth = 2.dp

@Composable
internal fun RecoveryFilesGrid(
    items: List<RecoverableItemUi>,
    onToggleSelection: (String) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = GridMinCellSize),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        items(items = items, key = { it.item.remotePath }) { itemUi ->
            LaunchedEffect(itemUi.item.remotePath) {
                onThumbnailRequested(itemUi.item.remotePath)
            }
            RecoveryGridCard(
                itemUi = itemUi,
                onClick = { onToggleSelection(itemUi.item.remotePath) }
            )
        }
    }
}

@Composable
internal fun RecoveryFilesList(
    items: List<RecoverableItemUi>,
    onToggleSelection: (String) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        items(items = items, key = { it.item.remotePath }) { itemUi ->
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

@Composable
private fun RecoveryGridCard(itemUi: RecoverableItemUi, onClick: () -> Unit) {
    val item = itemUi.item
    val selectedBorder = if (itemUi.isSelected) {
        Modifier.border(
            width = SelectedBorderWidth,
            color = MaterialTheme.colorScheme.primary,
            shape = MaterialTheme.shapes.small
        )
    } else {
        Modifier
    }
    val itemDescription = "${item.name}, ${formatByteSize(item.sizeBytes)}"

    ElevatedCard(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .then(selectedBorder)
            .semantics {
                role = Role.Checkbox
                contentDescription = itemDescription
            }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            RecoveryThumbnailOrPlaceholder(
                mediaKind = item.mediaKind,
                thumbnail = itemUi.thumbnail,
                modifier = Modifier.fillMaxSize()
            )
            Checkbox(
                checked = itemUi.isSelected,
                onCheckedChange = null,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(Spacing.xxs)
            )
            ItemStatusBadge(
                status = itemUi.transferStatus,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(Spacing.xxs)
            )
            RecoveryGridCaptionOverlay(
                name = item.name,
                sizeBytes = item.sizeBytes,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}

@Composable
private fun RecoveryGridCaptionOverlay(
    name: String,
    sizeBytes: Long,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(VeloCastTheme.colors.hudScrim)
            .padding(horizontal = Spacing.xs, vertical = Spacing.xxs)
    ) {
        Column {
            Text(
                text = name,
                style = MaterialTheme.typography.labelMedium,
                color = VeloCastTheme.colors.onHudScrim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = formatByteSize(sizeBytes),
                style = MaterialTheme.typography.labelMedium,
                color = VeloCastTheme.colors.onHudScrim,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RecoveryListRow(itemUi: RecoverableItemUi, onClick: () -> Unit) {
    val item = itemUi.item
    val folder = item.parentFolder.ifBlank { item.relativePath.substringBeforeLast('/', "") }
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = if (itemUi.isSelected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .semantics { role = Role.Checkbox }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Checkbox(checked = itemUi.isSelected, onCheckedChange = null)
            Surface(
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.size(ListThumbSize)
            ) {
                RecoveryThumbnailOrPlaceholder(
                    mediaKind = item.mediaKind,
                    thumbnail = itemUi.thumbnail,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(
                        R.string.file_recovery_item_meta,
                        folder.ifBlank { "/" },
                        formatByteSize(item.sizeBytes)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            ItemStatusBadge(status = itemUi.transferStatus)
        }
    }
}

@Composable
private fun RecoveryThumbnailOrPlaceholder(
    mediaKind: RecoverableMediaKind,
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
        val iconRes = when (mediaKind) {
            RecoverableMediaKind.IMAGE -> VeloCastIcons.Screenshot
            RecoverableMediaKind.VIDEO -> VeloCastIcons.PhoneRescue
            RecoverableMediaKind.DOCUMENT -> VeloCastIcons.Copy
            RecoverableMediaKind.OTHER -> VeloCastIcons.Optional
        }
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(PlaceholderIconSize)
            )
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
        shape = MaterialTheme.shapes.small,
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

@Composable
internal fun PausedTransferCard(completedFiles: Int, totalFiles: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer
    ) {
        Text(
            text = stringResource(
                R.string.file_recovery_paused_summary,
                completedFiles,
                totalFiles
            ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(Spacing.md)
        )
    }
}

@Composable
internal fun SelectionActionButtons(
    allSelected: Boolean,
    nextMode: RecoveryViewMode,
    onAction: (FileRecoveryAction) -> Unit
) {
    TextButton(
        onClick = {
            onAction(
                if (allSelected) FileRecoveryAction.ClearSelection else FileRecoveryAction.SelectAll
            )
        },
        modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
    ) {
        Text(
            text = stringResource(
                if (allSelected) {
                    R.string.file_recovery_clear_selection
                } else {
                    R.string.file_recovery_select_all
                }
            )
        )
    }
    OutlinedButton(
        onClick = { onAction(FileRecoveryAction.SetViewMode(nextMode)) },
        modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
    ) {
        Text(
            text = stringResource(
                if (nextMode == RecoveryViewMode.LIST) {
                    R.string.file_recovery_view_list
                } else {
                    R.string.file_recovery_view_grid
                }
            )
        )
    }
}

@Composable
internal fun CompletedTransferCard(completedFiles: Int, verifiedFiles: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.successContainer,
        contentColor = VeloCastTheme.colors.onSuccessContainer
    ) {
        Text(
            text = stringResource(
                R.string.file_recovery_completed_summary,
                completedFiles,
                verifiedFiles
            ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(Spacing.md)
        )
    }
}
