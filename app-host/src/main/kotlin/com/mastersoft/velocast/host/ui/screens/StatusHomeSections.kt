package com.mastersoft.velocast.host.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeUiState
import java.text.DateFormat
import java.util.Date

private val CopyButtonSurfaceSize = 40.dp
private val CopyIconSize = 18.dp
private const val DIVIDER_ALPHA = 0.4f

@Composable
internal fun StatusPairedViewerCard(state: StatusHomeUiState) {
    val viewerName = state.pairedViewerName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.status_paired_viewer_unknown_name)
    val pairedSubtitle = state.pairedAtEpochMs?.let { epoch ->
        val formatted = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(epoch))
        stringResource(R.string.status_paired_at, formatted)
    } ?: stringResource(R.string.status_paired_key_stored)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.status_paired_viewer_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                StatusPairedBadge(hasPairedViewer = state.hasPairedViewer)
            }
            if (state.hasPairedViewer) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                    Text(
                        text = viewerName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = pairedSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.advanced_paired_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun StatusPairedBadge(hasPairedViewer: Boolean) {
    val badgeBg = if (hasPairedViewer) {
        VeloCastTheme.colors.successContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val badgeFg = if (hasPairedViewer) {
        VeloCastTheme.colors.onSuccessContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val labelRes = if (hasPairedViewer) {
        R.string.status_paired_badge
    } else {
        R.string.status_unpaired_badge
    }
    Surface(shape = CircleShape, color = badgeBg, contentColor = badgeFg) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs)
        )
    }
}

@Composable
internal fun StatusConnectionDetailsCard(state: StatusHomeUiState, onCopyAddress: () -> Unit) {
    val addressText = state.address?.let { "$it:${state.port}" }
        ?: stringResource(R.string.status_address_unavailable)
    val lastSessionText = state.lastSessionEpochMs?.let { epoch ->
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epoch))
    } ?: stringResource(R.string.status_last_session_none)
    val batteryText = formatBatterySummary(state.batteryPercent, state.isCharging)
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DIVIDER_ALPHA)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.status_connection_card_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            StatusAddressRow(
                addressText = addressText,
                hasAddress = state.address != null,
                onCopyAddress = onCopyAddress
            )
            HorizontalDivider(color = dividerColor)
            StatusDetailRow(
                label = stringResource(R.string.status_label_method),
                value = stringResource(state.methodLabelRes)
            )
            HorizontalDivider(color = dividerColor)
            StatusDetailRow(
                label = stringResource(R.string.status_label_last_session),
                value = lastSessionText
            )
            HorizontalDivider(color = dividerColor)
            StatusDetailRow(
                label = stringResource(R.string.status_label_battery),
                value = batteryText
            )
        }
    }
}

@Composable
private fun formatBatterySummary(batteryPercent: Int?, isCharging: Boolean): String =
    when (batteryPercent) {
        null -> stringResource(R.string.status_battery_unknown)

        else -> stringResource(
            if (isCharging) {
                R.string.status_battery_charging
            } else {
                R.string.status_battery_unplugged
            },
            batteryPercent
        )
    }

@Composable
private fun StatusAddressRow(addressText: String, hasAddress: Boolean, onCopyAddress: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = stringResource(R.string.status_label_address),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = addressText,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = if (hasAddress) FontFamily.Monospace else FontFamily.Default
                ),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        if (hasAddress) {
            IconButton(
                onClick = {
                    haptics.confirm()
                    onCopyAddress()
                },
                modifier = Modifier.size(Spacing.minTouchTarget)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(CopyButtonSurfaceSize)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(VeloCastIcons.Copy),
                            contentDescription = stringResource(R.string.status_copy_address),
                            modifier = Modifier.size(CopyIconSize)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusDetailRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
internal fun StatusStandbyCard(
    startAfterRebootEnabled: Boolean,
    keepAwakeEnabled: Boolean,
    onToggleStartAfterReboot: (Boolean) -> Unit,
    onToggleKeepAwake: (Boolean) -> Unit,
    onOpenAdvanced: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DIVIDER_ALPHA)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
            Text(
                text = stringResource(R.string.status_toggles_header),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)
            )
            ToggleRow(
                title = stringResource(R.string.status_toggle_start_after_reboot),
                supportingText = stringResource(R.string.status_toggle_start_after_reboot_desc),
                checked = startAfterRebootEnabled,
                onCheckedChange = {
                    haptics.tick()
                    onToggleStartAfterReboot(it)
                }
            )
            HorizontalDivider(
                color = dividerColor,
                modifier = Modifier.padding(horizontal = Spacing.md)
            )
            ToggleRow(
                title = stringResource(R.string.status_toggle_keep_awake),
                supportingText = stringResource(R.string.status_toggle_keep_awake_desc),
                checked = keepAwakeEnabled,
                onCheckedChange = {
                    haptics.tick()
                    onToggleKeepAwake(it)
                }
            )
            HorizontalDivider(
                color = dividerColor,
                modifier = Modifier.padding(horizontal = Spacing.md)
            )
            StatusAdvancedLinkRow(onOpenAdvanced = onOpenAdvanced)
        }
    }
}

@Composable
private fun StatusAdvancedLinkRow(onOpenAdvanced: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .clickable {
                haptics.tick()
                onOpenAdvanced()
            }
            .padding(horizontal = Spacing.md, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = stringResource(R.string.status_open_advanced),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary
        )
        Icon(
            painter = painterResource(VeloCastIcons.Optional),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(CopyIconSize)
        )
    }
}
