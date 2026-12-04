package com.mastersoft.velocast.host.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.boot.BootPhase
import com.mastersoft.velocast.host.boot.BootStatus
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedUiState
import com.mastersoft.velocast.launcher.root.RootSupervisorState
import com.mastersoft.velocast.launcher.shizuku.ShizukuNextAction
import com.mastersoft.velocast.launcher.shizuku.ShizukuState

private const val MS_PER_SECOND = 1_000L
private const val DEVICE_ID_PREVIEW_CHARS = 8

@Composable
internal fun ShizukuDetailsCard(
    state: AdvancedUiState,
    onAction: () -> Unit,
    onShowGuide: () -> Unit
) {
    val stateLabel = resolveShizukuStateLabel(state)
    val mDnsSuffix = if (state.isMdnsAdvertising) {
        stringResource(R.string.shizuku_mdns_advertising_suffix)
    } else {
        ""
    }
    val nextActionHint = stringResource(resolveShizukuHintRes(state.shizukuNextAction))
    val buttonLabel = stringResource(
        resolveShizukuButtonRes(state.isShizukuRunning, state.shizukuNextAction)
    )

    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.shizuku_section_header),
                style = MaterialTheme.typography.titleMedium
            )
            Text(text = "$stateLabel$mDnsSuffix", style = MaterialTheme.typography.bodyLarge)
            Text(
                text = nextActionHint,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = formatBootStatusSummary(state.bootStatus),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ShizukuActionButtonsRow(
                buttonLabel = buttonLabel,
                enabled = !state.isBusy,
                onAction = onAction,
                onShowGuide = onShowGuide
            )
        }
    }
}

@Composable
private fun ShizukuActionButtonsRow(
    buttonLabel: String,
    enabled: Boolean,
    onAction: () -> Unit,
    onShowGuide: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Button(
            onClick = onAction,
            enabled = enabled,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = buttonLabel)
        }
        OutlinedButton(
            onClick = onShowGuide,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.shizuku_btn_guidance))
        }
    }
}

@Composable
internal fun RootDetailsCard(
    state: AdvancedUiState,
    onCheckRoot: () -> Unit,
    onToggleRootServer: () -> Unit,
    onToggleRootAutoStart: (Boolean) -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Text(
                    text = stringResource(R.string.root_badge_optional_advanced),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs)
                )
            }
            RootSecurityWarningBanner()
            Text(
                text = formatRootSupervisorText(state.rootSupervisorState),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            RootControlButtonsRow(
                isRootRunning = state.isRootRunning,
                enabled = !state.isBusy,
                onCheckRoot = onCheckRoot,
                onToggleRootServer = onToggleRootServer
            )
            HorizontalDivider()
            ToggleRow(
                title = stringResource(R.string.advanced_root_autostart_title),
                supportingText = stringResource(R.string.advanced_root_autostart_desc),
                checked = state.isRootAutoStartEnabled,
                onCheckedChange = onToggleRootAutoStart,
                enabled = !state.isBusy
            )
        }
    }
}

@Composable
private fun RootControlButtonsRow(
    isRootRunning: Boolean,
    enabled: Boolean,
    onCheckRoot: () -> Unit,
    onToggleRootServer: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        OutlinedButton(
            onClick = onCheckRoot,
            enabled = enabled,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.advanced_root_verify))
        }
        Button(
            onClick = onToggleRootServer,
            enabled = enabled,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(
                text = stringResource(
                    if (isRootRunning) R.string.advanced_root_stop else R.string.advanced_root_start
                )
            )
        }
    }
}

@Composable
internal fun RootSecurityWarningBanner() {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Warning),
                contentDescription = null,
                modifier = Modifier.size(Spacing.lg)
            )
            Text(
                text = stringResource(R.string.root_security_warning),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
internal fun PairedViewersCard(
    hasPairedViewer: Boolean,
    deviceId: String,
    isBusy: Boolean,
    onRequestRevoke: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.advanced_paired_viewers_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(
                    if (hasPairedViewer) {
                        R.string.advanced_paired_active
                    } else {
                        R.string.advanced_paired_none
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (deviceId.isNotBlank()) {
                Text(
                    text = stringResource(
                        R.string.advanced_device_id,
                        deviceId.take(DEVICE_ID_PREVIEW_CHARS)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (hasPairedViewer) {
                OutlinedButton(
                    onClick = onRequestRevoke,
                    enabled = !isBusy,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier.fillMaxWidth().defaultMinSize(
                        minHeight = Spacing.minTouchTarget
                    )
                ) {
                    Text(text = stringResource(R.string.advanced_revoke_button))
                }
            }
        }
    }
}

@Composable
private fun resolveShizukuStateLabel(state: AdvancedUiState): String = when {
    state.isShizukuRunning && state.shizukuRunningPort != null ->
        stringResource(R.string.shizuku_state_running_port, state.shizukuRunningPort)

    state.shizukuState == ShizukuState.NotInstalled ->
        stringResource(R.string.shizuku_state_not_installed)

    state.shizukuState == ShizukuState.NotRunning ->
        stringResource(R.string.shizuku_state_not_running)

    state.shizukuState == ShizukuState.PermissionNeeded ->
        stringResource(R.string.shizuku_state_permission_needed)

    else -> stringResource(R.string.shizuku_state_ready)
}

@StringRes
private fun resolveShizukuHintRes(action: ShizukuNextAction): Int = when (action) {
    ShizukuNextAction.INSTALL_SHIZUKU -> R.string.shizuku_action_hint_not_installed
    ShizukuNextAction.START_SHIZUKU -> R.string.shizuku_action_hint_not_running
    ShizukuNextAction.REQUEST_PERMISSION -> R.string.shizuku_action_hint_permission_needed
    ShizukuNextAction.NONE -> R.string.shizuku_action_hint_ready
}

@StringRes
private fun resolveShizukuButtonRes(isRunning: Boolean, action: ShizukuNextAction): Int =
    if (isRunning) {
        R.string.shizuku_btn_stop_server
    } else {
        when (action) {
            ShizukuNextAction.INSTALL_SHIZUKU -> R.string.shizuku_btn_install
            ShizukuNextAction.START_SHIZUKU -> R.string.shizuku_btn_open
            ShizukuNextAction.REQUEST_PERMISSION -> R.string.shizuku_btn_grant_permission
            ShizukuNextAction.NONE -> R.string.shizuku_btn_start_server
        }
    }

@Composable
private fun formatBootStatusSummary(bootStatus: BootStatus): String {
    if (bootStatus.phase == BootPhase.NONE && bootStatus.attempts.isEmpty()) {
        return stringResource(R.string.boot_status_empty)
    }
    val detail = bootStatus.launcherDetail
        ?: bootStatus.failureDetail
        ?: bootStatus.attempts.lastOrNull()?.outcomeDetail
        ?: ""
    return stringResource(
        R.string.boot_status_summary,
        bootStatus.phase.name,
        bootStatus.launcherResult.name,
        detail
    )
}

@Composable
private fun formatRootSupervisorText(supervisorState: RootSupervisorState): String =
    when (supervisorState) {
        RootSupervisorState.Idle -> stringResource(R.string.root_supervisor_idle)

        is RootSupervisorState.Starting ->
            stringResource(R.string.root_supervisor_starting, supervisorState.attempt)

        is RootSupervisorState.Running ->
            stringResource(R.string.root_supervisor_running, supervisorState.restartCount)

        is RootSupervisorState.BackingOff -> stringResource(
            R.string.root_supervisor_backing_off,
            supervisorState.nextRetryDelayMs / MS_PER_SECOND,
            supervisorState.failureCountInWindow,
            supervisorState.lastFailureReason
        )

        is RootSupervisorState.StoppedAfterCrashLoop ->
            stringResource(R.string.root_supervisor_crash_loop, supervisorState.reason)

        is RootSupervisorState.Failed ->
            stringResource(R.string.root_supervisor_failed, supervisorState.reason)
    }
