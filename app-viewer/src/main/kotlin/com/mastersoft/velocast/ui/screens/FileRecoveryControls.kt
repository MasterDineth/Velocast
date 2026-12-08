package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoveryMediaFilter
import com.mastersoft.velocast.ui.viewmodel.RecoverySortOrder
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.RescuePreset
import com.mastersoft.velocast.ui.viewmodel.formatByteSize

private val StatusDotSize = 8.dp
private val SmallIconSize = 16.dp
private val SearchHeight = 40.dp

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
            deviceStatus = state.deviceStatus,
            onClick = { onAction(FileRecoveryAction.OpenDevicePicker) },
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = Spacing.xs)
        )
        DestinationFolderPill(
            destinationLabel = state.destinationLabel,
            onClick = { onAction(FileRecoveryAction.ChooseDestination) }
        )
    }
}

@Composable
private fun DeviceSwitcherPill(
    deviceName: String,
    deviceStatus: DeviceStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val deviceTitle = deviceName.ifBlank { stringResource(R.string.file_recovery_choose_phone) }
    val pillCd = stringResource(R.string.file_recovery_device_pill_cd, deviceTitle)
    val dotColor = when (deviceStatus) {
        DeviceStatus.Ready -> VeloCastTheme.colors.success
        DeviceStatus.NeedsAttention -> VeloCastTheme.colors.warning
        DeviceStatus.Connecting -> VeloCastTheme.colors.info
        DeviceStatus.Offline -> MaterialTheme.colorScheme.outline
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.semantics { contentDescription = pillCd }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Box(
                modifier = Modifier
                    .size(StatusDotSize)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = deviceTitle,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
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
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.semantics { contentDescription = destPillCd }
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
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun RecoveryPresetsStrip(
    activePreset: RescuePreset?,
    presetTotalBytes: Map<RescuePreset, Long>,
    enabled: Boolean,
    onSelectPreset: (RescuePreset) -> Unit
) {
    val entries = listOf(
        RescuePreset.PHOTOS_AND_VIDEOS to R.string.file_recovery_preset_photos_title,
        RescuePreset.MESSAGING_MEDIA to R.string.file_recovery_preset_messaging_title,
        RescuePreset.DOWNLOADS_AND_DOCUMENTS to R.string.file_recovery_preset_docs_title
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Spacing.md, vertical = Spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        entries.forEach { (preset, titleRes) ->
            val selected = activePreset == preset
            val title = stringResource(titleRes)
            val totalBytes = presetTotalBytes[preset]
            val label = if (totalBytes != null) {
                stringResource(
                    R.string.file_recovery_preset_with_size,
                    title,
                    formatByteSize(totalBytes)
                )
            } else {
                title
            }
            Surface(
                onClick = { onSelectPreset(preset) },
                enabled = enabled,
                shape = MaterialTheme.shapes.medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLowest
                },
                contentColor = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                border = if (selected) {
                    null
                } else {
                    BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant
                    )
                }
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs)
                )
            }
        }
    }
}

@Composable
internal fun RecoveryToolbar(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    val sortLabelRes = when (state.sortOrder) {
        RecoverySortOrder.NEWEST -> R.string.file_recovery_sort_newest
        RecoverySortOrder.LARGEST -> R.string.file_recovery_sort_largest
        RecoverySortOrder.NAME_ASC -> R.string.file_recovery_sort_name
    }
    val nextMode = if (state.viewMode == RecoveryViewMode.GRID) {
        RecoveryViewMode.LIST
    } else {
        RecoveryViewMode.GRID
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        SearchPillField(
            query = state.searchQuery,
            onQueryChange = { onAction(FileRecoveryAction.SearchQueryChanged(it)) },
            modifier = Modifier
                .weight(1f)
                .height(SearchHeight)
        )
        Surface(
            onClick = { onAction(FileRecoveryAction.CycleSortOrder) },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Text(
                text = stringResource(sortLabelRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs)
            )
        }
        ViewModeToggleButton(
            currentMode = state.viewMode,
            nextMode = nextMode,
            onToggle = { onAction(FileRecoveryAction.SetViewMode(nextMode)) }
        )
    }
}

@Composable
private fun SearchPillField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(SmallIconSize)
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(R.string.file_recovery_search_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                Surface(
                    onClick = { onQueryChange("") },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Icon(
                        painter = painterResource(VeloCastIcons.Close),
                        contentDescription = stringResource(R.string.file_recovery_search_clear),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(Spacing.xxs)
                            .size(SmallIconSize)
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewModeToggleButton(
    currentMode: RecoveryViewMode,
    nextMode: RecoveryViewMode,
    onToggle: () -> Unit
) {
    Surface(
        onClick = onToggle,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Icon(
            painter = painterResource(
                if (currentMode == RecoveryViewMode.GRID) {
                    R.drawable.ic_view_list
                } else {
                    R.drawable.ic_view_grid
                }
            ),
            contentDescription = stringResource(
                if (nextMode == RecoveryViewMode.LIST) {
                    R.string.file_recovery_view_list
                } else {
                    R.string.file_recovery_view_grid
                }
            ),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(Spacing.xs)
                .size(SmallIconSize)
        )
    }
}

@Composable
internal fun RecoveryFilterRow(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    val filters = listOf(
        RecoveryMediaFilter.ALL to R.string.file_recovery_filter_all,
        RecoveryMediaFilter.PHOTOS to R.string.file_recovery_filter_photos,
        RecoveryMediaFilter.VIDEOS to R.string.file_recovery_filter_videos,
        RecoveryMediaFilter.DOCS to R.string.file_recovery_filter_docs
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            filters.forEach { (filter, labelRes) ->
                MediaFilterPill(
                    label = stringResource(labelRes),
                    selected = state.mediaFilter == filter,
                    onClick = { onAction(FileRecoveryAction.SetMediaFilter(filter)) }
                )
            }
        }
        if (state.selectedCount > 0) {
            TextButton(onClick = { onAction(FileRecoveryAction.ClearSelection) }) {
                Text(
                    text = stringResource(R.string.file_recovery_clear_count, state.selectedCount),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun MediaFilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs)
        )
    }
}
