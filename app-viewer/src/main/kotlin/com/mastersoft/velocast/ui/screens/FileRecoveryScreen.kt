package com.mastersoft.velocast.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.VeloCastViewerApplication
import com.mastersoft.velocast.designsystem.components.EmptyState
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.AndroidSafRecoveryDestinationFactory
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryEvent
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryViewModel
import com.mastersoft.velocast.ui.viewmodel.RecoveryMode
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.ThumbnailBytes
import com.mastersoft.velocast.ui.viewmodel.resolveRecoveryBackAction

private const val SCROLL_TOP_TOLERANCE_PX = 8
private const val SCROLL_HIDE_THRESHOLD_PX = 12

/** Stateful File & Photo Recovery destination wired to [FileRecoveryViewModel] and SAF (`S18A`). */
@Composable
fun FileRecoveryScreen(
    viewModel: FileRecoveryViewModel,
    onNavigateToRescueGuide: () -> Unit,
    onNavigateToAddDevice: (PairingOption) -> Unit,
    onShowDiagnosticsCopied: () -> Unit,
    modifier: Modifier = Modifier,
    onReturnToDevices: () -> Unit = {},
    onDeviceRemoved: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    DisposableEffect(context, viewModel) {
        val app = context.applicationContext as? VeloCastViewerApplication
        app?.setFileRecoveryWifiActive(true)
        viewModel.setScreenActive(true)
        onDispose {
            viewModel.setScreenActive(false)
            app?.setFileRecoveryWifiActive(false)
        }
    }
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

                FileRecoveryEvent.DeviceRemoved -> {
                    onDeviceRemoved()
                    onReturnToDevices()
                }
            }
        }
    }

    var pendingDiscardAction by remember { mutableStateOf<FileRecoveryAction?>(null) }
    val backAction = resolveRecoveryBackAction(state)
    BackHandler(enabled = backAction != null) {
        when (backAction) {
            FileRecoveryAction.DiscardExplorerSelection,
            FileRecoveryAction.DiscardFolderSelection -> pendingDiscardAction = backAction

            null -> Unit

            else -> viewModel.onAction(backAction)
        }
    }

    FileRecoveryContent(state, viewModel::onAction, viewModel::onThumbnailRequested, modifier)

    val discardAction = pendingDiscardAction
    if (discardAction != null && state.activeSelectionCount > 0) {
        DiscardSelectionWarningDialog(
            selectedCount = state.activeSelectionCount,
            onKeep = { pendingDiscardAction = null },
            onDiscard = {
                pendingDiscardAction = null
                viewModel.onAction(discardAction)
            }
        )
    }
}

/** Stateless unified Material 3 Expressive File & Photo Rescue content (`S18A`). */
@Composable
fun FileRecoveryContent(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val mediaGridState = rememberLazyGridState()
    val mediaListState = rememberLazyListState()
    val advancedListState = rememberLazyListState()
    val advancedGridState = rememberLazyGridState()
    val modeSwitchVisible = rememberModeSwitchVisible(
        mode = state.mode,
        viewMode = state.viewMode,
        explorerViewMode = state.explorerViewMode,
        hasLoadedMedia = state.hasLoadedMedia,
        isAlbumOpen = state.openAlbumPath != null,
        mediaGridState = mediaGridState,
        mediaListState = mediaListState,
        advancedListState = advancedListState,
        advancedGridState = advancedGridState
    )
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    LaunchedEffect(state.error) {
        if (state.error != null) haptics.reject()
    }
    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (state.openAlbumPath == null) {
                RecoveryTopHeader(state = state, onAction = onAction)
                RecoveryModeSwitch(
                    mode = state.mode,
                    onSelectMode = { onAction(FileRecoveryAction.SetMode(it)) },
                    visible = modeSwitchVisible
                )
            }
            RecoveryStatusBanner(state = state, onAction = onAction)
            RecoveryBodySwitch(
                state = state,
                onAction = onAction,
                onThumbnailRequested = onThumbnailRequested,
                mediaGridState = mediaGridState,
                mediaListState = mediaListState,
                advancedListState = advancedListState,
                advancedGridState = advancedGridState,
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        }
        RecoveryFloatingDock(
            state = state,
            onAction = onAction,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(
                    start = Spacing.md,
                    top = Spacing.md,
                    end = Spacing.md,
                    bottom = Spacing.md + bottomOverlayPadding
                )
        )
        RecoveryLightboxSlot(state = state, onAction = onAction)
    }
    FileRecoveryModalSheets(state = state, onAction = onAction)
}

@Composable
private fun RecoveryLightboxSlot(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit
) {
    state.lightbox?.let { lightbox ->
        val isSelected = if (state.mode == RecoveryMode.ADVANCED) {
            state.explorerEntries.any {
                it.entry.remotePath == lightbox.item.remotePath && it.isSelected
            }
        } else {
            state.albumItems.any {
                it.item.remotePath == lightbox.item.remotePath && it.isSelected
            }
        }
        GalleryLightboxOverlay(
            lightbox = lightbox,
            isSelected = isSelected,
            onToggleSelect = {
                val action = if (state.mode == RecoveryMode.ADVANCED) {
                    FileRecoveryAction.ToggleExplorerSelection(lightbox.item.remotePath)
                } else {
                    FileRecoveryAction.TogglePhotoSelection(lightbox.item.remotePath)
                }
                onAction(action)
            },
            onAction = onAction
        )
    }
}

@Composable
private fun rememberModeSwitchVisible(
    mode: RecoveryMode,
    viewMode: RecoveryViewMode,
    explorerViewMode: RecoveryViewMode,
    hasLoadedMedia: Boolean,
    isAlbumOpen: Boolean,
    mediaGridState: LazyGridState,
    mediaListState: LazyListState,
    advancedListState: LazyListState,
    advancedGridState: LazyGridState
): Boolean {
    var visible by remember(mode, viewMode, explorerViewMode, isAlbumOpen) { mutableStateOf(true) }
    LaunchedEffect(mode, viewMode, explorerViewMode, hasLoadedMedia, isAlbumOpen) {
        if (isAlbumOpen) {
            visible = true
            return@LaunchedEffect
        }
        var anchorIndex = 0
        var anchorOffset = 0
        snapshotFlow {
            readActiveScrollPosition(
                mode = mode,
                viewMode = viewMode,
                explorerViewMode = explorerViewMode,
                hasLoadedMedia = hasLoadedMedia,
                mediaGridState = mediaGridState,
                mediaListState = mediaListState,
                advancedListState = advancedListState,
                advancedGridState = advancedGridState
            )
        }.collect { (index, offset) ->
            if (index == 0 && offset <= SCROLL_TOP_TOLERANCE_PX) {
                visible = true
                anchorIndex = index
                anchorOffset = offset
            } else {
                val movedDown = index > anchorIndex ||
                    (index == anchorIndex && offset - anchorOffset > SCROLL_HIDE_THRESHOLD_PX)
                val movedUp = index < anchorIndex ||
                    (index == anchorIndex && anchorOffset - offset > SCROLL_HIDE_THRESHOLD_PX)
                if (movedDown) {
                    visible = false
                    anchorIndex = index
                    anchorOffset = offset
                } else if (movedUp) {
                    visible = true
                    anchorIndex = index
                    anchorOffset = offset
                }
            }
        }
    }
    return visible
}

private fun readActiveScrollPosition(
    mode: RecoveryMode,
    viewMode: RecoveryViewMode,
    explorerViewMode: RecoveryViewMode,
    hasLoadedMedia: Boolean,
    mediaGridState: LazyGridState,
    mediaListState: LazyListState,
    advancedListState: LazyListState,
    advancedGridState: LazyGridState
): Pair<Int, Int> = when {
    mode == RecoveryMode.ADVANCED && explorerViewMode == RecoveryViewMode.GRID ->
        advancedGridState.firstVisibleItemIndex to advancedGridState.firstVisibleItemScrollOffset

    mode == RecoveryMode.ADVANCED ->
        advancedListState.firstVisibleItemIndex to advancedListState.firstVisibleItemScrollOffset

    hasLoadedMedia && viewMode == RecoveryViewMode.GRID ->
        mediaGridState.firstVisibleItemIndex to mediaGridState.firstVisibleItemScrollOffset

    hasLoadedMedia ->
        mediaListState.firstVisibleItemIndex to mediaListState.firstVisibleItemScrollOffset

    else -> 0 to 0
}

@Composable
private fun RecoveryBodySwitch(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    mediaGridState: LazyGridState,
    mediaListState: LazyListState,
    advancedListState: LazyListState,
    advancedGridState: LazyGridState,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        when {
            state.isBusyScanning -> Box(modifier = Modifier.fillMaxSize())

            state.mode == RecoveryMode.MEDIA -> MediaModeBody(
                state = state,
                onAction = onAction,
                onThumbnailRequested = onThumbnailRequested,
                mediaGridState = mediaGridState,
                mediaListState = mediaListState
            )

            state.pairedDevices.isEmpty() && state.deviceId.isBlank() -> CenteredEmptyNotice(
                message = stringResource(R.string.file_recovery_no_devices_empty),
                actionLabel = stringResource(R.string.devices_add_button),
                onAction = { onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.OpenAddDevice)) }
            )

            else -> RecoveryAdvancedContent(
                state = state,
                onAction = onAction,
                onThumbnailRequested = onThumbnailRequested,
                listState = advancedListState,
                gridState = advancedGridState
            )
        }
    }
}

@Composable
private fun MediaModeBody(
    state: FileRecoveryUiState,
    onAction: (FileRecoveryAction) -> Unit,
    onThumbnailRequested: (String) -> Unit,
    mediaGridState: LazyGridState,
    mediaListState: LazyListState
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
            onThumbnailRequested = onThumbnailRequested,
            gridState = mediaGridState,
            listState = mediaListState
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
    state.pendingBackupConfirmation?.let { backupKind ->
        BackupConfirmationDialog(
            kind = backupKind,
            destinationLabel = state.destinationLabel,
            onConfirm = { onAction(FileRecoveryAction.ConfirmDeviceBackup) },
            onDismiss = { onAction(FileRecoveryAction.DismissBackupConfirmation) }
        )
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

@Composable
internal fun ExplorerEntryLeadingVisual(
    isDirectory: Boolean,
    thumbnail: ThumbnailBytes?,
    thumbSize: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp
) {
    val thumbBitmap = if (!isDirectory) rememberDecodedBitmap(thumbnail) else null
    if (thumbBitmap != null) {
        Image(
            bitmap = thumbBitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(thumbSize).clip(MaterialTheme.shapes.small)
        )
    } else {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = if (isDirectory) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            contentColor = if (isDirectory) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(thumbSize)
        ) {
            Box(contentAlignment = Alignment.Center) {
                val iconRes = if (isDirectory) R.drawable.ic_folder else R.drawable.ic_file
                Icon(painterResource(iconRes), null, Modifier.size(iconSize))
            }
        }
    }
}
