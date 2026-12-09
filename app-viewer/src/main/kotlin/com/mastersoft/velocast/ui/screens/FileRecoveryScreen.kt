package com.mastersoft.velocast.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.EmptyState
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.AndroidSafRecoveryDestinationFactory
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryEvent
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryViewModel
import com.mastersoft.velocast.ui.viewmodel.RecoveryMode
import com.mastersoft.velocast.ui.viewmodel.explorerParentPath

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

    val canNavigateBackInternally = state.lightbox != null ||
        state.openAlbumPath != null ||
        (state.mode == RecoveryMode.ADVANCED && explorerParentPath(state.explorerPath) != null)
    BackHandler(enabled = canNavigateBackInternally) {
        when {
            state.lightbox != null -> viewModel.onAction(FileRecoveryAction.DismissLightbox)
            state.openAlbumPath != null -> viewModel.onAction(FileRecoveryAction.CloseAlbum)
            else -> viewModel.onAction(FileRecoveryAction.NavigateExplorerUp)
        }
    }

    FileRecoveryContent(
        state = state,
        onAction = viewModel::onAction,
        onThumbnailRequested = viewModel::onThumbnailRequested,
        modifier = modifier
    )
}

/** Stateless unified Material 3 Expressive File & Photo Rescue content (`S18A`). */
@Composable
fun FileRecoveryContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (state.openAlbumPath == null) {
                RecoveryTopHeader(state = state, onAction = onAction)
                RecoveryModeSwitch(
                    mode = state.mode,
                    onSelectMode = { onAction(FileRecoveryAction.SetMode(it)) }
                )
            }
            RecoveryStatusBanner(state = state, onAction = onAction)
            RecoveryBodySwitch(
                state = state,
                onAction = onAction,
                onThumbnailRequested = onThumbnailRequested,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }
        RecoveryFloatingDock(
            state = state,
            onAction = onAction,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(Spacing.md)
        )
        state.lightbox?.let { lightbox ->
            val isSelected = state.albumItems.any {
                it.item.remotePath == lightbox.item.remotePath && it.isSelected
            }
            GalleryLightboxOverlay(
                lightbox = lightbox,
                isSelected = isSelected,
                onAction = onAction
            )
        }
    }
    FileRecoveryModalSheets(state = state, onAction = onAction)
}

@Composable
private fun RecoveryBodySwitch(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        when {
            state.isBusyScanning -> Box(modifier = Modifier.fillMaxSize())

            state.mode == RecoveryMode.MEDIA -> MediaModeBody(state, onAction, onThumbnailRequested)

            state.pairedDevices.isEmpty() && state.deviceId.isBlank() -> CenteredEmptyNotice(
                message = stringResource(R.string.file_recovery_no_devices_empty),
                actionLabel = stringResource(R.string.devices_add_button),
                onAction = { onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.OpenAddDevice)) }
            )

            else -> RecoveryAdvancedContent(
                state = state,
                onAction = onAction,
                onThumbnailRequested = onThumbnailRequested
            )
        }
    }
}

@Composable
private fun MediaModeBody(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit
) {
    when {
        state.openAlbumPath != null -> RecoveryAlbumDrilldownContent(
            state = state,
            onAction = onAction,
            onThumbnailRequested = onThumbnailRequested
        )

        !state.hasLoadedMedia -> RecoverySetupCard(state = state, onAction = onAction)

        state.mediaFolders.isEmpty() -> CenteredEmptyNotice(
            message = stringResource(R.string.file_recovery_empty_preset),
            actionLabel = stringResource(R.string.file_recovery_refresh_cd),
            onAction = { onAction(FileRecoveryAction.Refresh) }
        )

        else -> RecoveryMediaAlbumsContent(
            state = state,
            onAction = onAction,
            onThumbnailRequested = onThumbnailRequested
        )
    }
}

@Composable
private fun CenteredEmptyNotice(message: String, actionLabel: String, onAction: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().padding(Spacing.md),
        contentAlignment = Alignment.Center
    ) {
        EmptyState(message = message, actionLabel = actionLabel, onActionClick = onAction)
    }
}

@Composable
private fun FileRecoveryModalSheets(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    if (state.isDevicePickerOpen) {
        DevicePickerBottomSheet(
            devices = state.pairedDevices,
            onSelectDevice = { onAction(FileRecoveryAction.SelectDevice(it)) },
            onDismiss = { onAction(FileRecoveryAction.DismissDevicePicker) }
        )
    }
    if (state.isSortSheetOpen) {
        SortOptionsBottomSheet(
            sortField = state.sortField,
            sortAscending = state.sortAscending,
            onSelectField = { onAction(FileRecoveryAction.SetSortField(it)) },
            onSelectAscending = { onAction(FileRecoveryAction.SetSortAscending(it)) },
            onDismiss = { onAction(FileRecoveryAction.DismissSortSheet) }
        )
    }
    if (state.isTransferSheetOpen) {
        LiveTransferBottomSheet(state = state, onAction = onAction)
    }
}

@Composable
private fun RecoveryStatusBanner(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    if (state.isBusyScanning) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(
                text = stringResource(R.string.file_recovery_scanning),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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
