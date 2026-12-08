package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoveryMode
import com.mastersoft.velocast.ui.viewmodel.RecoverySortField
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import java.text.NumberFormat

private val SmallIconSize = 16.dp
private val HeaderControlHeight = 40.dp
private val ModeContainerPadding = 4.dp

@Composable
internal fun RecoveryTopHeader(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        DeviceSwitcherPill(
            deviceName = state.deviceName,
            onClick = { onAction(FileRecoveryAction.OpenDevicePicker) },
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = Spacing.xs)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Surface(
                onClick = { onAction(FileRecoveryAction.Refresh) },
                enabled = state.deviceId.isNotBlank() && !state.isBusyScanning,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.size(HeaderControlHeight)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = stringResource(R.string.file_recovery_refresh_cd),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(SmallIconSize)
                    )
                }
            }
            DestinationFolderPill(
                destinationLabel = state.destinationLabel,
                onClick = { onAction(FileRecoveryAction.ChooseDestination) }
            )
        }
    }
}

@Composable
private fun DeviceSwitcherPill(
    deviceName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val deviceTitle = deviceName.ifBlank { stringResource(R.string.file_recovery_choose_phone) }
    val pillCd = stringResource(R.string.file_recovery_device_pill_cd, deviceTitle)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .defaultMinSize(minHeight = HeaderControlHeight)
            .semantics { contentDescription = pillCd }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.PhoneRescue),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(SmallIconSize)
            )
            Text(
                text = deviceTitle,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Icon(
                painter = painterResource(VeloCastIcons.ExpandMore),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(SmallIconSize)
            )
        }
    }
}

@Composable
private fun DestinationFolderPill(destinationLabel: String?, onClick: () -> Unit) {
    val destTitle = destinationLabel ?: stringResource(R.string.file_recovery_dest_pill_unset)
    val destPillCd = stringResource(R.string.file_recovery_dest_pill_cd, destTitle)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .defaultMinSize(minHeight = HeaderControlHeight)
            .semantics { contentDescription = destPillCd }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_folder),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(SmallIconSize)
            )
            Text(
                text = destTitle,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun RecoveryModeSwitch(mode: RecoveryMode, onSelectMode: (RecoveryMode) -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.xxs)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(ModeContainerPadding),
            horizontalArrangement = Arrangement.spacedBy(ModeContainerPadding)
        ) {
            ModeSegmentPill(
                label = stringResource(R.string.file_recovery_mode_media),
                selected = mode == RecoveryMode.MEDIA,
                onClick = { onSelectMode(RecoveryMode.MEDIA) },
                modifier = Modifier.weight(1f)
            )
            ModeSegmentPill(
                label = stringResource(R.string.file_recovery_mode_advanced),
                selected = mode == RecoveryMode.ADVANCED,
                onClick = { onSelectMode(RecoveryMode.ADVANCED) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ModeSegmentPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerLowest
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        shadowElevation = if (selected) 1.dp else 0.dp,
        modifier = modifier.defaultMinSize(minHeight = HeaderControlHeight)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(vertical = Spacing.xs)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun RecoveryHeroSummaryCard(
    folderCount: Int,
    totalItemCount: Int,
    totalBytes: Long,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            HeroSummaryLabels(
                folderCount = folderCount,
                totalItemCount = totalItemCount,
                totalBytes = totalBytes,
                modifier = Modifier.weight(1f).padding(end = Spacing.sm)
            )
            Button(
                onClick = onToggleSelectAll,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
                modifier = Modifier.defaultMinSize(minHeight = HeaderControlHeight)
            ) {
                val labelRes = if (allSelected) {
                    R.string.file_recovery_deselect_all
                } else {
                    R.string.file_recovery_select_all
                }
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun HeroSummaryLabels(
    folderCount: Int,
    totalItemCount: Int,
    totalBytes: Long,
    modifier: Modifier = Modifier
) {
    val numFmt = NumberFormat.getIntegerInstance()
    val fg = MaterialTheme.colorScheme.onSecondaryContainer
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        Text(
            text = stringResource(R.string.file_recovery_hero_folders_found, folderCount),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = fg.copy(alpha = 0.8f)
        )
        Text(
            text = stringResource(
                R.string.file_recovery_hero_items_count,
                numFmt.format(totalItemCount)
            ),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold
        )
        Text(
            text = stringResource(
                R.string.file_recovery_hero_total_size,
                formatByteSize(totalBytes)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = fg.copy(alpha = 0.85f)
        )
    }
}

@Composable
internal fun RecoveryControlsRow(
    title: String,
    sortField: RecoverySortField,
    sortAscending: Boolean,
    viewMode: RecoveryViewMode,
    onOpenSort: () -> Unit,
    onToggleViewMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SortPillButton(sortField, sortAscending, onOpenSort)
            Surface(
                onClick = onToggleViewMode,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
                ) {
                    Icon(
                        painter = painterResource(
                            if (viewMode == RecoveryViewMode.GRID) {
                                R.drawable.ic_view_list
                            } else {
                                R.drawable.ic_view_grid
                            }
                        ),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(SmallIconSize)
                    )
                    Text(
                        text = stringResource(
                            if (viewMode == RecoveryViewMode.GRID) {
                                R.string.file_recovery_layout_list_btn
                            } else {
                                R.string.file_recovery_layout_grid_btn
                            }
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
internal fun SortPillButton(
    sortField: RecoverySortField,
    sortAscending: Boolean,
    onClick: () -> Unit
) {
    val label = formatSortPillText(sortField, sortAscending)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs)
        )
    }
}

@Composable
internal fun formatSortPillText(sortField: RecoverySortField, sortAscending: Boolean): String {
    val fieldLabel = when (sortField) {
        RecoverySortField.DATE -> stringResource(R.string.file_recovery_sort_date)
        RecoverySortField.SIZE -> stringResource(R.string.file_recovery_sort_size)
        RecoverySortField.NAME -> stringResource(R.string.file_recovery_sort_name_label)
    }
    val arrow = if (sortAscending) "↑" else "↓"
    return stringResource(R.string.file_recovery_sort_pill, fieldLabel, arrow)
}
