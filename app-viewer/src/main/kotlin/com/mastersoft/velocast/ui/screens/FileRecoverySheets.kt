package com.mastersoft.velocast.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.viewmodel.RecoveryDeviceOptionUi
import com.mastersoft.velocast.ui.viewmodel.RecoverySortField
import kotlin.math.abs

private val CheckIconSize = 16.dp
private const val OFFLINE_ROW_ALPHA = 0.6f
private const val META_ALPHA = 0.8f
private const val DIRECTION_PILL_SPRING_DAMPING = 0.78f
private const val DIRECTION_PILL_STRETCH = 0.12f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicePickerBottomSheet(
    devices: List<RecoveryDeviceOptionUi>,
    onSelectDevice: (String) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        DevicePickerSheetContent(devices = devices, onSelectDevice = onSelectDevice)
    }
}

@Composable
internal fun DevicePickerSheetContent(
    devices: List<RecoveryDeviceOptionUi>,
    onSelectDevice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Text(
            text = stringResource(R.string.file_recovery_device_picker_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = stringResource(R.string.file_recovery_device_picker_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (devices.isEmpty()) {
            Text(
                text = stringResource(R.string.file_recovery_device_picker_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = Spacing.sm)
            )
        } else {
            val haptics = rememberVeloCastHaptics()
            devices.forEach { device ->
                DevicePickerRow(
                    device = device,
                    onClick = {
                        haptics.tick()
                        onSelectDevice(device.id)
                    }
                )
            }
        }
    }
}

@Composable
private fun DevicePickerRow(device: RecoveryDeviceOptionUi, onClick: () -> Unit) {
    val isOffline = device.status == DeviceStatus.Offline
    val containerColor = if (device.isSelected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (device.isSelected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isOffline && !device.isSelected) OFFLINE_ROW_ALPHA else 1f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = Spacing.md,
                vertical = Spacing.sm
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatDeviceMetaText(device),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = META_ALPHA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            DevicePickerTrailingBadge(isSelected = device.isSelected, isOffline = isOffline)
        }
    }
}

@Composable
private fun formatDeviceMetaText(device: RecoveryDeviceOptionUi): String {
    val modelLabel = device.modelName ?: stringResource(R.string.devices_unknown_model)
    val methodLabel = stringResource(
        when (device.method) {
            LaunchMethod.ADB_WIFI -> R.string.method_wifi
            LaunchMethod.ADB_USB -> R.string.method_usb
            LaunchMethod.SHIZUKU -> R.string.method_shizuku
            LaunchMethod.ROOT -> R.string.method_root
        }
    )
    val statusLabel = stringResource(
        when (device.status) {
            DeviceStatus.Ready -> R.string.file_recovery_device_ready

            DeviceStatus.NeedsAttention -> R.string.file_recovery_device_needs_attention

            DeviceStatus.Offline -> R.string.file_recovery_device_offline

            DeviceStatus.Connecting ->
                com.mastersoft.velocast.designsystem.R.string.vc_status_connecting
        }
    )
    return stringResource(R.string.file_recovery_device_meta, modelLabel, methodLabel, statusLabel)
}

@Composable
private fun DevicePickerTrailingBadge(isSelected: Boolean, isOffline: Boolean) {
    when {
        isSelected -> Icon(
            painter = painterResource(VeloCastIcons.Check),
            contentDescription = null,
            modifier = Modifier.size(CheckIconSize)
        )

        isOffline -> Text(
            text = stringResource(R.string.file_recovery_device_offline),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        else -> Text(
            text = stringResource(R.string.file_recovery_device_connect),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SortOptionsBottomSheet(
    sortField: RecoverySortField,
    sortAscending: Boolean,
    onSelectField: (RecoverySortField) -> Unit,
    onSelectAscending: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        SortOptionsSheetContent(sortField, sortAscending, onSelectField, onSelectAscending)
    }
}

@Composable
internal fun SortOptionsSheetContent(
    sortField: RecoverySortField,
    sortAscending: Boolean,
    onSelectField: (RecoverySortField) -> Unit,
    onSelectAscending: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val fields = listOf(
        RecoverySortField.DATE to R.string.file_recovery_sort_date,
        RecoverySortField.SIZE to R.string.file_recovery_sort_size,
        RecoverySortField.NAME to R.string.file_recovery_sort_name_label
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Text(
            text = stringResource(R.string.file_recovery_sort_sheet_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold
        )
        val haptics = rememberVeloCastHaptics()
        fields.forEach { (field, labelRes) ->
            SortFieldRow(
                label = stringResource(labelRes),
                selected = sortField == field,
                onClick = {
                    haptics.tick()
                    onSelectField(field)
                }
            )
        }
        SortDirectionRow(
            sortAscending = sortAscending,
            onSelectAscending = { asc ->
                haptics.tick()
                onSelectAscending(asc)
            }
        )
    }
}

@Composable
private fun SortFieldRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val colorSpec = if (VeloCastTheme.motion.reduceMotion) {
        snap<Color>()
    } else {
        tween(VeloCastTheme.motion.shortDurationMs)
    }
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = colorSpec,
        label = "sortFieldBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = colorSpec,
        label = "sortFieldFg"
    )
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = Spacing.minTouchTarget)
                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold
            )
            if (selected) {
                Icon(
                    painter = painterResource(VeloCastIcons.Check),
                    contentDescription = null,
                    modifier = Modifier.size(CheckIconSize)
                )
            }
        }
    }
}

@Composable
private fun SortDirectionRow(sortAscending: Boolean, onSelectAscending: (Boolean) -> Unit) {
    val options = listOf(
        false to R.string.file_recovery_sort_desc,
        true to R.string.file_recovery_sort_asc
    )
    val selectedIndex = if (sortAscending) 1 else 0
    val slideSpec = if (VeloCastTheme.motion.reduceMotion) {
        snap<Float>()
    } else {
        spring(
            dampingRatio = DIRECTION_PILL_SPRING_DAMPING,
            stiffness = Spring.StiffnessMediumLow
        )
    }
    val animatedIndex by animateFloatAsState(selectedIndex.toFloat(), slideSpec, label = "sortPill")
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.xxs)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(Spacing.xxs)) {
            val gap = Spacing.xxs
            val slotWidth = (maxWidth - gap) / 2
            val directionSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
            val stepPx = with(LocalDensity.current) { (slotWidth + gap).toPx() }
            Box(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Box(
                    modifier = Modifier.align(Alignment.CenterStart).width(slotWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = directionSign * animatedIndex * stepPx
                            val dist = abs(animatedIndex - selectedIndex).coerceIn(0f, 1f)
                            scaleX = 1f + (dist * DIRECTION_PILL_STRETCH)
                        }
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(gap)
                ) {
                    options.forEach { (asc, labelRes) ->
                        SortDirectionTab(
                            label = stringResource(labelRes),
                            active = sortAscending == asc,
                            onClick = { onSelectAscending(asc) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SortDirectionTab(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorSpec = if (VeloCastTheme.motion.reduceMotion) {
        snap<Color>()
    } else {
        tween(VeloCastTheme.motion.shortDurationMs)
    }
    val textColor by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = colorSpec,
        label = "sortDirectionText"
    )
    Surface(
        selected = active,
        onClick = onClick,
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = textColor,
        modifier = modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
