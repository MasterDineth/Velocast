package com.mastersoft.velocast.ui.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.SecretRedactor
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import com.mastersoft.velocast.ui.navigation.PairingOption
import java.io.IOException
import java.util.Locale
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

/** Display layout mode for `FileRecoveryScreen`. */
enum class RecoveryViewMode {
    GRID,
    LIST
}

/** High-level recovery transfer phase. */
enum class RecoveryTransferPhase {
    IDLE,
    TRANSFERRING,
    PAUSED,
    COMPLETED,
    ERROR
}

/** Per-item transfer status rendered inside the grid/list. */
sealed interface FileItemTransferStatus {
    data object Idle : FileItemTransferStatus
    data class InProgress(val bytesTransferred: Long, val totalBytes: Long) : FileItemTransferStatus
    data class PausedPartial(val bytesTransferred: Long, val totalBytes: Long) :
        FileItemTransferStatus
    data class Completed(val sha256Verified: Boolean) : FileItemTransferStatus
    data object Failed : FileItemTransferStatus
}

/** Immutable thumbnail payload wrapper so Compose avoids unnecessary recomposition. */
@Immutable
class ThumbnailBytes(val bytes: ByteArray) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is ThumbnailBytes && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = bytes.contentHashCode()
}

/** UI row/tile model combining [RecoverableFileItem] with selection and transfer state. */
@Immutable
data class RecoverableItemUi(
    val item: RecoverableFileItem,
    val isSelected: Boolean,
    val transferStatus: FileItemTransferStatus = FileItemTransferStatus.Idle,
    val thumbnail: ThumbnailBytes? = null
)

/** Live transfer progress summary displayed while transferring or paused (`S18A`). */
@Immutable
data class RecoveryProgressUi(
    val completedFiles: Int = 0,
    val totalFiles: Int = 0,
    val verifiedFiles: Int = 0,
    val activeFileName: String = "",
    val activeFileBytes: Long = 0L,
    val activeFileTotalBytes: Long = 0L,
    val overallBytesTransferred: Long = 0L,
    val overallTotalBytes: Long = 0L
)

/** Immutable UI state for `FileRecoveryScreen` (`S18A`). */
@Immutable
data class FileRecoveryUiState(
    val deviceId: String,
    val deviceName: String = "",
    val activePreset: RescuePreset? = null,
    val isScanning: Boolean = false,
    val viewMode: RecoveryViewMode = RecoveryViewMode.GRID,
    val items: List<RecoverableItemUi> = emptyList(),
    val selectedCount: Int = 0,
    val totalSelectedSizeBytes: Long = 0L,
    val destinationTreeUri: String? = null,
    val destinationLabel: String? = null,
    val transferPhase: RecoveryTransferPhase = RecoveryTransferPhase.IDLE,
    val progress: RecoveryProgressUi = RecoveryProgressUi(),
    val error: ViewerErrorUiModel? = null
) {
    val canStartRecovery: Boolean
        get() = !isScanning &&
            transferPhase != RecoveryTransferPhase.TRANSFERRING &&
            selectedCount > 0

    val canResumeRecovery: Boolean
        get() = (
            transferPhase == RecoveryTransferPhase.PAUSED ||
                transferPhase == RecoveryTransferPhase.ERROR
            ) &&
            items.any {
                it.isSelected && it.transferStatus !is FileItemTransferStatus.Completed
            }
}

/** User interactions dispatched to [FileRecoveryViewModel]. */
sealed interface FileRecoveryAction {
    data class SelectPreset(val preset: RescuePreset) : FileRecoveryAction
    data class ToggleSelection(val remotePath: String) : FileRecoveryAction
    data object SelectAll : FileRecoveryAction
    data object ClearSelection : FileRecoveryAction
    data class SetViewMode(val mode: RecoveryViewMode) : FileRecoveryAction
    data object ChooseDestination : FileRecoveryAction
    data class DestinationSelected(val treeUri: String, val displayName: String) :
        FileRecoveryAction
    data object StartRecovery : FileRecoveryAction
    data object CancelRecovery : FileRecoveryAction
    data object ResumeRecovery : FileRecoveryAction
    data class ErrorFix(val action: ErrorFixAction) : FileRecoveryAction
}

/** One-shot events emitted by [FileRecoveryViewModel]. */
sealed interface FileRecoveryEvent {
    data object LaunchOpenDocumentTree : FileRecoveryEvent
    data object NavigateToRescueGuide : FileRecoveryEvent
    data class NavigateToAddDevice(val option: PairingOption) : FileRecoveryEvent
    data object ShowDiagnosticsCopied : FileRecoveryEvent
}

/**
 * ViewModel for File & Photo Recovery (`S18A`): One-Tap Rescue Presets, lazy thumbnail loading,
 * SAF `OpenDocumentTree` export, live byte progress, cancel/resume, and redacted error mapping.
 */
class FileRecoveryViewModel(
    private val deviceId: String,
    deviceStore: DeviceStore,
    private val gateway: FileRecoveryGateway,
    private val copyDiagnosticsAction: () -> Unit = {},
    private val recordDiagnosticEvent: (String, String, LogLevel) -> Unit = { _, _, _ -> }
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
        deviceId = deviceId,
        gateway = gateway,
        isTransferActive = {
            mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING
        },
        onThumbnailReady = { path, bytes ->
            RecoveryStateReducer.applyThumbnail(mutableState, path, bytes)
        }
    )

    private val transferCoordinator = RecoveryTransferCoordinator(
        deviceId = deviceId,
        gateway = gateway,
        mutableState = mutableState,
        recordDiagnosticEvent = recordDiagnosticEvent
    )

    private var scanJob: Job? = null
    private var transferJob: Job? = null
    private var startAfterDestinationPicked = false
    private var lastFailedOpWasScan = false

    fun onAction(action: FileRecoveryAction) {
        when (action) {
            is FileRecoveryAction.SelectPreset -> startPresetScan(action.preset)

            is FileRecoveryAction.ToggleSelection ->
                RecoveryStateReducer.toggleSelection(mutableState, action.remotePath)

            FileRecoveryAction.SelectAll ->
                RecoveryStateReducer.setAllSelection(mutableState, selected = true)

            FileRecoveryAction.ClearSelection ->
                RecoveryStateReducer.setAllSelection(mutableState, selected = false)

            is FileRecoveryAction.SetViewMode ->
                mutableState.update { it.copy(viewMode = action.mode) }

            FileRecoveryAction.ChooseDestination -> {
                startAfterDestinationPicked = false
                eventChannel.trySend(FileRecoveryEvent.LaunchOpenDocumentTree)
            }

            is FileRecoveryAction.DestinationSelected -> onDestinationPicked(
                action.treeUri,
                action.displayName
            )

            FileRecoveryAction.StartRecovery -> startOrPickDestination(resume = false)

            FileRecoveryAction.CancelRecovery -> cancelTransfer()

            FileRecoveryAction.ResumeRecovery -> startOrPickDestination(resume = true)

            is FileRecoveryAction.ErrorFix -> handleErrorFix(action.action)
        }
    }

    fun onThumbnailRequested(remotePath: String) {
        val itemUi = mutableState.value.items.firstOrNull {
            it.item.remotePath == remotePath
        } ?: return
        if (itemUi.thumbnail != null) return
        viewModelScope.launch { thumbCoordinator.request(itemUi.item) }
    }

    private fun startPresetScan(preset: RescuePreset) {
        scanJob?.cancel()
        thumbCoordinator.clear()
        RecoveryStateReducer.beginScan(mutableState, preset)
        scanJob = viewModelScope.launch {
            try {
                val discovered = gateway.scanPreset(deviceId, preset)
                RecoveryStateReducer.finishScan(mutableState, discovered)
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

    private fun cancelTransfer() {
        transferJob?.cancel()
        transferJob = null
        RecoveryStateReducer.markActiveItems(mutableState, paused = true)
        mutableState.update { it.copy(transferPhase = RecoveryTransferPhase.PAUSED) }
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
    private val deviceId: String,
    private val gateway: FileRecoveryGateway,
    private val mutableState: MutableStateFlow<FileRecoveryUiState>,
    private val recordDiagnosticEvent: (String, String, LogLevel) -> Unit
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
                error = null,
                progress = RecoveryProgressUi(
                    totalFiles = targets.size,
                    overallTotalBytes = targets.sumOf { t -> t.item.sizeBytes }
                )
            )
        }

        try {
            executeBatch(targets, destUri)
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

    private suspend fun executeBatch(targets: List<RecoverableItemUi>, destUri: String) {
        val totalFiles = targets.size
        val totalBytes = targets.sumOf { it.item.sizeBytes }
        var completedBytesBefore = 0L
        var completedFiles = 0
        var verifiedFiles = 0
        for (target in targets) {
            val verified = transferSingleFile(
                target = target.item,
                destUri = destUri,
                completedBytesBefore = completedBytesBefore,
                totalBytes = totalBytes
            )
            completedBytesBefore += target.item.sizeBytes
            completedFiles += 1
            if (verified) verifiedFiles += 1
            mutableState.update { s ->
                s.copy(
                    progress = s.progress.copy(
                        completedFiles = completedFiles,
                        verifiedFiles = verifiedFiles,
                        overallBytesTransferred = completedBytesBefore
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
        RecoveryStateReducer.markActiveItems(mutableState, paused = false)
        mutableState.update {
            it.copy(transferPhase = RecoveryTransferPhase.ERROR, error = mapped)
        }
    }

    private suspend fun transferSingleFile(
        target: RecoverableFileItem,
        destUri: String,
        completedBytesBefore: Long,
        totalBytes: Long
    ): Boolean {
        RecoveryStateReducer.updateItemStatus(
            mutableState,
            target.remotePath,
            FileItemTransferStatus.InProgress(0L, target.sizeBytes)
        )
        val result = gateway.pullFile(
            deviceId = deviceId,
            item = target,
            destinationTreeUri = destUri
        ) { done, fileTotal ->
            val clamped = done.coerceIn(0L, fileTotal.coerceAtLeast(0L))
            RecoveryStateReducer.updateItemStatus(
                mutableState,
                target.remotePath,
                FileItemTransferStatus.InProgress(clamped, fileTotal)
            )
            mutableState.update { s ->
                s.copy(
                    progress = s.progress.copy(
                        activeFileName = target.name,
                        activeFileBytes = clamped,
                        activeFileTotalBytes = fileTotal,
                        overallBytesTransferred =
                            (completedBytesBefore + clamped).coerceAtMost(totalBytes)
                    )
                )
            }
        }
        val verified = result.verificationStatus.name == "VERIFIED"
        RecoveryStateReducer.updateItemStatus(
            mutableState,
            target.remotePath,
            FileItemTransferStatus.Completed(sha256Verified = verified)
        )
        return verified
    }
}

private object RecoveryStateReducer {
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
                selectedCount = 0,
                totalSelectedSizeBytes = 0L,
                transferPhase = RecoveryTransferPhase.IDLE,
                progress = RecoveryProgressUi(),
                error = null
            )
        }
    }

    fun finishScan(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        discovered: List<RecoverableFileItem>
    ) {
        val uiItems = discovered.map { RecoverableItemUi(item = it, isSelected = true) }
        val totalBytes = discovered.sumOf { it.sizeBytes }
        mutableState.update {
            it.copy(
                isScanning = false,
                items = uiItems,
                selectedCount = uiItems.size,
                totalSelectedSizeBytes = totalBytes
            )
        }
    }

    fun toggleSelection(mutableState: MutableStateFlow<FileRecoveryUiState>, remotePath: String) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val updated = state.items.map { item ->
                if (item.item.remotePath ==
                    remotePath
                ) {
                    item.copy(isSelected = !item.isSelected)
                } else {
                    item
                }
            }
            recomputeSelection(state.copy(items = updated))
        }
    }

    fun setAllSelection(mutableState: MutableStateFlow<FileRecoveryUiState>, selected: Boolean) {
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) return
        mutableState.update { state ->
            val updated = state.items.map { it.copy(isSelected = selected) }
            recomputeSelection(state.copy(items = updated))
        }
    }

    fun markActiveItems(mutableState: MutableStateFlow<FileRecoveryUiState>, paused: Boolean) {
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
            state.copy(items = updated)
        }
    }

    fun updateItemStatus(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remotePath: String,
        status: FileItemTransferStatus
    ) {
        mutableState.update { state ->
            val updated = state.items.map { itemUi ->
                if (itemUi.item.remotePath == remotePath) {
                    itemUi.copy(transferStatus = status)
                } else {
                    itemUi
                }
            }
            state.copy(items = updated)
        }
    }

    fun applyThumbnail(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        remotePath: String,
        bytes: ByteArray
    ) {
        val wrapped = ThumbnailBytes(bytes)
        mutableState.update { state ->
            val updated = state.items.map { itemUi ->
                if (itemUi.item.remotePath ==
                    remotePath
                ) {
                    itemUi.copy(thumbnail = wrapped)
                } else {
                    itemUi
                }
            }
            state.copy(items = updated)
        }
    }

    private fun recomputeSelection(state: FileRecoveryUiState): FileRecoveryUiState {
        val selected = state.items.filter { it.isSelected }
        return state.copy(
            selectedCount = selected.size,
            totalSelectedSizeBytes = selected.sumOf { it.item.sizeBytes }
        )
    }
}

private object RecoveryErrorMapper {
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

private class ThumbnailFetchCoordinator(
    private val deviceId: String,
    private val gateway: FileRecoveryGateway,
    private val isTransferActive: () -> Boolean,
    private val onThumbnailReady: (String, ByteArray) -> Unit
) {
    private val semaphore = Semaphore(MAX_CONCURRENT_THUMBS)
    private val requestedPaths = HashSet<String>()
    private val cachedOrder = ArrayDeque<String>()

    suspend fun request(item: RecoverableFileItem) {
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
                if (!isTransferActive()) {
                    val bytes = runCatching { gateway.fetchThumbnail(deviceId, item) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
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

internal fun formatByteSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < KIB -> "$safe B"
        safe < MIB -> String.format(Locale.US, "%.1f KB", safe / KIB.toDouble())
        safe < GIB -> String.format(Locale.US, "%.1f MB", safe / MIB.toDouble())
        else -> String.format(Locale.US, "%.2f GB", safe / GIB.toDouble())
    }
}

private const val KIB = 1_024L
private const val MIB = 1_024L * 1_024L
private const val GIB = 1_024L * 1_024L * 1_024L
