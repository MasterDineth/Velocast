package com.mastersoft.velocast.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.EmptyState
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.AndroidSafRecoveryDestinationFactory
import com.mastersoft.velocast.ui.viewmodel.FileItemTransferStatus
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryEvent
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryViewModel
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.RescuePreset
import com.mastersoft.velocast.ui.viewmodel.formatByteSize

/** Stateful File & Photo Recovery destination wired to [FileRecoveryViewModel] and SAF (`S18A`). */
@Composable
fun FileRecoveryScreen(
    viewModel: FileRecoveryViewModel,
    onNavigateToRescueGuide: () -> Unit,
    onNavigateToAddDevice: (PairingOption) -> Unit,
    onShowDiagnosticsCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val folderPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            val label = AndroidSafRecoveryDestinationFactory.resolveTreeDisplayName(context, uri)
            viewModel.onAction(FileRecoveryAction.DestinationSelected(uri.toString(), label))
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                FileRecoveryEvent.LaunchOpenDocumentTree -> folderPickerLauncher.launch(null)
                FileRecoveryEvent.NavigateToRescueGuide -> onNavigateToRescueGuide()
                is FileRecoveryEvent.NavigateToAddDevice -> onNavigateToAddDevice(event.option)
                FileRecoveryEvent.ShowDiagnosticsCopied -> onShowDiagnosticsCopied()
            }
        }
    }

    FileRecoveryContent(
        state = state,
        onAction = viewModel::onAction,
        onThumbnailRequested = viewModel::onThumbnailRequested,
        modifier = modifier
    )
}

/** Stateless Style A Expressive Gallery content for File & Photo Recovery (`S18A`). */
@Composable
fun FileRecoveryContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            RecoveryTopHeader(state = state, onAction = onAction)
            RecoveryPresetsStrip(
                activePreset = state.activePreset,
                presetTotalBytes = state.presetTotalBytes,
                enabled = !state.isScanning &&
                    state.transferPhase != RecoveryTransferPhase.TRANSFERRING,
                onSelectPreset = { onAction(FileRecoveryAction.SelectPreset(it)) }
            )
            RecoveryStatusRow(state = state, onAction = onAction)
            if (state.items.isNotEmpty()) {
                RecoveryToolbar(state = state, onAction = onAction)
                RecoveryFilterRow(state = state, onAction = onAction)
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                RecoveryBodyContent(state, onAction, onThumbnailRequested)
            }
        }

        RecoveryFloatingFab(
            state = state,
            onAction = onAction,
            modifier = Modifier.align(Alignment.BottomCenter).padding(Spacing.md)
        )
    }

    if (state.isDevicePickerOpen) {
        DevicePickerBottomSheet(
            devices = state.pairedDevices,
            onSelectDevice = { onAction(FileRecoveryAction.SelectDevice(it)) },
            onDismiss = { onAction(FileRecoveryAction.DismissDevicePicker) }
        )
    }

    if (state.isTransferSheetOpen) {
        LiveTransferBottomSheet(state = state, onAction = onAction)
    }
}

@Composable
private fun RecoveryStatusRow(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    if (state.isScanning) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(
                text = stringResource(R.string.file_recovery_scanning),
                style = MaterialTheme.typography.bodyMedium
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
    if (state.error != null && !state.isTransferSheetOpen) {
        Box(modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs)) {
            ViewerErrorPanel(
                error = state.error,
                onFixAction = { onAction(FileRecoveryAction.ErrorFix(it)) },
                onCopyDiagnostics = {
                    onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.CopyDiagnostics))
                }
            )
        }
    }
}

@Composable
private fun RecoveryBodyContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit
) {
    when {
        state.isScanning -> Box(modifier = Modifier.fillMaxSize())

        state.visibleSections.isEmpty() -> RecoveryEmptyBody(state = state, onAction = onAction)

        state.viewMode == RecoveryViewMode.GRID -> RecoveryDateGroupedGrid(
            sections = state.visibleSections,
            onToggleSelection = { onAction(FileRecoveryAction.ToggleSelection(it)) },
            onToggleGroupSelection = { onAction(FileRecoveryAction.ToggleGroupSelection(it)) },
            onThumbnailRequested = onThumbnailRequested
        )

        else -> RecoveryDateGroupedList(
            sections = state.visibleSections,
            onToggleSelection = { onAction(FileRecoveryAction.ToggleSelection(it)) },
            onToggleGroupSelection = { onAction(FileRecoveryAction.ToggleGroupSelection(it)) },
            onThumbnailRequested = onThumbnailRequested
        )
    }
}

@Composable
private fun RecoveryEmptyBody(state: FileRecoveryUiState, onAction: (FileRecoveryAction) -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(Spacing.md),
        contentAlignment = Alignment.Center
    ) {
        when {
            state.pairedDevices.isEmpty() && state.deviceId.isBlank() -> EmptyState(
                message = stringResource(R.string.file_recovery_no_devices_empty),
                actionLabel = stringResource(R.string.devices_add_button),
                onActionClick = {
                    onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.OpenAddDevice))
                }
            )

            state.items.isNotEmpty() -> EmptyState(
                message = stringResource(R.string.file_recovery_empty_filtered),
                actionLabel = stringResource(R.string.file_recovery_clear_filters),
                onActionClick = { onAction(FileRecoveryAction.ResetFilters) }
            )

            else -> EmptyState(
                message = stringResource(
                    if (state.activePreset == null) {
                        R.string.file_recovery_empty_initial
                    } else {
                        R.string.file_recovery_empty_preset
                    }
                ),
                actionLabel = stringResource(R.string.file_recovery_preset_photos_title),
                onActionClick = {
                    onAction(FileRecoveryAction.SelectPreset(RescuePreset.PHOTOS_AND_VIDEOS))
                }
            )
        }
    }
}

@Composable
private fun RecoveryFloatingFab(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val showFab = !state.isScanning &&
        (state.selectedCount > 0 || state.transferPhase == RecoveryTransferPhase.TRANSFERRING)
    AnimatedVisibility(
        visible = showFab,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = modifier
    ) {
        val label = when {
            state.transferPhase == RecoveryTransferPhase.TRANSFERRING -> stringResource(
                R.string.file_recovery_transfer_active_chip,
                state.progress.completedFiles,
                state.progress.totalFiles
            )

            state.canResumeRecovery -> {
                val remaining = state.items.count {
                    it.isSelected && it.transferStatus !is FileItemTransferStatus.Completed
                }
                stringResource(R.string.file_recovery_resume_action, remaining)
            }

            else -> stringResource(
                R.string.file_recovery_start_action,
                state.selectedCount,
                formatByteSize(state.totalSelectedSizeBytes)
            )
        }
        ExtendedFloatingActionButton(
            onClick = {
                when {
                    state.transferPhase == RecoveryTransferPhase.TRANSFERRING ->
                        onAction(FileRecoveryAction.OpenTransferSheet)

                    state.canResumeRecovery -> onAction(FileRecoveryAction.ResumeRecovery)

                    else -> onAction(FileRecoveryAction.StartRecovery)
                }
            },
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ic_download),
                    contentDescription = null
                )
            },
            text = { Text(text = label, fontWeight = FontWeight.SemiBold) },
            modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
        )
    }
}
