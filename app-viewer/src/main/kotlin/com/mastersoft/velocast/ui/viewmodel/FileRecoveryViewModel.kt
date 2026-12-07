package com.mastersoft.velocast.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * ViewModel for File & Photo Recovery (`S18A`): paired device switching, One-Tap Rescue Presets,
 * search/filter/sort, 3-column date-grouped gallery with 0-item initial selection, lazy thumbnails,
 * SAF `OpenDocumentTree` export, live byte speed/progress, pause/resume/cancel, and redacted errors.
 */
class FileRecoveryViewModel(
    deviceId: String = "",
    private val deviceStore: DeviceStore,
    private val gateway: FileRecoveryGateway,
    private val copyDiagnosticsAction: () -> Unit = {},
    private val recordDiagnosticEvent: (String, String, LogLevel) -> Unit = { _, _, _ -> },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val todayProvider: () -> LocalDate = { LocalDate.now() }
) : ViewModel() {
    private val initialDest = gateway.readSavedDestination()
    private val mutableState = MutableStateFlow(
        FileRecoveryUiState(
            deviceId = deviceId,
            deviceName = deviceStore.get(deviceId)?.displayName.orEmpty(),
            destinationTreeUri = initialDest?.first,
            destinationLabel = initialDest?.second
        )
    )
    val uiState: StateFlow<FileRecoveryUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<FileRecoveryEvent>(Channel.BUFFERED)
    val events: Flow<FileRecoveryEvent> = eventChannel.receiveAsFlow()

    private val thumbCoordinator = ThumbnailFetchCoordinator(
        deviceIdProvider = { mutableState.value.deviceId },
        gateway = gateway,
        isTransferActive = {
            mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING
        },
        onThumbnailReady = { path, bytes ->
            RecoveryStateReducer.applyThumbnail(mutableState, path, bytes, todayProvider())
        }
    )

    private val transferCoordinator = RecoveryTransferCoordinator(
        deviceIdProvider = { mutableState.value.deviceId },
        gateway = gateway,
        mutableState = mutableState,
        recordDiagnosticEvent = recordDiagnosticEvent,
        nowMs = nowMs,
        todayProvider = todayProvider
    )

    private var scanJob: Job? = null
    private var transferJob: Job? = null
    private var startAfterDestinationPicked = false
    private var lastFailedOpWasScan = false

    init {
        RecoveryStateReducer.syncDevices(mutableState, deviceStore.list(), deviceId)
        viewModelScope.launch {
            deviceStore.devices.collect { devices ->
                RecoveryStateReducer.syncDevices(mutableState, devices, deviceId)
            }
        }
    }

    fun onAction(action: FileRecoveryAction) {
        if (!dispatchFilterOrSelectionAction(
                mutableState,
                todayProvider(),
                action,
                ::startPresetScan
            )
        ) {
            handleTransferOrDeviceAction(action)
        }
    }

    private fun handleTransferOrDeviceAction(action: FileRecoveryAction) {
        when (action) {
            FileRecoveryAction.OpenDevicePicker ->
                mutableState.update { it.copy(isDevicePickerOpen = true) }

            FileRecoveryAction.DismissDevicePicker ->
                mutableState.update { it.copy(isDevicePickerOpen = false) }

            is FileRecoveryAction.SelectDevice -> switchDevice(action.deviceId)

            FileRecoveryAction.ChooseDestination -> {
                startAfterDestinationPicked = false
                eventChannel.trySend(FileRecoveryEvent.LaunchOpenDocumentTree)
            }

            is FileRecoveryAction.DestinationSelected -> onDestinationPicked(
                action.treeUri,
                action.displayName
            )

            FileRecoveryAction.StartRecovery -> startOrPickDestination(resume = false)

            FileRecoveryAction.PauseRecovery -> pauseOrCancelTransfer(keepSheetOpen = true)

            FileRecoveryAction.CancelRecovery -> pauseOrCancelTransfer(keepSheetOpen = false)

            FileRecoveryAction.ResumeRecovery -> startOrPickDestination(resume = true)

            FileRecoveryAction.OpenTransferSheet ->
                mutableState.update { it.copy(isTransferSheetOpen = true) }

            FileRecoveryAction.DismissTransferSheet ->
                mutableState.update { it.copy(isTransferSheetOpen = false) }

            is FileRecoveryAction.ErrorFix -> handleErrorFix(action.action)

            else -> Unit
        }
    }

    fun onThumbnailRequested(remotePath: String) {
        val itemUi = mutableState.value.items.firstOrNull {
            it.item.remotePath == remotePath
        } ?: return
        if (itemUi.thumbnail != null) return
        viewModelScope.launch { thumbCoordinator.request(itemUi.item) }
    }

    private fun switchDevice(targetDeviceId: String) {
        val state = mutableState.value
        if (state.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        if (targetDeviceId == state.deviceId) {
            mutableState.update { it.copy(isDevicePickerOpen = false) }
            return
        }
        scanJob?.cancel()
        thumbCoordinator.clear()
        val activePreset = state.activePreset
        RecoveryStateReducer.selectDevice(mutableState, deviceStore.list(), targetDeviceId)
        if (activePreset != null) {
            startPresetScan(activePreset)
        }
    }

    private fun startPresetScan(preset: RescuePreset) {
        val targetDeviceId = mutableState.value.deviceId
        scanJob?.cancel()
        thumbCoordinator.clear()
        RecoveryStateReducer.beginScan(mutableState, preset)
        scanJob = viewModelScope.launch {
            try {
                val discovered = gateway.scanPreset(targetDeviceId, preset)
                RecoveryStateReducer.finishScan(
                    mutableState = mutableState,
                    preset = preset,
                    discovered = discovered,
                    today = todayProvider()
                )
                recordDiagnosticEvent(
                    "RECOVERY_SCAN",
                    "Preset ${preset.name} found ${discovered.size} file(s)",
                    LogLevel.Info
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AdbClientException) {
                onScanFailed(e)
            } catch (e: IOException) {
                onScanFailed(e)
            } catch (e: SecurityException) {
                onScanFailed(e)
            } catch (e: IllegalStateException) {
                onScanFailed(e)
            }
        }
    }

    private fun onScanFailed(e: Throwable) {
        lastFailedOpWasScan = true
        val mapped = RecoveryErrorMapper.map(e)
        recordDiagnosticEvent(
            "RECOVERY_ERROR",
            "Scan failed: ${mapped.details ?: "error"}",
            LogLevel.Error
        )
        mutableState.update {
            it.copy(
                isScanning = false,
                transferPhase = RecoveryTransferPhase.ERROR,
                error = mapped
            )
        }
    }

    private fun onDestinationPicked(treeUri: String, displayName: String) {
        gateway.saveDestination(treeUri, displayName)
        mutableState.update {
            it.copy(destinationTreeUri = treeUri, destinationLabel = displayName)
        }
        if (startAfterDestinationPicked) {
            startAfterDestinationPicked = false
            launchTransfer(resumeOnly = false)
        }
    }

    private fun startOrPickDestination(resume: Boolean) {
        if (mutableState.value.destinationTreeUri.isNullOrBlank()) {
            startAfterDestinationPicked = true
            eventChannel.trySend(FileRecoveryEvent.LaunchOpenDocumentTree)
            return
        }
        launchTransfer(resumeOnly = resume)
    }

    private fun launchTransfer(resumeOnly: Boolean) {
        transferJob?.cancel()
        lastFailedOpWasScan = false
        transferJob = viewModelScope.launch {
            transferCoordinator.runTransfer(resumeOnly)
        }
    }

    private fun pauseOrCancelTransfer(keepSheetOpen: Boolean) {
        transferJob?.cancel()
        transferJob = null
        RecoveryStateReducer.markActiveItems(mutableState, paused = true, today = todayProvider())
        mutableState.update {
            it.copy(
                transferPhase = RecoveryTransferPhase.PAUSED,
                isTransferSheetOpen = keepSheetOpen
            )
        }
    }

    private fun handleErrorFix(action: ErrorFixAction) {
        when (action) {
            ErrorFixAction.Retry -> if (lastFailedOpWasScan) {
                mutableState.value.activePreset?.let(::startPresetScan)
            } else {
                startOrPickDestination(resume = true)
            }

            ErrorFixAction.ConnectUsb ->
                eventChannel.trySend(FileRecoveryEvent.NavigateToAddDevice(PairingOption.USB))

            ErrorFixAction.OpenAddDevice ->
                eventChannel.trySend(FileRecoveryEvent.NavigateToAddDevice(PairingOption.QR))

            ErrorFixAction.OpenRescueGuide ->
                eventChannel.trySend(FileRecoveryEvent.NavigateToRescueGuide)

            ErrorFixAction.CopyDiagnostics -> {
                copyDiagnosticsAction()
                eventChannel.trySend(FileRecoveryEvent.ShowDiagnosticsCopied)
            }

            else -> Unit
        }
    }
}

private class RecoveryTransferCoordinator(
    private val deviceIdProvider: () -> String,
    private val gateway: FileRecoveryGateway,
    private val mutableState: MutableStateFlow<FileRecoveryUiState>,
    private val recordDiagnosticEvent: (String, String, LogLevel) -> Unit,
    private val nowMs: () -> Long,
    private val todayProvider: () -> LocalDate
) {
    suspend fun runTransfer(resumeOnly: Boolean) {
        val state = mutableState.value
        val destUri = state.destinationTreeUri ?: return
        val targets = state.items.filter { itemUi ->
            itemUi.isSelected &&
                (!resumeOnly || itemUi.transferStatus !is FileItemTransferStatus.Completed)
        }
        if (targets.isEmpty()) return

        mutableState.update {
            it.copy(
                transferPhase = RecoveryTransferPhase.TRANSFERRING,
                isTransferSheetOpen = true,
                error = null,
                progress = RecoveryProgressUi(
                    totalFiles = targets.size,
                    overallTotalBytes = targets.sumOf { t -> t.item.sizeBytes }
                )
            )
        }

        try {
            executeBatch(deviceIdProvider(), targets, destUri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AdbClientException) {
            onTransferFailed(e)
        } catch (e: IOException) {
            onTransferFailed(e)
        } catch (e: SecurityException) {
            onTransferFailed(e)
        } catch (e: IllegalStateException) {
            onTransferFailed(e)
        }
    }

    private suspend fun executeBatch(
        deviceId: String,
        targets: List<RecoverableItemUi>,
        destUri: String
    ) {
        val totalFiles = targets.size
        val totalBytes = targets.sumOf { it.item.sizeBytes }
        val batchStartMs = nowMs()
        var completedBytesBefore = 0L
        var completedFiles = 0
        var verifiedFiles = 0
        for (target in targets) {
            val verified = transferSingleFile(
                deviceId = deviceId,
                target = target.item,
                destUri = destUri,
                completedBytesBefore = completedBytesBefore,
                totalBytes = totalBytes,
                batchStartMs = batchStartMs
            )
            completedBytesBefore += target.item.sizeBytes
            completedFiles += 1
            if (verified) verifiedFiles += 1
            val elapsedMs = (nowMs() - batchStartMs).coerceAtLeast(1L)
            val speed = (completedBytesBefore * MILLIS_PER_SEC) / elapsedMs
            mutableState.update { s ->
                s.copy(
                    progress = s.progress.copy(
                        completedFiles = completedFiles,
                        verifiedFiles = verifiedFiles,
                        overallBytesTransferred = completedBytesBefore,
                        bytesPerSecond = speed
                    )
                )
            }
        }
        recordDiagnosticEvent(
            "RECOVERY_COMPLETE",
            "Recovered $completedFiles/$totalFiles file(s) ($verifiedFiles verified)",
            LogLevel.Info
        )
        mutableState.update { it.copy(transferPhase = RecoveryTransferPhase.COMPLETED) }
    }

    private fun onTransferFailed(e: Throwable) {
        val prog = mutableState.value.progress
        val mapped = RecoveryErrorMapper.map(e)
        recordDiagnosticEvent(
            "RECOVERY_ERROR",
            "Transfer failed at ${prog.completedFiles}/${prog.totalFiles}: " +
                (mapped.details ?: "error"),
            LogLevel.Error
        )
        RecoveryStateReducer.markActiveItems(mutableState, paused = false, today = todayProvider())
        mutableState.update {
            it.copy(transferPhase = RecoveryTransferPhase.ERROR, error = mapped)
        }
    }

    private suspend fun transferSingleFile(
        deviceId: String,
        target: RecoverableFileItem,
        destUri: String,
        completedBytesBefore: Long,
        totalBytes: Long,
        batchStartMs: Long
    ): Boolean {
        val today = todayProvider()
        RecoveryStateReducer.updateItemStatus(
            mutableState,
            target.remotePath,
            FileItemTransferStatus.InProgress(0L, target.sizeBytes),
            today
        )
        val result = gateway.pullFile(
            deviceId = deviceId,
            item = target,
            destinationTreeUri = destUri
        ) { done, fileTotal ->
            val clamped = done.coerceIn(0L, fileTotal.coerceAtLeast(0L))
            val overall = (completedBytesBefore + clamped).coerceAtMost(totalBytes)
            val elapsedMs = (nowMs() - batchStartMs).coerceAtLeast(1L)
            val speed = (overall * MILLIS_PER_SEC) / elapsedMs
            RecoveryStateReducer.updateItemStatus(
                mutableState,
                target.remotePath,
                FileItemTransferStatus.InProgress(clamped, fileTotal),
                today
            )
            mutableState.update { s ->
                s.copy(
                    progress = s.progress.copy(
                        activeFileName = target.name,
                        activeFileBytes = clamped,
                        activeFileTotalBytes = fileTotal,
                        overallBytesTransferred = overall,
                        bytesPerSecond = speed
                    )
                )
            }
        }
        val verified = result.verificationStatus.name == "VERIFIED"
        RecoveryStateReducer.updateItemStatus(
            mutableState,
            target.remotePath,
            FileItemTransferStatus.Completed(sha256Verified = verified),
            today
        )
        return verified
    }

    private companion object {
        const val MILLIS_PER_SEC = 1_000L
    }
}

private class ThumbnailFetchCoordinator(
    private val deviceIdProvider: () -> String,
    private val gateway: FileRecoveryGateway,
    private val isTransferActive: () -> Boolean,
    private val onThumbnailReady: (String, ByteArray) -> Unit
) {
    private val semaphore = Semaphore(MAX_CONCURRENT_THUMBS)
    private val requestedPaths = HashSet<String>()
    private val cachedOrder = ArrayDeque<String>()

    suspend fun request(item: RecoverableFileItem) {
        val targetDeviceId = deviceIdProvider()
        if (targetDeviceId.isBlank()) return
        val shouldFetch = !isTransferActive() && synchronized(requestedPaths) {
            if (item.remotePath in requestedPaths) {
                false
            } else {
                requestedPaths.add(item.remotePath)
                cachedOrder.addLast(item.remotePath)
                if (cachedOrder.size > MAX_TRACKED_THUMBS) {
                    requestedPaths.remove(cachedOrder.removeFirst())
                }
                true
            }
        }
        if (shouldFetch) {
            semaphore.withPermit {
                if (!isTransferActive() && targetDeviceId == deviceIdProvider()) {
                    val bytes = runCatching {
                        gateway.fetchThumbnail(targetDeviceId, item)
                    }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty() &&
                        targetDeviceId == deviceIdProvider()
                    ) {
                        onThumbnailReady(item.remotePath, bytes)
                    }
                }
            }
        }
    }

    fun clear() {
        synchronized(requestedPaths) {
            requestedPaths.clear()
            cachedOrder.clear()
        }
    }

    private companion object {
        const val MAX_CONCURRENT_THUMBS = 2
        const val MAX_TRACKED_THUMBS = 256
    }
}
