package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.mastersoft.velocast.ui.viewmodel.DeviceBackupStatusUi
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupKind
import com.mastersoft.velocast.ui.viewmodel.ExplorerEntryUi
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.explorerParentPath
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import com.mastersoft.velocast.ui.viewmodel.formatShortTimestamp
import java.text.NumberFormat

private val BentoRadius = 20.dp
private val ExplorerRowRadius = 20.dp
private val BentoIconSize = 22.dp
private val EntryIconSize = 20.dp
private val ChevronSize = 18.dp
private val SelectAllChipHeight = 32.dp
private val RowBorderWidth = 1.dp
private val BottomDockClearance = 96.dp
private const val ROW_BORDER_ALPHA = 0.5f
private const val SUBTITLE_ALPHA = 0.85f

@Composable
internal fun RecoveryAdvancedContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val parentPath = explorerParentPath(state.explorerPath)
    val emptyDir = !state.isLoadingExplorer && state.hasLoadedExplorer &&
        state.explorerEntries.isEmpty()
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = BottomDockClearance
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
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
            item {
                Text(
                    text = stringResource(R.string.file_recovery_explorer_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = Spacing.md)
                )
            }
        } else {
            items(items = state.explorerEntries, key = { it.entry.remotePath }) { rowUi ->
                ExplorerRow(
                    rowUi = rowUi,
                    onToggleSelect = {
                        onAction(FileRecoveryAction.ToggleExplorerSelection(rowUi.entry.remotePath))
                    },
                    onOpenOrToggle = {
                        val next = if (rowUi.entry.isDirectory) {
                            FileRecoveryAction.OpenExplorerDir(rowUi.entry.remotePath)
                        } else {
                            FileRecoveryAction.ToggleExplorerSelection(rowUi.entry.remotePath)
                        }
                        onAction(next)
                    }
                )
            }
        }
    }
}

@Composable
private fun ExplorerUpRow(parentPath: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = Spacing.minTouchTarget)
                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.ArrowBack),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(ChevronSize)
            )
            Text(
                text = stringResource(R.string.file_recovery_explorer_up, parentPath),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun DeviceDataBackupSection(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = stringResource(R.string.file_recovery_backup_heading),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            BackupBentoCard(
                iconRes = R.drawable.ic_person,
                iconTint = MaterialTheme.colorScheme.primary,
                title = stringResource(R.string.file_recovery_backup_contacts_title),
                subtitle = resolveBackupStatusLabel(
                    kind = DeviceDataBackupKind.CONTACTS,
                    status = state.contactsBackupState
                ),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                enabled = state.deviceId.isNotBlank() &&
                    state.contactsBackupState !is DeviceBackupStatusUi.Running,
                onClick = {
                    onAction(FileRecoveryAction.StartDeviceBackup(DeviceDataBackupKind.CONTACTS))
                },
                modifier = Modifier.weight(1f)
            )
            BackupBentoCard(
                iconRes = R.drawable.ic_chat,
                iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                title = stringResource(R.string.file_recovery_backup_sms_title),
                subtitle = resolveBackupStatusLabel(
                    kind = DeviceDataBackupKind.SMS_AND_CALLS,
                    status = state.smsCallsBackupState
                ),
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                enabled = state.deviceId.isNotBlank() &&
                    state.smsCallsBackupState !is DeviceBackupStatusUi.Running,
                onClick = {
                    onAction(
                        FileRecoveryAction.StartDeviceBackup(DeviceDataBackupKind.SMS_AND_CALLS)
                    )
                },
                modifier = Modifier.weight(1f)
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
            modifier = Modifier.fillMaxWidth().padding(Spacing.sm),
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
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor.copy(alpha = SUBTITLE_ALPHA),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BackupRestrictedBanner(kind: DeviceDataBackupKind, onDismiss: () -> Unit) {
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
        modifier = Modifier.fillMaxWidth()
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
private fun ExplorerHeaderRow(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    val allVisibleSelected = state.explorerEntries.isNotEmpty() &&
        state.explorerEntries.all { it.isSelected }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.xs),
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
            SortPillButton(
                sortField = state.sortField,
                sortAscending = state.sortAscending,
                onClick = { onAction(FileRecoveryAction.OpenSortSheet) }
            )
            ExplorerSelectAllChip(
                allSelected = allVisibleSelected,
                enabled = state.explorerEntries.isNotEmpty(),
                onClick = { onAction(FileRecoveryAction.ToggleSelectAllExplorer) }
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

@Composable
private fun ExplorerRow(
    rowUi: ExplorerEntryUi,
    onToggleSelect: () -> Unit,
    onOpenOrToggle: () -> Unit
) {
    val entry = rowUi.entry
    val bgColor = if (rowUi.isSelected) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    Surface(
        shape = RoundedCornerShape(ExplorerRowRadius),
        color = bgColor,
        border = if (rowUi.isSelected) {
            null
        } else {
            BorderStroke(
                width = RowBorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = ROW_BORDER_ALPHA)
            )
        },
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = Spacing.minTouchTarget)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenOrToggle)
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
                    .clickable(onClick = onToggleSelect)
                    .semantics {
                        role = Role.Checkbox
                        contentDescription = entry.name
                    },
                contentAlignment = Alignment.Center
            ) {
                SelectionCheckBadge(selected = rowUi.isSelected, onDarkMedia = false)
            }
            ExplorerRowContent(rowUi = rowUi, modifier = Modifier.weight(1f))
            if (entry.isDirectory) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(ChevronSize)
                )
            }
        }
    }
}

@Composable
private fun ExplorerRowContent(rowUi: ExplorerEntryUi, modifier: Modifier = Modifier) {
    val entry = rowUi.entry
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Icon(
            painter = painterResource(
                if (entry.isDirectory) R.drawable.ic_folder else R.drawable.ic_file
            ),
            contentDescription = null,
            tint = if (entry.isDirectory) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(EntryIconSize)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = formatExplorerMeta(rowUi),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
            stringResource(R.string.file_recovery_explorer_dir_meta_date, sizeStr, dateLabel)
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
                        numFmt.format(count),
                        sizeStr,
                        dateLabel
                    )

                    count != null -> stringResource(
                        R.string.file_recovery_explorer_dir_meta_items,
                        numFmt.format(count),
                        sizeStr
                    )

                    dateLabel.isNotEmpty() -> stringResource(
                        R.string.file_recovery_explorer_dir_meta_date,
                        sizeStr,
                        dateLabel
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
