package com.mastersoft.velocast.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.NoOpRecoveryTransferNotifier
import com.mastersoft.velocast.RecoveryTransferNotifier
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * ViewModel for unified Material 3 Expressive File & Photo Recovery (`S18A`).
 */
class FileRecoveryViewModel(
    deviceId: String = "",
    private val deviceStore: DeviceStore,
    private val gateway: FileRecoveryGateway,
    private val copyDiagnosticsAction: () -> Unit = {},
    private val recordDiagnosticEvent: (String, String, LogLevel) -> Unit = { _, _, _ -> },
    nowMs: () -> Long = System::currentTimeMillis,
    notifier: RecoveryTransferNotifier = NoOpRecoveryTransferNotifier,
    thumbnailCacheDir: File? = null,
    private val keepAliveIntervalMs: Long = KEEP_ALIVE_INTERVAL_MS,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val disconnectSessionAction: suspend () -> Unit = {}
) : ViewModel() {
    internal sealed interface PendingDestinationAction {
        data object StartBatchCopy : PendingDestinationAction
        data class SaveSingleFile(val item: RecoverableFileItem) : PendingDestinationAction
        data class Backup(val kind: DeviceDataBackupKind) : PendingDestinationAction
    }

    internal enum class LastScanKind { NONE, MEDIA, EXPLORER, TRANSFER }

    private val initialDest = gateway.readSavedDestination()
    private val initialSort = gateway.loadSavedSortPreference()
    private val initialExplorerViewMode = gateway.loadSavedExplorerViewMode()
    private val mutableState = MutableStateFlow(
        FileRecoveryUiState(
            deviceId = deviceId,
            deviceName = deviceStore.get(deviceId)?.displayName.orEmpty(),
            explorerViewMode = initialExplorerViewMode ?: RecoveryViewMode.LIST,
            sortField = initialSort?.first ?: RecoverySortField.NAME,
            sortAscending = initialSort?.second ?: true,
            destinationTreeUri = initialDest?.first,
            destinationLabel = initialDest?.second
        )
    )
    val uiState: StateFlow<FileRecoveryUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<FileRecoveryEvent>(Channel.BUFFERED)
    val events: Flow<FileRecoveryEvent> = eventChannel.receiveAsFlow()

    private val knownExplorerEntries = LinkedHashMap<String, ExplorerEntry>()
    private val thumbCoordinator = ThumbnailFetchCoordinator(
        deviceIdProvider = { mutableState.value.deviceId },
        gateway = gateway,
        isForegroundBusy = {
            val s = mutableState.value
            s.transferPhase == RecoveryTransferPhase.TRANSFERRING ||
                s.isScanningMedia ||
                s.isLoadingExplorer ||
                s.lightbox?.isLoading == true
        },
        onThumbnailReady = { path, bytes ->
            RecoveryMediaReducer.applyThumbnail(mutableState, path, bytes)
        },
        cacheDir = thumbnailCacheDir,
        ioDispatcher = ioDispatcher
    )
    private val transferCoordinator = RecoveryTransferCoordinator(
        scope = viewModelScope,
        deviceIdProvider = { mutableState.value.deviceId },
        gateway = gateway,
        mutableState = mutableState,
        knownExplorerEntries = knownExplorerEntries,
        recordDiagnosticEvent = recordDiagnosticEvent,
        nowMs = nowMs,
        notifier = notifier
    )
    private val opsRunner = RecoveryOperationsRunner(
        scope = viewModelScope,
        gateway = gateway,
        mutableState = mutableState,
        knownExplorerEntries = knownExplorerEntries,
        thumbCoordinator = thumbCoordinator,
        recordDiagnosticEvent = recordDiagnosticEvent
    )

    private var pendingDestAction: PendingDestinationAction? = null
    private var keepAliveJob: Job? = null

    init {
        RecoveryMediaReducer.syncDevices(mutableState, deviceStore.list(), deviceId)
        viewModelScope.launch {
            deviceStore.devices.collect { devices ->
                RecoveryMediaReducer.syncDevices(mutableState, devices, deviceId)
            }
        }
    }

    fun setScreenActive(active: Boolean) {
        keepAliveJob?.cancel()
        keepAliveJob = if (active) {
            viewModelScope.launch {
                while (isActive) {
                    delay(keepAliveIntervalMs)
                    val targetDeviceId = mutableState.value.deviceId
                    if (targetDeviceId.isNotBlank()) {
                        runCatching { gateway.sendKeepAlivePing(targetDeviceId) }
                    }
                }
            }
        } else {
            null
        }
    }

    fun onAction(action: FileRecoveryAction) {
        if (dispatchSyncRecoveryAction(mutableState, action)) {
            persistSyncPreferenceIfNeeded(gateway, mutableState.value, action)
            return
        }
        if (handleNavigationOrDeviceAction(action)) return
        handleTransferOrDestAction(action)
    }

    fun onThumbnailRequested(remotePath: String) {
        val state = mutableState.value
        val folderCover = state.mediaFolders.firstOrNull {
            it.summary.coverItem.remotePath == remotePath
        }
        val albumItem = state.albumItems.firstOrNull { it.item.remotePath == remotePath }
        val explorerRow = state.explorerEntries.firstOrNull {
            it.entry.remotePath == remotePath && !it.entry.isDirectory
        }
        val item = when {
            albumItem != null && albumItem.thumbnail == null -> albumItem.item

            folderCover != null && folderCover.coverThumbnail == null ->
                folderCover.summary.coverItem

            explorerRow != null && explorerRow.thumbnail == null ->
                explorerRow.mediaItemOrNull()

            else -> null
        } ?: return
        viewModelScope.launch { thumbCoordinator.request(item) }
    }

    private fun handleNavigationOrDeviceAction(action: FileRecoveryAction): Boolean {
        var handled = true
        when (action) {
            is FileRecoveryAction.SelectDevice -> switchDevice(action.deviceId)

            is FileRecoveryAction.SetMode -> switchMode(action.mode)

            FileRecoveryAction.LoadFiles -> opsRunner.scanMediaFolders()

            FileRecoveryAction.Refresh -> opsRunner.refreshActiveMode()

            is FileRecoveryAction.OpenAlbum -> opsRunner.openAlbum(action.folderRemotePath)

            is FileRecoveryAction.OpenLightbox -> opsRunner.openLightbox(action.item)

            FileRecoveryAction.DismissLightbox -> opsRunner.cancelLightbox()

            is FileRecoveryAction.OpenExplorerDir ->
                opsRunner.loadExplorerDirectory(action.remotePath)

            FileRecoveryAction.NavigateExplorerUp ->
                explorerParentPath(mutableState.value.explorerPath)?.let(
                    opsRunner::loadExplorerDirectory
                )

            else -> handled = false
        }
        return handled
    }

    private fun handleTransferOrDestAction(action: FileRecoveryAction) {
        when (action) {
            is FileRecoveryAction.SaveSingleFile ->
                startOrPickDestination(PendingDestinationAction.SaveSingleFile(action.item))

            FileRecoveryAction.ConfirmDeviceBackup -> {
                val kind = mutableState.value.pendingBackupConfirmation
                mutableState.update { it.copy(pendingBackupConfirmation = null) }
                if (kind != null) {
                    startOrPickDestination(PendingDestinationAction.Backup(kind))
                }
            }

            is FileRecoveryAction.StartDeviceBackup ->
                startOrPickDestination(PendingDestinationAction.Backup(action.kind))

            FileRecoveryAction.ChooseDestination -> {
                pendingDestAction = null
                eventChannel.trySend(FileRecoveryEvent.LaunchOpenDocumentTree)
            }

            is FileRecoveryAction.DestinationSelected -> {
                gateway.saveDestination(action.treeUri, action.displayName)
                mutableState.update {
                    it.copy(
                        destinationTreeUri = action.treeUri,
                        destinationLabel = action.displayName
                    )
                }
                val pending = pendingDestAction
                pendingDestAction = null
                if (pending != null) runDestinationAction(pending)
            }

            FileRecoveryAction.StartCopy ->
                startOrPickDestination(PendingDestinationAction.StartBatchCopy)

            FileRecoveryAction.PauseRecovery -> transferCoordinator.stopTransfer(cancel = false)

            FileRecoveryAction.CancelRecovery -> transferCoordinator.stopTransfer(cancel = true)

            FileRecoveryAction.ResumeRecovery -> {
                opsRunner.lastFailedOp = LastScanKind.TRANSFER
                transferCoordinator.launch(resumeOnly = true)
            }

            is FileRecoveryAction.ErrorFix -> handleErrorFix(action.action)

            else -> Unit
        }
    }

    private fun switchDevice(targetDeviceId: String) {
        val state = mutableState.value
        if (state.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        if (targetDeviceId == state.deviceId) {
            mutableState.update { it.copy(isDevicePickerOpen = false) }
            return
        }
        opsRunner.cancelAll(clearCaches = true)
        thumbCoordinator.clear()
        transferCoordinator.clearSession()
        knownExplorerEntries.clear()
        RecoveryMediaReducer.selectDevice(mutableState, deviceStore.list(), targetDeviceId)
        if (state.mode == RecoveryMode.ADVANCED) {
            opsRunner.loadExplorerDirectory(FileRecoveryUiState.DEFAULT_EXPLORER_ROOT)
        } else if (state.hasLoadedMedia) {
            opsRunner.scanMediaFolders()
        }
    }

    private fun switchMode(mode: RecoveryMode) {
        val current = mutableState.value
        mutableState.update {
            it.copy(
                mode = mode,
                openAlbumPath = if (mode == RecoveryMode.ADVANCED) null else it.openAlbumPath,
                error = null
            )
        }
        if (mode == RecoveryMode.ADVANCED && !current.hasLoadedExplorer &&
            current.deviceId.isNotBlank()
        ) {
            opsRunner.loadExplorerDirectory(current.explorerPath)
        }
    }

    private fun startOrPickDestination(action: PendingDestinationAction) {
        if (mutableState.value.destinationTreeUri.isNullOrBlank()) {
            pendingDestAction = action
            eventChannel.trySend(FileRecoveryEvent.LaunchOpenDocumentTree)
        } else {
            runDestinationAction(action)
        }
    }

    private fun runDestinationAction(action: PendingDestinationAction) {
        when (action) {
            PendingDestinationAction.StartBatchCopy -> {
                opsRunner.lastFailedOp = LastScanKind.TRANSFER
                transferCoordinator.launch(resumeOnly = false)
            }

            is PendingDestinationAction.SaveSingleFile -> {
                mutableState.update { it.copy(lightbox = null) }
                opsRunner.lastFailedOp = LastScanKind.TRANSFER
                transferCoordinator.launch(resumeOnly = false, explicitSingleItem = action.item)
            }

            is PendingDestinationAction.Backup -> opsRunner.runDeviceBackup(action.kind)
        }
    }

    override fun onCleared() {
        keepAliveJob?.cancel()
        keepAliveJob = null
        opsRunner.cancelAll(clearCaches = true)
        thumbCoordinator.clear()
        transferCoordinator.onCleared()
        super.onCleared()
    }

    private fun handleErrorFix(action: ErrorFixAction) {
        when (action) {
            ErrorFixAction.Retry -> when (opsRunner.lastFailedOp) {
                LastScanKind.MEDIA -> opsRunner.scanMediaFolders()

                LastScanKind.EXPLORER ->
                    opsRunner.loadExplorerDirectory(mutableState.value.explorerPath)

                LastScanKind.TRANSFER ->
                    startOrPickDestination(PendingDestinationAction.StartBatchCopy)

                LastScanKind.NONE -> mutableState.update { it.copy(error = null) }
            }

            ErrorFixAction.ConnectUsb ->
                eventChannel.trySend(FileRecoveryEvent.NavigateToAddDevice(PairingOption.USB))

            ErrorFixAction.OpenAddDevice ->
                eventChannel.trySend(FileRecoveryEvent.NavigateToAddDevice(PairingOption.QR))

            ErrorFixAction.RemoveDevice -> {
                val targetDeviceId = mutableState.value.deviceId
                keepAliveJob?.cancel()
                opsRunner.cancelAll(clearCaches = true)
                thumbCoordinator.clear()
                transferCoordinator.clearSession()
                knownExplorerEntries.clear()
                viewModelScope.launch {
                    runCatching { disconnectSessionAction() }
                    if (targetDeviceId.isNotBlank()) {
                        deviceStore.delete(targetDeviceId)
                    }
                    mutableState.update { it.copy(error = null) }
                    eventChannel.send(FileRecoveryEvent.DeviceRemoved)
                }
            }

            ErrorFixAction.OpenRescueGuide ->
                eventChannel.trySend(FileRecoveryEvent.NavigateToRescueGuide)

            ErrorFixAction.CopyDiagnostics -> {
                copyDiagnosticsAction()
                eventChannel.trySend(FileRecoveryEvent.ShowDiagnosticsCopied)
            }

            else -> Unit
        }
    }

    private companion object {
        const val KEEP_ALIVE_INTERVAL_MS = 8_000L
    }
}

private class RecoveryOperationsRunner(
    private val scope: CoroutineScope,
    private val gateway: FileRecoveryGateway,
    private val mutableState: MutableStateFlow<FileRecoveryUiState>,
    private val knownExplorerEntries: MutableMap<String, ExplorerEntry>,
    private val thumbCoordinator: ThumbnailFetchCoordinator,
    private val recordDiagnosticEvent: (String, String, LogLevel) -> Unit
) {
    private val dirSizeCoordinator = DirectorySizeCoordinator(gateway, mutableState)
    private var scanJob: Job? = null
    private var explorerJob: Job? = null
    private var directorySizeJob: Job? = null
    private var lightboxJob: Job? = null
    private var backupJob: Job? = null

    var lastFailedOp = FileRecoveryViewModel.LastScanKind.NONE

    fun cancelAll(clearCaches: Boolean = false) {
        scanJob?.cancel()
        explorerJob?.cancel()
        directorySizeJob?.cancel()
        lightboxJob?.cancel()
        backupJob?.cancel()
        if (clearCaches) dirSizeCoordinator.clear()
    }

    fun cancelLightbox() {
        lightboxJob?.cancel()
        mutableState.update { it.copy(lightbox = null) }
    }

    fun refreshActiveMode() {
        thumbCoordinator.clear()
        dirSizeCoordinator.clear()
        if (mutableState.value.mode == RecoveryMode.ADVANCED) {
            loadExplorerDirectory(mutableState.value.explorerPath)
        } else {
            scanMediaFolders()
        }
    }

    fun scanMediaFolders() {
        val targetDeviceId = mutableState.value.deviceId
        if (targetDeviceId.isBlank()) return
        scanJob?.cancel()
        RecoveryMediaReducer.beginMediaScan(mutableState)
        scanJob = scope.launch {
            try {
                val folders = gateway.scanMediaFolders(targetDeviceId)
                RecoveryMediaReducer.finishMediaScan(
                    mutableState = mutableState,
                    folders = folders,
                    thumbnailProvider = { path -> thumbCoordinator.get(targetDeviceId, path) }
                )
                recordDiagnosticEvent(
                    "RECOVERY_SCAN",
                    "Discovered ${folders.size} media folder(s)",
                    LogLevel.Info
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AdbClientException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.MEDIA, e)
            } catch (e: IOException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.MEDIA, e)
            } catch (e: SecurityException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.MEDIA, e)
            } catch (e: IllegalStateException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.MEDIA, e)
            }
        }
    }

    fun openAlbum(folderRemotePath: String) {
        val state = mutableState.value
        val folder = state.mediaFolders.firstOrNull {
            it.summary.remotePath == folderRemotePath
        }?.summary
        if (folder != null) {
            if (folder.items.isNotEmpty()) {
                RecoveryMediaReducer.openAlbum(
                    mutableState = mutableState,
                    folder = folder,
                    items = folder.items,
                    thumbnailProvider = { path -> thumbCoordinator.get(state.deviceId, path) }
                )
            } else {
                fetchAndOpenAlbum(state.deviceId, folder)
            }
        }
    }

    private fun fetchAndOpenAlbum(targetDeviceId: String, folder: MediaFolderSummary) {
        scanJob?.cancel()
        scanJob = scope.launch {
            try {
                val items = gateway.listFolderFilesRecursive(targetDeviceId, folder.remotePath)
                    .filter {
                        it.mediaKind == RecoverableMediaKind.IMAGE ||
                            it.mediaKind == RecoverableMediaKind.VIDEO
                    }
                RecoveryMediaReducer.openAlbum(
                    mutableState = mutableState,
                    folder = folder,
                    items = items,
                    thumbnailProvider = { path -> thumbCoordinator.get(targetDeviceId, path) }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AdbClientException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.MEDIA, e)
            } catch (e: IOException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.MEDIA, e)
            }
        }
    }

    fun openLightbox(item: RecoverableFileItem) {
        val fallback = mutableState.value.albumItems.firstOrNull {
            it.item.remotePath == item.remotePath
        }?.thumbnail ?: mutableState.value.explorerEntries.firstOrNull {
            it.entry.remotePath == item.remotePath
        }?.thumbnail
        mutableState.update {
            it.copy(
                lightbox = LightboxPreviewUi(
                    item = item,
                    fallbackThumbnail = fallback,
                    previewBytes = null,
                    isLoading = true
                )
            )
        }
        val targetDeviceId = mutableState.value.deviceId
        lightboxJob?.cancel()
        lightboxJob = scope.launch {
            val highRes = runCatching { gateway.fetchFullPreview(targetDeviceId, item) }.getOrNull()
            mutableState.update { s ->
                val current = s.lightbox
                if (current != null && current.item.remotePath == item.remotePath) {
                    val wrapped = highRes?.takeIf { it.isNotEmpty() }?.let(::ThumbnailBytes)
                    s.copy(lightbox = current.copy(previewBytes = wrapped, isLoading = false))
                } else {
                    s
                }
            }
        }
    }

    fun loadExplorerDirectory(targetPath: String) {
        val targetDeviceId = mutableState.value.deviceId
        if (targetDeviceId.isBlank()) return
        explorerJob?.cancel()
        directorySizeJob?.cancel()
        RecoveryExplorerReducer.beginExplorerLoad(mutableState, targetPath)
        explorerJob = scope.launch {
            try {
                val entries = gateway.listDirectory(targetDeviceId, targetPath)
                entries.forEach { knownExplorerEntries[it.remotePath] = it }
                RecoveryExplorerReducer.finishExplorerLoad(
                    mutableState = mutableState,
                    targetPath = targetPath,
                    entries = entries,
                    directoryUsageProvider = { path ->
                        dirSizeCoordinator.getCached(targetDeviceId, path)
                    },
                    thumbnailProvider = { path -> thumbCoordinator.get(targetDeviceId, path) }
                )
                val uncachedDirs = entries.filter {
                    it.isDirectory &&
                        dirSizeCoordinator.getCached(targetDeviceId, it.remotePath) == null
                }
                if (uncachedDirs.isNotEmpty()) {
                    directorySizeJob = dirSizeCoordinator.launchMeasure(
                        scope = scope,
                        deviceId = targetDeviceId,
                        dirPath = targetPath,
                        directories = uncachedDirs
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AdbClientException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.EXPLORER, e)
            } catch (e: IOException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.EXPLORER, e)
            } catch (e: SecurityException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.EXPLORER, e)
            } catch (e: IllegalStateException) {
                onOpFailed(FileRecoveryViewModel.LastScanKind.EXPLORER, e)
            }
        }
    }

    fun runDeviceBackup(kind: DeviceDataBackupKind) {
        val state = mutableState.value
        val destUri = state.destinationTreeUri
        val targetDeviceId = state.deviceId
        if (destUri != null && targetDeviceId.isNotBlank()) {
            setBackupStatus(mutableState, kind, DeviceBackupStatusUi.Running)
            mutableState.update { it.copy(backupBannerKind = null, error = null) }
            backupJob?.cancel()
            backupJob = scope.launch {
                executeBackup(targetDeviceId, kind, destUri)
            }
        }
    }

    private suspend fun executeBackup(
        targetDeviceId: String,
        kind: DeviceDataBackupKind,
        destUri: String
    ) {
        try {
            val res = gateway.exportDeviceBackup(targetDeviceId, kind, destUri)
            setBackupStatus(mutableState, kind, DeviceBackupStatusUi.Completed(res))
            if (res.partialRestricted) {
                mutableState.update { it.copy(backupBannerKind = kind) }
            }
            recordDiagnosticEvent(
                "RECOVERY_BACKUP",
                "Backup ${kind.name} exported ${res.primaryCount} primary item(s)",
                LogLevel.Info
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: DeviceDataBackupRestrictedException) {
            setBackupStatus(mutableState, kind, DeviceBackupStatusUi.Restricted)
            mutableState.update { it.copy(backupBannerKind = kind) }
            recordDiagnosticEvent(
                "RECOVERY_BACKUP",
                "Backup ${kind.name} restricted by device firmware",
                LogLevel.Warning
            )
        } catch (e: AdbClientException) {
            setBackupStatus(mutableState, kind, DeviceBackupStatusUi.Failed)
            onOpFailed(FileRecoveryViewModel.LastScanKind.NONE, e)
        } catch (e: IOException) {
            setBackupStatus(mutableState, kind, DeviceBackupStatusUi.Failed)
            onOpFailed(FileRecoveryViewModel.LastScanKind.NONE, e)
        }
    }

    private fun onOpFailed(op: FileRecoveryViewModel.LastScanKind, e: Throwable) {
        lastFailedOp = op
        val mapped = RecoveryErrorMapper.map(e)
        recordDiagnosticEvent(
            "RECOVERY_ERROR",
            "Recovery op failed: ${mapped.details ?: "error"}",
            LogLevel.Error
        )
        mutableState.update {
            it.copy(
                isScanningMedia = false,
                isLoadingExplorer = false,
                transferPhase = if (op == FileRecoveryViewModel.LastScanKind.TRANSFER) {
                    RecoveryTransferPhase.ERROR
                } else {
                    it.transferPhase
                },
                error = mapped
            )
        }
    }
}

private fun setBackupStatus(
    mutableState: MutableStateFlow<FileRecoveryUiState>,
    kind: DeviceDataBackupKind,
    status: DeviceBackupStatusUi
) {
    mutableState.update {
        when (kind) {
            DeviceDataBackupKind.CONTACTS -> it.copy(contactsBackupState = status)
            DeviceDataBackupKind.SMS_AND_CALLS -> it.copy(smsCallsBackupState = status)
        }
    }
}

private fun persistSyncPreferenceIfNeeded(
    gateway: FileRecoveryGateway,
    state: FileRecoveryUiState,
    action: FileRecoveryAction
) {
    when (action) {
        is FileRecoveryAction.SetSortField,
        is FileRecoveryAction.SetSortAscending ->
            gateway.saveSortPreference(state.sortField, state.sortAscending)

        FileRecoveryAction.ToggleExplorerViewMode ->
            gateway.saveExplorerViewMode(state.explorerViewMode)

        else -> Unit
    }
}
