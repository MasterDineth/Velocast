package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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
import com.mastersoft.velocast.ui.viewmodel.DeviceBackupStatusUi
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupKind
import com.mastersoft.velocast.ui.viewmodel.ExplorerEntryUi
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.explorerParentPath
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import com.mastersoft.velocast.ui.viewmodel.formatShortTimestamp
import java.text.NumberFormat

private val BentoRadius = 20.dp
private val BentoIconSize = 22.dp
private val EntryIconSize = 20.dp
private val EntryThumbSize = 36.dp
private val PreviewIconSize = 20.dp
private val ChevronSize = 18.dp
private val SelectAllChipHeight = 32.dp
private val BottomDockClearance = 96.dp
private const val SUBTITLE_ALPHA = 0.85f

@Composable
internal fun RecoveryAdvancedContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    gridState: LazyGridState = rememberLazyGridState()
) {
    val parentPath = explorerParentPath(state.explorerPath)
    val emptyDir = !state.isLoadingExplorer && state.hasLoadedExplorer &&
        state.explorerEntries.isEmpty()
    if (state.explorerViewMode == RecoveryViewMode.GRID) {
        RecoveryAdvancedGrid(
            state = state,
            parentPath = parentPath,
            emptyDir = emptyDir,
            onAction = onAction,
            onThumbnailRequested = onThumbnailRequested,
            gridState = gridState,
            modifier = modifier
        )
        return
    }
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
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
    ) {
        item { DeviceDataBackupSection(state = state, onAction = onAction) }
        state.backupBannerKind?.let { kind ->
            item {
                BackupRestrictedBanner(
                    kind = kind,
                    onDismiss = { onAction(FileRecoveryAction.DismissBackupBanner) }
                )
            }
        }
        item { ExplorerHeaderRow(state = state, onAction = onAction) }
        if (parentPath != null) {
            item(key = "explorer_up") {
                ExplorerUpRow(parentPath) { onAction(FileRecoveryAction.NavigateExplorerUp) }
            }
        }
        if (emptyDir) {
            item { ExplorerEmptyNotice() }
        } else {
            items(items = state.explorerEntries, key = { it.entry.remotePath }) { rowUi ->
                ExplorerRow(
                    rowUi = rowUi,
                    onAction = onAction,
                    onThumbnailRequested = onThumbnailRequested
                )
            }
        }
    }
}

@Composable
internal fun ExplorerUpRow(parentPath: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .padding(horizontal = Spacing.xs, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Icon(
            painter = painterResource(VeloCastIcons.ArrowBack),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(ChevronSize)
        )
        Text(
            text = stringResource(R.string.file_recovery_explorer_up, parentPath),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
internal fun DeviceDataBackupSection(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = stringResource(R.string.file_recovery_backup_heading),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            val haptics = rememberVeloCastHaptics()
            val hasDevice = state.deviceId.isNotBlank()
            BackupBentoCard(
                iconRes = R.drawable.ic_person,
                iconTint = MaterialTheme.colorScheme.primary,
                title = stringResource(R.string.file_recovery_backup_contacts_title),
                subtitle = resolveBackupStatusLabel(
                    DeviceDataBackupKind.CONTACTS,
                    state.contactsBackupState
                ),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                enabled = hasDevice && state.contactsBackupState !is DeviceBackupStatusUi.Running,
                onClick = {
                    haptics.confirm()
                    onAction(FileRecoveryAction.StartDeviceBackup(DeviceDataBackupKind.CONTACTS))
                },
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
            BackupBentoCard(
                iconRes = R.drawable.ic_chat,
                iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                title = stringResource(R.string.file_recovery_backup_sms_title),
                subtitle = resolveBackupStatusLabel(
                    DeviceDataBackupKind.SMS_AND_CALLS,
                    state.smsCallsBackupState
                ),
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                enabled = hasDevice && state.smsCallsBackupState !is DeviceBackupStatusUi.Running,
                onClick = {
                    haptics.confirm()
                    onAction(
                        FileRecoveryAction.StartDeviceBackup(DeviceDataBackupKind.SMS_AND_CALLS)
                    )
                },
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
    }
}

@Composable
private fun BackupBentoCard(
    iconRes: Int,
    iconTint: Color,
    title: String,
    subtitle: String,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(BentoRadius),
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(BentoIconSize)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = SUBTITLE_ALPHA),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun BackupRestrictedBanner(kind: DeviceDataBackupKind, onDismiss: () -> Unit) {
    val categoryName = stringResource(
        if (kind == DeviceDataBackupKind.CONTACTS) {
            R.string.file_recovery_backup_contacts_title
        } else {
            R.string.file_recovery_backup_sms_title
        }
    )
    Surface(
        shape = RoundedCornerShape(BentoRadius),
        color = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer,
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.xs)
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.file_recovery_backup_restricted_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onDismiss) {
                    Text(
                        text = stringResource(R.string.file_recovery_backup_dismiss),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Text(
                text = stringResource(
                    R.string.file_recovery_backup_restricted_body,
                    categoryName
                ),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
internal fun ExplorerHeaderRow(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    val allVisibleSelected = state.explorerEntries.isNotEmpty() &&
        state.explorerEntries.all { it.isSelected }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.xs, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = Spacing.xs)) {
            Text(
                text = stringResource(R.string.file_recovery_explorer_heading),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = state.explorerPath,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val haptics = rememberVeloCastHaptics()
            SortPillButton(
                sortField = state.sortField,
                sortAscending = state.sortAscending,
                onClick = {
                    haptics.tick()
                    onAction(FileRecoveryAction.OpenSortSheet)
                }
            )
            val isGrid = state.explorerViewMode == RecoveryViewMode.GRID
            ExplorerViewToggleButton(
                isGrid = isGrid,
                onClick = {
                    haptics.tick()
                    onAction(FileRecoveryAction.ToggleExplorerViewMode)
                }
            )
            ExplorerSelectAllChip(
                allSelected = allVisibleSelected,
                enabled = state.explorerEntries.isNotEmpty(),
                onClick = {
                    haptics.tick()
                    onAction(FileRecoveryAction.ToggleSelectAllExplorer)
                }
            )
        }
    }
}

@Composable
private fun ExplorerSelectAllChip(allSelected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(
        if (allSelected) R.string.file_recovery_deselect_all else R.string.file_recovery_select_all
    )
    TouchTargetPillBox(
        contentDescriptionText = label,
        enabled = enabled,
        onClick = onClick
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.height(SelectAllChipHeight)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = Spacing.sm)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ExplorerRow(
    rowUi: ExplorerEntryUi,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit
) {
    val entry = rowUi.entry
    val haptics = rememberVeloCastHaptics()
    val mediaItem = rowUi.mediaItemOrNull()
    if (mediaItem != null) {
        LaunchedEffect(entry.remotePath) { onThumbnailRequested(entry.remotePath) }
    }
    val onLongClickPreview: (() -> Unit)? = mediaItem?.let {
        {
            haptics.longPress()
            onAction(FileRecoveryAction.OpenLightbox(it))
        }
    }
    val onTapPreview: (() -> Unit)? = mediaItem?.let {
        {
            haptics.tick()
            onAction(FileRecoveryAction.OpenLightbox(it))
        }
    }
    val onOpenOrToggle = {
        if (!entry.isDirectory) haptics.tick()
        onAction(
            if (entry.isDirectory) {
                FileRecoveryAction.OpenExplorerDir(entry.remotePath)
            } else {
                FileRecoveryAction.ToggleExplorerSelection(entry.remotePath)
            }
        )
    }
    val rowBg = if (rowUi.isSelected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg, RoundedCornerShape(Spacing.sm))
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .combinedClickable(onClick = onOpenOrToggle, onLongClick = onLongClickPreview)
            .padding(horizontal = Spacing.xs, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
                .clickable {
                    haptics.tick()
                    onAction(FileRecoveryAction.ToggleExplorerSelection(entry.remotePath))
                }
                .semantics {
                    role = Role.Checkbox
                    contentDescription = entry.name
                },
            contentAlignment = Alignment.Center
        ) { SelectionCheckBadge(selected = rowUi.isSelected, onDarkMedia = false) }
        ExplorerRowContent(rowUi = rowUi, onPreview = onTapPreview, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ExplorerRowContent(
    rowUi: ExplorerEntryUi,
    onPreview: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val entry = rowUi.entry
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        ExplorerEntryLeadingVisual(
            isDirectory = entry.isDirectory,
            thumbnail = rowUi.thumbnail,
            thumbSize = EntryThumbSize,
            iconSize = EntryIconSize
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                formatExplorerMeta(rowUi),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (entry.isDirectory) {
            val chevronTint = MaterialTheme.colorScheme.onSurfaceVariant
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                null,
                Modifier.size(ChevronSize),
                chevronTint
            )
        } else if (onPreview != null) {
            val previewCd = stringResource(R.string.file_recovery_preview_cd, entry.name)
            val previewTint = MaterialTheme.colorScheme.onSurfaceVariant
            IconButton(onClick = onPreview) {
                Icon(
                    painterResource(R.drawable.ic_visibility),
                    previewCd,
                    Modifier.size(PreviewIconSize),
                    previewTint
                )
            }
        }
    }
}

@Composable
private fun formatExplorerMeta(rowUi: ExplorerEntryUi): String {
    val entry = rowUi.entry
    val dateLabel = formatShortTimestamp(entry.modifiedEpochSeconds)
    return if (!entry.isDirectory) {
        val sizeStr = formatByteSize(entry.sizeBytes)
        if (dateLabel.isNotEmpty()) {
            stringResource(R.string.file_recovery_explorer_dir_meta_date, dateLabel, sizeStr)
        } else {
            sizeStr
        }
    } else {
        when {
            rowUi.isCalculatingSize ->
                stringResource(R.string.file_recovery_explorer_calculating)

            rowUi.sizeUnavailable || rowUi.calculatedSizeBytes == null ->
                stringResource(R.string.file_recovery_explorer_size_unavailable)

            else -> {
                val sizeStr = formatByteSize(rowUi.calculatedSizeBytes)
                val count = rowUi.calculatedItemCount
                val numFmt = NumberFormat.getIntegerInstance()
                when {
                    count != null && dateLabel.isNotEmpty() -> stringResource(
                        R.string.file_recovery_explorer_dir_meta_items_date,
                        dateLabel,
                        numFmt.format(count),
                        sizeStr
                    )

                    count != null -> stringResource(
                        R.string.file_recovery_explorer_dir_meta_items,
                        numFmt.format(count),
                        sizeStr
                    )

                    dateLabel.isNotEmpty() -> stringResource(
                        R.string.file_recovery_explorer_dir_meta_date,
                        dateLabel,
                        sizeStr
                    )

                    else -> sizeStr
                }
            }
        }
    }
}

@Composable
private fun resolveBackupStatusLabel(
    kind: DeviceDataBackupKind,
    status: DeviceBackupStatusUi
): String = when (status) {
    DeviceBackupStatusUi.Idle -> stringResource(
        if (kind == DeviceDataBackupKind.CONTACTS) {
            R.string.file_recovery_backup_contacts_sub
        } else {
            R.string.file_recovery_backup_sms_sub
        }
    )

    DeviceBackupStatusUi.Running -> stringResource(R.string.file_recovery_backup_running)

    is DeviceBackupStatusUi.Completed -> if (kind == DeviceDataBackupKind.CONTACTS) {
        stringResource(R.string.file_recovery_backup_contacts_done, status.result.primaryCount)
    } else {
        stringResource(
            R.string.file_recovery_backup_sms_done,
            status.result.primaryCount,
            status.result.secondaryCount
        )
    }

    DeviceBackupStatusUi.Restricted ->
        stringResource(R.string.file_recovery_backup_restricted_short)

    DeviceBackupStatusUi.Failed -> stringResource(R.string.file_recovery_backup_failed_short)
}
