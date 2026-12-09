package com.mastersoft.velocast.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoveryMode
import com.mastersoft.velocast.ui.viewmodel.RecoverySortField
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.formatByteSize
import java.text.NumberFormat

private val SmallIconSize = 18.dp
private val ChipIconSize = 14.dp
private val HeaderVisualPillHeight = 36.dp
private val ControlChipVisualHeight = 32.dp
private val ModeContainerPadding = 4.dp
private const val OVERLINE_ALPHA = 0.85f

@Composable
internal fun RecoveryTopHeader(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    val refreshEnabled = state.deviceId.isNotBlank() && !state.isBusyScanning
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(end = Spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            DeviceSwitcherPill(
                deviceName = state.deviceName,
                onClick = { onAction(FileRecoveryAction.OpenDevicePicker) },
                modifier = Modifier.weight(1f, fill = false)
            )
            if (state.transferPhase != RecoveryTransferPhase.IDLE) {
                HeaderTransferProgressButton(
                    phase = state.transferPhase,
                    progress = state.progress,
                    onClick = { onAction(FileRecoveryAction.OpenTransferSheet) }
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            HeaderRefreshIconButton(
                enabled = refreshEnabled,
                onClick = { onAction(FileRecoveryAction.Refresh) }
            )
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
    TouchTargetPillBox(
        contentDescriptionText = pillCd,
        onClick = onClick,
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.height(HeaderVisualPillHeight)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
            ) {
                Icon(
                    painter = painterResource(VeloCastIcons.PhoneRescue),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(SmallIconSize)
                )
                Text(
                    text = deviceTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(
                    painter = painterResource(VeloCastIcons.ExpandMore),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(SmallIconSize)
                )
            }
        }
    }
}

@Composable
private fun DestinationFolderPill(destinationLabel: String?, onClick: () -> Unit) {
    val destTitle = destinationLabel ?: stringResource(R.string.file_recovery_dest_pill_unset)
    val destPillCd = stringResource(R.string.file_recovery_dest_pill_cd, destTitle)
    TouchTargetPillBox(contentDescriptionText = destPillCd, onClick = onClick) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.height(HeaderVisualPillHeight)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_folder),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(SmallIconSize)
                )
                Text(
                    text = destTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun RecoveryModeSwitch(
    mode: RecoveryMode,
    onSelectMode: (RecoveryMode) -> Unit,
    visible: Boolean = true
) {
    val animMs = VeloCastTheme.motion.shortDurationMs
    AnimatedVisibility(
        visible = visible,
        enter = if (VeloCastTheme.motion.reduceMotion) {
            EnterTransition.None
        } else {
            expandVertically(tween(animMs)) + fadeIn(tween(animMs))
        },
        exit = if (VeloCastTheme.motion.reduceMotion) {
            ExitTransition.None
        } else {
            shrinkVertically(tween(animMs)) + fadeOut(tween(animMs))
        }
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
}

@Composable
private fun ModeSegmentPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        selected = selected,
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerLowest
        } else {
            Color.Transparent
        },
        modifier = modifier
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .semantics { role = Role.Tab }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(vertical = Spacing.xs, horizontal = Spacing.xs)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                val labelRes = if (allSelected) {
                    R.string.file_recovery_deselect_all
                } else {
                    R.string.file_recovery_select_all
                }
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium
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
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = fg.copy(alpha = OVERLINE_ALPHA)
        )
        Text(
            text = stringResource(
                R.string.file_recovery_hero_items_count,
                numFmt.format(totalItemCount)
            ),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(
                R.string.file_recovery_hero_total_size,
                formatByteSize(totalBytes)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = fg.copy(alpha = OVERLINE_ALPHA)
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
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f, fill = false).padding(end = Spacing.xs)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SortPillButton(sortField, sortAscending, onOpenSort)
            ViewModeToggleChip(viewMode = viewMode, onClick = onToggleViewMode)
        }
    }
}

@Composable
private fun ViewModeToggleChip(viewMode: RecoveryViewMode, onClick: () -> Unit) {
    val toggleLabel = stringResource(
        if (viewMode == RecoveryViewMode.GRID) {
            R.string.file_recovery_layout_list_btn
        } else {
            R.string.file_recovery_layout_grid_btn
        }
    )
    val toggleIconRes = if (viewMode == RecoveryViewMode.GRID) {
        R.drawable.ic_view_list
    } else {
        R.drawable.ic_view_grid
    }
    TouchTargetPillBox(contentDescriptionText = toggleLabel, onClick = onClick) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.height(ControlChipVisualHeight)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
            ) {
                Icon(
                    painter = painterResource(toggleIconRes),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(ChipIconSize)
                )
                Text(
                    text = toggleLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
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
    TouchTargetPillBox(contentDescriptionText = label, onClick = onClick) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.height(ControlChipVisualHeight)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = Spacing.sm)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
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
