package com.mastersoft.velocast.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons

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

    ElevatedCard(
        modifier = modifier
            .fillMaxWidth()
            .semantics { stateDescription = cardStateDescription },
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            DeviceCardHeader(
                deviceName = deviceName,
                modelName = modelName,
                lastSeenText = lastSeenText,
                onRename = onRename,
                onDetails = onDetails,
                onForget = onForget
            )
            StatusChip(status = status)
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
private fun DeviceCardHeader(
    deviceName: String,
    modelName: String,
    lastSeenText: String,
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
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = deviceName,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = modelName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = lastSeenText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
            Icon(
                painter = painterResource(VeloCastIcons.MoreVert),
                contentDescription = stringResource(
                    R.string.vc_device_card_more_options,
                    deviceName
                )
            )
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
