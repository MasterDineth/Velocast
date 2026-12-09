package com.mastersoft.velocast.ui.viewmodel

import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbDirectoryUsage
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.SecretRedactor
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal object RecoveryMediaReducer {
    fun syncDevices(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        devices: List<Device>,
        preferredDeviceId: String
    ) {
        mutableState.update { state ->
            val resolvedId = RecoveryDeviceSync.resolveSelectedDeviceId(
                currentId = state.deviceId,
                preferredId = preferredDeviceId,
                devices = devices
            )
            RecoveryDeviceSync.applyDeviceList(state, devices, resolvedId)
        }
    }

    fun selectDevice(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        devices: List<Device>,
        deviceId: String
    ) {
        mutableState.update { state ->
            RecoveryDeviceSync.applyDeviceList(state, devices, deviceId).copy(
                isDevicePickerOpen = false,
                hasLoadedMedia = false,
                isScanningMedia = false,
                mediaFolders = emptyList(),
                totalMediaItemCount = 0,
                totalMediaBytes = 0L,
                selectedFolderCount = 0,
                selectedFolderItemCount = 0,
                selectedFolderBytes = 0L,
                openAlbumPath = null,
                openAlbumTitle = "",
                albumItems = emptyList(),
                selectedMediaItems = emptyMap(),
                selectedPhotoCount = 0,
                selectedPhotoBytes = 0L,
                lightbox = null,
                explorerPath = FileRecoveryUiState.DEFAULT_EXPLORER_ROOT,
                hasLoadedExplorer = false,
                isLoadingExplorer = false,
                explorerEntries = emptyList(),
                selectedExplorerPaths = emptySet(),
                contactsBackupState = DeviceBackupStatusUi.Idle,
                smsCallsBackupState = DeviceBackupStatusUi.Idle,
                pendingBackupConfirmation = null,
                backupBannerKind = null,
                transferPhase = RecoveryTransferPhase.IDLE,
                isTransferSheetOpen = false,
                progress = RecoveryProgressUi(),
                error = null
            )
        }
    }

    fun beginMediaScan(mutableState: MutableStateFlow<FileRecoveryUiState>) {
        mutableState.update {
            it.copy(
                isScanningMedia = true,
                openAlbumPath = null,
                albumItems = emptyList(),
                selectedMediaItems = emptyMap(),
                selectedPhotoCount = 0,
                selectedPhotoBytes = 0L,
                lightbox = null,
                error = null
            )
        }
    }

    fun finishMediaScan(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        folders: List<MediaFolderSummary>,
        thumbnailProvider: (String) -> ThumbnailBytes? = { null }
    ) {
        mutableState.update { state ->
            val existingThumbs = state.mediaFolders.associate {
                it.summary.coverItem.remotePath to it.coverThumbnail
            }
            val uiFolders = folders.map { summary ->
                val coverPath = summary.coverItem.remotePath
                MediaFolderUi(
                    summary = summary,
                    isSelected = false,
                    coverThumbnail = existingThumbs[coverPath] ?: thumbnailProvider(coverPath)
                )
            }
            RecoverySorter.recomputeAll(
                state.copy(
                    hasLoadedMedia = true,
                    isScanningMedia = false,
                    mediaFolders = uiFolders,
                    error = null
                )
            )
        }
    }

    fun toggleFolderSelection(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        folderRemotePath: String
    ) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val updated = state.mediaFolders.map { folder ->
                if (folder.summary.remotePath == folderRemotePath) {
                    folder.copy(isSelected = !folder.isSelected)
                } else {
                    folder
                }
            }
            RecoverySorter.recomputeAll(state.copy(mediaFolders = updated))
        }
    }

    fun setAllFoldersSelected(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        selected: Boolean
    ) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val updated = state.mediaFolders.map { it.copy(isSelected = selected) }
            RecoverySorter.recomputeAll(state.copy(mediaFolders = updated))
        }
    }

    fun discardAllMediaSelection(mutableState: MutableStateFlow<FileRecoveryUiState>) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val updatedFolders = state.mediaFolders.map { it.copy(isSelected = false) }
            val updatedAlbum = state.albumItems.map { it.copy(isSelected = false) }
            RecoverySorter.recomputeAll(
                state.copy(
                    mediaFolders = updatedFolders,
                    albumItems = updatedAlbum,
                    selectedMediaItems = emptyMap()
                )
            )
        }
    }

    fun openAlbum(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        folder: MediaFolderSummary,
        items: List<RecoverableFileItem>,
        thumbnailProvider: (String) -> ThumbnailBytes? = { null }
    ) {
        mutableState.update { state ->
            val uiItems = items.map { item ->
                RecoverableItemUi(
                    item = item,
                    isSelected = item.remotePath in state.selectedMediaItems,
                    thumbnail = thumbnailProvider(item.remotePath)
                )
            }
            RecoverySorter.recomputeAll(
                state.copy(
                    openAlbumPath = folder.remotePath,
                    openAlbumTitle = folder.name,
                    openAlbumItemCount = folder.itemCount,
                    openAlbumTotalBytes = folder.totalBytes,
                    albumItems = uiItems
                )
            )
        }
    }

    fun togglePhotoSelection(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remotePath: String
    ) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val targetItem = state.albumItems.firstOrNull {
                it.item.remotePath == remotePath
            }?.item
            val nextSelected = when {
                remotePath in state.selectedMediaItems -> state.selectedMediaItems - remotePath
                targetItem != null -> state.selectedMediaItems + (remotePath to targetItem)
                else -> state.selectedMediaItems
            }
            val updated = state.albumItems.map { item ->
                item.copy(isSelected = item.item.remotePath in nextSelected)
            }
            RecoverySorter.recomputeAll(
                state.copy(albumItems = updated, selectedMediaItems = nextSelected)
            )
        }
    }

    fun setAllPhotosSelected(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        selected: Boolean
    ) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val nextSelected = if (selected) {
                state.selectedMediaItems +
                    state.albumItems.associate { it.item.remotePath to it.item }
            } else {
                emptyMap()
            }
            val updated = state.albumItems.map {
                it.copy(isSelected = it.item.remotePath in nextSelected)
            }
            RecoverySorter.recomputeAll(
                state.copy(albumItems = updated, selectedMediaItems = nextSelected)
            )
        }
    }

    fun applyThumbnail(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remotePath: String,
        bytes: ByteArray
    ) {
        val wrapped = ThumbnailBytes(bytes)
        mutableState.update { state ->
            val updatedFolders = state.mediaFolders.map { folder ->
                if (folder.summary.coverItem.remotePath == remotePath) {
                    folder.copy(coverThumbnail = wrapped)
                } else {
                    folder
                }
            }
            val updatedAlbum = state.albumItems.map { item ->
                if (item.item.remotePath == remotePath) {
                    item.copy(thumbnail = wrapped)
                } else {
                    item
                }
            }
            val updatedExplorer = state.explorerEntries.map { row ->
                if (row.entry.remotePath == remotePath) {
                    row.copy(thumbnail = wrapped)
                } else {
                    row
                }
            }
            state.copy(
                mediaFolders = updatedFolders,
                albumItems = updatedAlbum,
                explorerEntries = updatedExplorer
            )
        }
    }
}

internal object RecoveryExplorerReducer {
    fun beginExplorerLoad(mutableState: MutableStateFlow<FileRecoveryUiState>, targetPath: String) {
        mutableState.update {
            it.copy(
                explorerPath = targetPath,
                isLoadingExplorer = true,
                error = null
            )
        }
    }

    fun finishExplorerLoad(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        targetPath: String,
        entries: List<ExplorerEntry>,
        directoryUsageProvider: (String) -> AdbDirectoryUsage? = { null },
        thumbnailProvider: (String) -> ThumbnailBytes? = { null }
    ) {
        mutableState.update { state ->
            val selected = state.selectedExplorerPaths
            val uiEntries = entries.map { entry ->
                val cachedUsage = if (entry.isDirectory) {
                    directoryUsageProvider(entry.remotePath)
                } else {
                    null
                }
                ExplorerEntryUi(
                    entry = entry,
                    isSelected = entry.remotePath in selected,
                    isCalculatingSize = entry.isDirectory && cachedUsage == null,
                    calculatedSizeBytes = cachedUsage?.sizeBytes,
                    calculatedItemCount = cachedUsage?.itemCount,
                    thumbnail = if (entry.isDirectory) null else thumbnailProvider(entry.remotePath)
                )
            }
            RecoverySorter.recomputeAll(
                state.copy(
                    explorerPath = targetPath,
                    hasLoadedExplorer = true,
                    isLoadingExplorer = false,
                    explorerEntries = uiEntries,
                    error = null
                )
            )
        }
    }

    fun applyDirectoryUsage(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remoteDirPath: String,
        usage: AdbDirectoryUsage?,
        failed: Boolean
    ) {
        mutableState.update { state ->
            val updated = state.explorerEntries.map { row ->
                if (row.entry.remotePath == remoteDirPath) {
                    row.copy(
                        isCalculatingSize = false,
                        calculatedSizeBytes = usage?.sizeBytes,
                        calculatedItemCount = usage?.itemCount,
                        sizeUnavailable = failed
                    )
                } else {
                    row
                }
            }
            RecoverySorter.recomputeAll(state.copy(explorerEntries = updated))
        }
    }

    fun toggleExplorerSelection(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remotePath: String
    ) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val nextSet = if (remotePath in state.selectedExplorerPaths) {
                state.selectedExplorerPaths - remotePath
            } else {
                state.selectedExplorerPaths + remotePath
            }
            val updatedRows = state.explorerEntries.map {
                it.copy(isSelected = it.entry.remotePath in nextSet)
            }
            state.copy(selectedExplorerPaths = nextSet, explorerEntries = updatedRows)
        }
    }

    fun toggleSelectAllInView(mutableState: MutableStateFlow<FileRecoveryUiState>) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val visiblePaths = state.explorerEntries.map { it.entry.remotePath }
            val allVisibleSelected = visiblePaths.isNotEmpty() &&
                visiblePaths.all { it in state.selectedExplorerPaths }
            val nextSet = if (allVisibleSelected) {
                state.selectedExplorerPaths - visiblePaths.toSet()
            } else {
                state.selectedExplorerPaths + visiblePaths
            }
            val updatedRows = state.explorerEntries.map {
                it.copy(isSelected = it.entry.remotePath in nextSet)
            }
            state.copy(selectedExplorerPaths = nextSet, explorerEntries = updatedRows)
        }
    }

    fun discardExplorerSelection(mutableState: MutableStateFlow<FileRecoveryUiState>) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val updatedRows = state.explorerEntries.map { it.copy(isSelected = false) }
            state.copy(selectedExplorerPaths = emptySet(), explorerEntries = updatedRows)
        }
    }

    fun updateItemStatus(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remotePath: String,
        status: FileItemTransferStatus
    ) {
        mutableState.update { state ->
            val updatedAlbum = state.albumItems.map { itemUi ->
                if (itemUi.item.remotePath == remotePath) {
                    itemUi.copy(transferStatus = status)
                } else {
                    itemUi
                }
            }
            state.copy(albumItems = updatedAlbum)
        }
    }

    fun markActiveItems(mutableState: MutableStateFlow<FileRecoveryUiState>, paused: Boolean) {
        mutableState.update { state ->
            val updatedAlbum = state.albumItems.map { itemUi ->
                if (itemUi.transferStatus is FileItemTransferStatus.InProgress) {
                    val status = itemUi.transferStatus
                    val replacement = if (paused) {
                        FileItemTransferStatus.PausedPartial(
                            status.bytesTransferred,
                            status.totalBytes
                        )
                    } else {
                        FileItemTransferStatus.Failed
                    }
                    itemUi.copy(transferStatus = replacement)
                } else {
                    itemUi
                }
            }
            state.copy(albumItems = updatedAlbum)
        }
    }

    fun clearActiveOrPausedItems(mutableState: MutableStateFlow<FileRecoveryUiState>) {
        mutableState.update { state ->
            val updatedAlbum = state.albumItems.map { itemUi ->
                if (itemUi.transferStatus is FileItemTransferStatus.InProgress ||
                    itemUi.transferStatus is FileItemTransferStatus.PausedPartial ||
                    itemUi.transferStatus is FileItemTransferStatus.Failed
                ) {
                    itemUi.copy(transferStatus = FileItemTransferStatus.Idle)
                } else {
                    itemUi
                }
            }
            state.copy(albumItems = updatedAlbum)
        }
    }
}

internal object RecoveryErrorMapper {
    fun map(throwable: Throwable): ViewerErrorUiModel = when (throwable) {
        is AdbClientException -> ViewerErrorMapper.map(throwable.failure)

        is IOException -> ViewerErrorMapper.map(
            SessionError.LinkLost(
                SecretRedactor.redact(throwable.message ?: "I/O error")
            )
        )

        else -> ViewerErrorMapper.map(
            SessionError.ProtocolViolation(
                ErrorCode.UNEXPECTED_MESSAGE,
                SecretRedactor.redact(throwable.message ?: throwable.javaClass.simpleName)
            )
        )
    }
}

internal fun dispatchSyncRecoveryAction(
    mutableState: MutableStateFlow<FileRecoveryUiState>,
    action: FileRecoveryAction
): Boolean = dispatchSheetOrSortAction(mutableState, action) ||
    dispatchBackupDialogAction(mutableState, action) ||
    dispatchMediaSelectionAction(mutableState, action) ||
    dispatchExplorerSelectionAction(mutableState, action)

private fun dispatchBackupDialogAction(
    mutableState: MutableStateFlow<FileRecoveryUiState>,
    action: FileRecoveryAction
): Boolean {
    var handled = true
    when (action) {
        is FileRecoveryAction.RequestDeviceBackup ->
            mutableState.update { it.copy(pendingBackupConfirmation = action.kind) }

        FileRecoveryAction.DismissBackupConfirmation ->
            mutableState.update { it.copy(pendingBackupConfirmation = null) }

        FileRecoveryAction.DismissBackupBanner ->
            mutableState.update { it.copy(backupBannerKind = null) }

        else -> handled = false
    }
    return handled
}

private fun dispatchSheetOrSortAction(
    mutableState: MutableStateFlow<FileRecoveryUiState>,
    action: FileRecoveryAction
): Boolean {
    var handled = true
    when (action) {
        FileRecoveryAction.OpenDevicePicker ->
            mutableState.update { it.copy(isDevicePickerOpen = true) }

        FileRecoveryAction.DismissDevicePicker ->
            mutableState.update { it.copy(isDevicePickerOpen = false) }

        FileRecoveryAction.OpenSortSheet ->
            mutableState.update { it.copy(isSortSheetOpen = true) }

        FileRecoveryAction.DismissSortSheet ->
            mutableState.update { it.copy(isSortSheetOpen = false) }

        is FileRecoveryAction.SetViewMode ->
            mutableState.update { it.copy(viewMode = action.mode) }

        FileRecoveryAction.ToggleExplorerViewMode ->
            mutableState.update {
                val nextMode = if (it.explorerViewMode == RecoveryViewMode.LIST) {
                    RecoveryViewMode.GRID
                } else {
                    RecoveryViewMode.LIST
                }
                it.copy(explorerViewMode = nextMode)
            }

        is FileRecoveryAction.SetSortField ->
            mutableState.update { RecoverySorter.recomputeAll(it.copy(sortField = action.field)) }

        is FileRecoveryAction.SetSortAscending ->
            mutableState.update {
                RecoverySorter.recomputeAll(it.copy(sortAscending = action.ascending))
            }

        FileRecoveryAction.OpenTransferSheet ->
            mutableState.update { it.copy(isTransferSheetOpen = true) }

        FileRecoveryAction.DismissTransferSheet ->
            mutableState.update { it.copy(isTransferSheetOpen = false) }

        else -> handled = false
    }
    return handled
}

private fun dispatchMediaSelectionAction(
    mutableState: MutableStateFlow<FileRecoveryUiState>,
    action: FileRecoveryAction
): Boolean {
    var handled = true
    when (action) {
        is FileRecoveryAction.ToggleFolderSelection ->
            RecoveryMediaReducer.toggleFolderSelection(mutableState, action.folderRemotePath)

        FileRecoveryAction.ToggleSelectAllFolders -> {
            val allSel = mutableState.value.mediaFolders.let {
                it.isNotEmpty() && it.all { f -> f.isSelected }
            }
            RecoveryMediaReducer.setAllFoldersSelected(mutableState, !allSel)
        }

        FileRecoveryAction.DiscardFolderSelection ->
            RecoveryMediaReducer.discardAllMediaSelection(mutableState)

        FileRecoveryAction.CloseAlbum ->
            mutableState.update {
                it.copy(
                    openAlbumPath = null,
                    openAlbumTitle = "",
                    albumItems = emptyList()
                )
            }

        is FileRecoveryAction.TogglePhotoSelection ->
            RecoveryMediaReducer.togglePhotoSelection(mutableState, action.remotePath)

        FileRecoveryAction.SelectAllPhotos ->
            RecoveryMediaReducer.setAllPhotosSelected(mutableState, selected = true)

        FileRecoveryAction.DiscardPhotoSelection ->
            RecoveryMediaReducer.setAllPhotosSelected(mutableState, selected = false)

        else -> handled = false
    }
    return handled
}

private fun dispatchExplorerSelectionAction(
    mutableState: MutableStateFlow<FileRecoveryUiState>,
    action: FileRecoveryAction
): Boolean {
    var handled = true
    when (action) {
        is FileRecoveryAction.ToggleExplorerSelection ->
            RecoveryExplorerReducer.toggleExplorerSelection(mutableState, action.remotePath)

        FileRecoveryAction.ToggleSelectAllExplorer ->
            RecoveryExplorerReducer.toggleSelectAllInView(mutableState)

        FileRecoveryAction.DiscardExplorerSelection ->
            RecoveryExplorerReducer.discardExplorerSelection(mutableState)

        else -> handled = false
    }
    return handled
}
