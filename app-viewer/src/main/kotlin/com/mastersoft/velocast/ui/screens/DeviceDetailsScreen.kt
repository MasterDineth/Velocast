package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.designsystem.components.EmptyState
import com.mastersoft.velocast.designsystem.components.StatusChip
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.components.ForgetDeviceDialog
import com.mastersoft.velocast.ui.components.RenameDeviceDialog
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.components.formatLastSeenText
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.viewmodel.DeviceDetailsEvent
import com.mastersoft.velocast.ui.viewmodel.DeviceDetailsUiState
import com.mastersoft.velocast.ui.viewmodel.DeviceDetailsViewModel

/** Stateful Device Details screen collecting [DeviceDetailsViewModel]. */
@Composable
fun DeviceDetailsScreen(
    viewModel: DeviceDetailsViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToConnecting: (String) -> Unit,
    onNavigateToPrepareCheck: (String) -> Unit,
    onNavigateToUnlockHelper: () -> Unit,
    onNavigateToRescueGuide: () -> Unit,
    onNavigateToUsbPairing: () -> Unit,
    onShowDiagnosticsCopied: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToFileRecovery: (String) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                DeviceDetailsEvent.NavigateBackToDevices -> onNavigateBack()

                is DeviceDetailsEvent.NavigateToConnecting ->
                    onNavigateToConnecting(event.deviceId)

                is DeviceDetailsEvent.NavigateToPrepareCheck ->
                    onNavigateToPrepareCheck(event.deviceId)

                is DeviceDetailsEvent.NavigateToFileRecovery ->
                    onNavigateToFileRecovery(event.deviceId)

                DeviceDetailsEvent.NavigateToUnlockHelper -> onNavigateToUnlockHelper()

                DeviceDetailsEvent.NavigateToRescueGuide -> onNavigateToRescueGuide()

                DeviceDetailsEvent.NavigateToUsbPairing -> onNavigateToUsbPairing()

                DeviceDetailsEvent.ShowDiagnosticsCopied -> onShowDiagnosticsCopied()
            }
        }
    }

    DeviceDetailsContent(
        state = state,
        onConnect = viewModel::onConnect,
        onWake = viewModel::onWake,
        onOpenPrepareCheck = viewModel::onOpenPrepareCheck,
        onOpenUnlockHelper = viewModel::onOpenUnlockHelper,
        onStartRename = { viewModel.setRenameDialogVisible(true) },
        onConfirmRename = viewModel::onConfirmRename,
        onDismissRename = { viewModel.setRenameDialogVisible(false) },
        onStartForget = viewModel::onStartForget,
        onConfirmForget = viewModel::onConfirmForget,
        onDismissForget = viewModel::onDismissForget,
        onErrorFix = viewModel::onErrorFix,
        onCopyDiagnostics = { viewModel.onErrorFix(ErrorFixAction.CopyDiagnostics) },
        onBackToDevices = onNavigateBack,
        modifier = modifier,
        onOpenFileRecovery = viewModel::onOpenFileRecovery
    )
}

/** Stateless Device Details view shared by [DeviceDetailsScreen] and expanded tablet two-pane layout. */
@Composable
fun DeviceDetailsContent(
    state: DeviceDetailsUiState,
    onConnect: () -> Unit,
    onWake: () -> Unit,
    onOpenPrepareCheck: () -> Unit,
    onOpenUnlockHelper: () -> Unit,
    onStartRename: () -> Unit,
    onConfirmRename: (String) -> Unit,
    onDismissRename: () -> Unit,
    onStartForget: () -> Unit,
    onConfirmForget: () -> Unit,
    onDismissForget: () -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    onBackToDevices: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenFileRecovery: () -> Unit = {}
) {
    if (!state.isLoading && !state.deviceFound) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            EmptyState(
                message = stringResource(R.string.details_not_found),
                actionLabel = stringResource(R.string.details_back_to_devices),
                onActionClick = onBackToDevices
            )
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        DetailsHeaderCard(state = state, onConnect = onConnect)

        state.activeError?.let { error ->
            ViewerErrorPanel(
                error = error,
                onFixAction = onErrorFix,
                onCopyDiagnostics = onCopyDiagnostics
            )
        }

        if (state.isOffline) {
            OfflineGuidanceBanner()
        }

        if (state.unresolvedPrepareCount > 0) {
            UnresolvedPrepareBanner(
                count = state.unresolvedPrepareCount,
                onReviewChecks = onOpenPrepareCheck
            )
        }

        DetailsMetadataCard(state = state)

        DetailsActionsSection(
            fileRecoveryEnabled = state.fileRecoveryEnabled,
            onRecoverFiles = onOpenFileRecovery,
            onWake = onWake,
            onEditName = onStartRename,
            onOpenUnlockHelper = onOpenUnlockHelper,
            onForget = onStartForget
        )
    }

    DeviceDetailsDialogs(
        state = state,
        onConfirmRename = onConfirmRename,
        onDismissRename = onDismissRename,
        onConfirmForget = onConfirmForget,
        onDismissForget = onDismissForget
    )
}

@Composable
private fun DeviceDetailsDialogs(
    state: DeviceDetailsUiState,
    onConfirmRename: (String) -> Unit,
    onDismissRename: () -> Unit,
    onConfirmForget: () -> Unit,
    onDismissForget: () -> Unit
) {
    if (state.showRenameDialog) {
        RenameDeviceDialog(
            initialName = state.displayName,
            onConfirm = onConfirmRename,
            onDismiss = onDismissRename
        )
    }
    if (state.showForgetDialog) {
        ForgetDeviceDialog(
            deviceName = state.displayName,
            onConfirm = onConfirmForget,
            onDismiss = onDismissForget
        )
    }
}

@Composable
private fun DetailsHeaderCard(state: DeviceDetailsUiState, onConnect: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = state.displayName.ifBlank { stringResource(R.string.details_title) },
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = state.modelName ?: stringResource(R.string.devices_unknown_model),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            StatusChip(status = state.status)
            val haptics = rememberVeloCastHaptics()
            Button(
                onClick = {
                    haptics.confirm()
                    onConnect()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(text = stringResource(R.string.action_connect))
            }
        }
    }
}

@Composable
private fun OfflineGuidanceBanner() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(
                text = stringResource(R.string.details_offline_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.details_offline_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun UnresolvedPrepareBanner(count: Int, onReviewChecks: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.details_unresolved_prepare, count),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            val haptics = rememberVeloCastHaptics()
            TextButton(
                onClick = {
                    haptics.confirm()
                    onReviewChecks()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.details_review_checks))
            }
        }
    }
}

@Composable
private fun DetailsMetadataCard(state: DeviceDetailsUiState) {
    val methodText = when (state.method) {
        LaunchMethod.ADB_WIFI -> stringResource(R.string.method_wifi)
        LaunchMethod.ADB_USB -> stringResource(R.string.method_usb)
        LaunchMethod.SHIZUKU -> stringResource(R.string.method_shizuku)
        LaunchMethod.ROOT -> stringResource(R.string.method_root)
    }
    val authAgeText = state.authAgeDays?.let {
        stringResource(R.string.details_auth_age_days, it)
    } ?: stringResource(R.string.details_value_unknown)
    val batteryText = state.batteryPercent?.let {
        stringResource(R.string.details_battery_percent, it)
    } ?: stringResource(R.string.details_value_unknown)
    val hostVersionText = state.hostAppVersion ?: stringResource(R.string.details_value_unknown)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(Spacing.md)) {
            MetadataRow(stringResource(R.string.details_label_method), methodText)
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.xs))
            MetadataRow(
                stringResource(R.string.details_label_last_session),
                formatLastSeenText(state.lastSeenMs)
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.xs))
            MetadataRow(stringResource(R.string.details_label_auth_age), authAgeText)
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.xs))
            MetadataRow(stringResource(R.string.details_label_battery), batteryText)
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.xs))
            MetadataRow(stringResource(R.string.details_label_host_version), hostVersionText)
        }
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsActionsSection(
    fileRecoveryEnabled: Boolean,
    onRecoverFiles: () -> Unit,
    onWake: () -> Unit,
    onEditName: () -> Unit,
    onOpenUnlockHelper: () -> Unit,
    onForget: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    val buttonMod = Modifier.defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        if (fileRecoveryEnabled) {
            OutlinedButton(
                onClick = {
                    haptics.confirm()
                    onRecoverFiles()
                },
                modifier = buttonMod
            ) { Text(text = stringResource(R.string.action_recover_files)) }
        }
        OutlinedButton(
            onClick = {
                haptics.tick()
                onWake()
            },
            modifier = buttonMod
        ) { Text(text = stringResource(R.string.details_action_wake)) }
        OutlinedButton(
            onClick = {
                haptics.tick()
                onEditName()
            },
            modifier = buttonMod
        ) { Text(text = stringResource(R.string.details_action_edit_name)) }
        OutlinedButton(
            onClick = {
                haptics.tick()
                onOpenUnlockHelper()
            },
            modifier = buttonMod
        ) { Text(text = stringResource(R.string.details_action_unlock_helper)) }
        TextButton(
            onClick = {
                haptics.reject()
                onForget()
            },
            colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.error
            ),
            modifier = buttonMod
        ) { Text(text = stringResource(R.string.action_forget_device)) }
    }
}
