package com.mastersoft.velocast.designsystem.components

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons

private val DeviceIconContainerSize = 48.dp
private val DeviceIconContainerRadius = 16.dp
private val DeviceIconSize = 24.dp
private val OverflowVisualSize = 40.dp
private val StatusRowRadius = 16.dp
private val CardElevation = 1.dp
private val CardBorderWidth = 1.dp
private const val CARD_BORDER_ALPHA = 0.6f

/**
 * Saved old-phone summary card with status chip, one primary action button, and an overflow menu
 * for Rename, Details, and Forget.
 */
@Composable
fun DeviceCard(
    deviceName: String,
    modelName: String,
    lastSeenText: String,
    status: DeviceStatus,
    primaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    onRename: () -> Unit,
    onDetails: () -> Unit,
    onForget: () -> Unit,
    modifier: Modifier = Modifier,
    fixHint: String? = null,
    primaryActionEnabled: Boolean = true
) {
    val visuals = statusVisualsFor(status)
    val statusLabel = stringResource(visuals.labelRes)
    val cardStateDescription = stringResource(R.string.vc_device_card_state, statusLabel)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { stateDescription = cardStateDescription },
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = CardBorderWidth,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = CARD_BORDER_ALPHA)
        ),
        shadowElevation = CardElevation
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            DeviceCardHeader(
                deviceName = deviceName,
                modelName = modelName,
                onRename = onRename,
                onDetails = onDetails,
                onForget = onForget
            )
            DeviceStatusRow(lastSeenText = lastSeenText, status = status)
            if (!fixHint.isNullOrBlank()) {
                Text(
                    text = fixHint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = onPrimaryAction,
                enabled = primaryActionEnabled,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = Spacing.xl, vertical = Spacing.sm),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(
                    text = primaryActionLabel,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DeviceStatusRow(lastSeenText: String, status: DeviceStatus) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(StatusRowRadius),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = lastSeenText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = Spacing.xs)
            )
            StatusChip(status = status)
        }
    }
}

@Composable
private fun DevicePhoneBadge() {
    Surface(
        modifier = Modifier.size(DeviceIconContainerSize),
        shape = RoundedCornerShape(DeviceIconContainerRadius),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(VeloCastIcons.PhoneRescue),
                contentDescription = null,
                modifier = Modifier.size(DeviceIconSize)
            )
        }
    }
}

@Composable
private fun DeviceCardHeader(
    deviceName: String,
    modelName: String,
    onRename: () -> Unit,
    onDetails: () -> Unit,
    onForget: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DevicePhoneBadge()
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
            ) {
                Text(
                    text = deviceName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = modelName,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        DeviceOverflowMenu(
            deviceName = deviceName,
            expanded = menuExpanded,
            onToggle = { menuExpanded = !menuExpanded },
            onDismiss = { menuExpanded = false },
            onRename = onRename,
            onDetails = onDetails,
            onForget = onForget
        )
    }
}

@Composable
private fun DeviceOverflowMenu(
    deviceName: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onDetails: () -> Unit,
    onForget: () -> Unit
) {
    Box {
        IconButton(
            onClick = onToggle,
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Surface(
                modifier = Modifier.size(OverflowVisualSize),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(VeloCastIcons.MoreVert),
                        contentDescription = stringResource(
                            R.string.vc_device_card_more_options,
                            deviceName
                        )
                    )
                }
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.vc_device_card_rename)) },
                onClick = {
                    onDismiss()
                    onRename()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.vc_device_card_details)) },
                onClick = {
                    onDismiss()
                    onDetails()
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.vc_device_card_forget)) },
                onClick = {
                    onDismiss()
                    onForget()
                }
            )
        }
    }
}
