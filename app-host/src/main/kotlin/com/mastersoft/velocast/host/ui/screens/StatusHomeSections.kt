package com.mastersoft.velocast.host.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeUiState
import java.text.DateFormat
import java.util.Date

@Composable
internal fun StatusConnectionDetailsCard(state: StatusHomeUiState, onCopyAddress: () -> Unit) {
    val addressText = state.address?.let { "$it:${state.port}" }
        ?: stringResource(R.string.status_address_unavailable)
    val lastSessionText = state.lastSessionEpochMs?.let { epoch ->
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epoch))
    } ?: stringResource(R.string.status_last_session_none)
    val batteryText = formatBatterySummary(state.batteryPercent, state.isCharging)

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large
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
                color = MaterialTheme.colorScheme.onSurface
            )
            StatusAddressRow(
                addressText = addressText,
                canCopy = state.address != null,
                onCopyAddress = onCopyAddress
            )
            HorizontalDivider()
            StatusDetailRow(
                label = stringResource(R.string.status_label_method),
                value = stringResource(state.methodLabelRes)
            )
            HorizontalDivider()
            StatusDetailRow(
                label = stringResource(R.string.status_label_last_session),
                value = lastSessionText
            )
            HorizontalDivider()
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
private fun StatusAddressRow(addressText: String, canCopy: Boolean, onCopyAddress: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.status_label_address),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = addressText,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        if (canCopy) {
            IconButton(
                onClick = onCopyAddress,
                modifier = Modifier.size(Spacing.minTouchTarget)
            ) {
                Icon(
                    painter = painterResource(VeloCastIcons.Copy),
                    contentDescription = stringResource(R.string.status_copy_address)
                )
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
    onToggleKeepAwake: (Boolean) -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
            Text(
                text = stringResource(R.string.status_toggles_header),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)
            )
            ToggleRow(
                title = stringResource(R.string.status_toggle_start_after_reboot),
                supportingText = stringResource(R.string.status_toggle_start_after_reboot_desc),
                checked = startAfterRebootEnabled,
                onCheckedChange = onToggleStartAfterReboot
            )
            HorizontalDivider()
            ToggleRow(
                title = stringResource(R.string.status_toggle_keep_awake),
                supportingText = stringResource(R.string.status_toggle_keep_awake_desc),
                checked = keepAwakeEnabled,
                onCheckedChange = onToggleKeepAwake
            )
        }
    }
}
