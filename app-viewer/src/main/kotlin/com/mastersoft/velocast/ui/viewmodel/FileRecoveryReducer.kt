package com.mastersoft.velocast.ui.viewmodel

import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.SecretRedactor
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal object RecoveryStateReducer {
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
                isScanning = false,
                items = emptyList(),
                visibleSections = emptyList(),
                visibleItemCount = 0,
                selectedCount = 0,
                totalSelectedSizeBytes = 0L,
                presetTotalBytes = emptyMap(),
                transferPhase = RecoveryTransferPhase.IDLE,
                isTransferSheetOpen = false,
                progress = RecoveryProgressUi(),
                error = null
            )
        }
    }

    fun beginScan(mutableState: MutableStateFlow<FileRecoveryUiState>, preset: RescuePreset) {
        val defaultMode = if (preset == RescuePreset.DOWNLOADS_AND_DOCUMENTS) {
            RecoveryViewMode.LIST
        } else {
            RecoveryViewMode.GRID
        }
        mutableState.update {
            it.copy(
                activePreset = preset,
                isScanning = true,
                viewMode = defaultMode,
                items = emptyList(),
                visibleSections = emptyList(),
                visibleItemCount = 0,
                selectedCount = 0,
                totalSelectedSizeBytes = 0L,
                transferPhase = RecoveryTransferPhase.IDLE,
                isTransferSheetOpen = false,
                progress = RecoveryProgressUi(),
                error = null
            )
        }
    }

    fun finishScan(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        preset: RescuePreset,
        discovered: List<RecoverableFileItem>,
        today: LocalDate
    ) {
        val uiItems = discovered.map { RecoverableItemUi(item = it, isSelected = false) }
        val totalBytes = discovered.sumOf { it.sizeBytes }
        mutableState.update { state ->
            val updatedPresets = state.presetTotalBytes + (preset to totalBytes)
            RecoveryFilterGrouper.recomputeDerivedState(
                state = state.copy(
                    isScanning = false,
                    items = uiItems,
                    presetTotalBytes = updatedPresets
                ),
                today = today
            )
        }
    }

    fun toggleSelection(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remotePath: String,
        today: LocalDate
    ) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val updated = state.items.map { item ->
                if (item.item.remotePath == remotePath) {
                    item.copy(isSelected = !item.isSelected)
                } else {
                    item
                }
            }
            RecoveryFilterGrouper.recomputeDerivedState(state.copy(items = updated), today)
        }
    }

    fun toggleGroupSelection(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        group: RecoveryDateGroup,
        today: LocalDate
    ) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val section = state.visibleSections.firstOrNull { it.group == group }
                ?: return@update state
            val targetSelected = !section.allSelectedInGroup
            val groupPaths = section.items.mapTo(HashSet()) { it.item.remotePath }
            val updated = state.items.map { item ->
                if (item.item.remotePath in groupPaths) {
                    item.copy(isSelected = targetSelected)
                } else {
                    item
                }
            }
            RecoveryFilterGrouper.recomputeDerivedState(state.copy(items = updated), today)
        }
    }

    fun setAllSelection(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        selected: Boolean,
        today: LocalDate
    ) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val targetPaths = if (selected) {
                state.visibleSections.flatMap { it.items }.mapTo(HashSet()) { it.item.remotePath }
            } else {
                null
            }
            val updated = state.items.map { item ->
                if (targetPaths == null || item.item.remotePath in targetPaths) {
                    item.copy(isSelected = selected)
                } else {
                    item
                }
            }
            RecoveryFilterGrouper.recomputeDerivedState(state.copy(items = updated), today)
        }
    }

    fun updateQueryFilterOrSort(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        today: LocalDate,
        transform: (FileRecoveryUiState) -> FileRecoveryUiState
    ) {
        mutableState.update { state ->
            RecoveryFilterGrouper.recomputeDerivedState(transform(state), today)
        }
    }

    fun markActiveItems(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        paused: Boolean,
        today: LocalDate
    ) {
        mutableState.update { state ->
            val updated = state.items.map { itemUi ->
                val status = itemUi.transferStatus
                if (status is FileItemTransferStatus.InProgress) {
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
            RecoveryFilterGrouper.recomputeDerivedState(state.copy(items = updated), today)
        }
    }

    fun updateItemStatus(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remotePath: String,
        status: FileItemTransferStatus,
        today: LocalDate
    ) {
        mutableState.update { state ->
            val updated = state.items.map { itemUi ->
                if (itemUi.item.remotePath == remotePath) {
                    itemUi.copy(transferStatus = status)
                } else {
                    itemUi
                }
            }
            RecoveryFilterGrouper.recomputeDerivedState(state.copy(items = updated), today)
        }
    }

    fun applyThumbnail(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remotePath: String,
        bytes: ByteArray,
        today: LocalDate
    ) {
        val wrapped = ThumbnailBytes(bytes)
        mutableState.update { state ->
            val updated = state.items.map { itemUi ->
                if (itemUi.item.remotePath == remotePath) {
                    itemUi.copy(thumbnail = wrapped)
                } else {
                    itemUi
                }
            }
            RecoveryFilterGrouper.recomputeDerivedState(state.copy(items = updated), today)
        }
    }
}

internal fun dispatchFilterOrSelectionAction(
    mutableState: MutableStateFlow<FileRecoveryUiState>,
    today: LocalDate,
    action: FileRecoveryAction,
    onSelectPreset: (RescuePreset) -> Unit
): Boolean {
    var handled = true
    when (action) {
        is FileRecoveryAction.SelectPreset -> onSelectPreset(action.preset)

        is FileRecoveryAction.SearchQueryChanged ->
            RecoveryStateReducer.updateQueryFilterOrSort(mutableState, today) {
                it.copy(searchQuery = action.query)
            }

        FileRecoveryAction.CycleSortOrder ->
            RecoveryStateReducer.updateQueryFilterOrSort(mutableState, today) {
                it.copy(sortOrder = it.sortOrder.next())
            }

        is FileRecoveryAction.SetMediaFilter ->
            RecoveryStateReducer.updateQueryFilterOrSort(mutableState, today) {
                it.copy(mediaFilter = action.filter)
            }

        FileRecoveryAction.ResetFilters ->
            RecoveryStateReducer.updateQueryFilterOrSort(mutableState, today) {
                it.copy(searchQuery = "", mediaFilter = RecoveryMediaFilter.ALL)
            }

        is FileRecoveryAction.ToggleSelection ->
            RecoveryStateReducer.toggleSelection(mutableState, action.remotePath, today)

        is FileRecoveryAction.ToggleGroupSelection ->
            RecoveryStateReducer.toggleGroupSelection(mutableState, action.group, today)

        FileRecoveryAction.SelectAll ->
            RecoveryStateReducer.setAllSelection(mutableState, selected = true, today)

        FileRecoveryAction.ClearSelection ->
            RecoveryStateReducer.setAllSelection(mutableState, selected = false, today)

        is FileRecoveryAction.SetViewMode ->
            mutableState.update { it.copy(viewMode = action.mode) }

        else -> handled = false
    }
    return handled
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
