package com.mastersoft.velocast.ui.viewmodel

import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.launcher.adb.AdbClientException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal class RecoveryTransferCoordinator(
    private val deviceIdProvider: () -> String,
    private val gateway: FileRecoveryGateway,
    private val mutableState: MutableStateFlow<FileRecoveryUiState>,
    private val knownExplorerEntries: Map<String, ExplorerEntry>,
    private val recordDiagnosticEvent: (String, String, LogLevel) -> Unit,
    private val nowMs: () -> Long
) {
    private val completedPaths = HashSet<String>()
    private var lastTargets: List<RecoverableFileItem> = emptyList()

    fun clearSession() {
        completedPaths.clear()
        lastTargets = emptyList()
    }

    suspend fun runTransfer(resumeOnly: Boolean, explicitSingleItem: RecoverableFileItem? = null) {
        val state = mutableState.value
        val destUri = state.destinationTreeUri
        val deviceId = deviceIdProvider()
        if (destUri != null && deviceId.isNotBlank()) {
            mutableState.update {
                it.copy(
                    transferPhase = RecoveryTransferPhase.TRANSFERRING,
                    isTransferSheetOpen = true,
                    error = null
                )
            }
            runTransferSafely(deviceId, state, destUri, resumeOnly, explicitSingleItem)
        }
    }

    private suspend fun runTransferSafely(
        deviceId: String,
        state: FileRecoveryUiState,
        destUri: String,
        resumeOnly: Boolean,
        explicitSingleItem: RecoverableFileItem?
    ) {
        try {
            val allTargets = if (resumeOnly && lastTargets.isNotEmpty()) {
                lastTargets
            } else {
                completedPaths.clear()
                resolveTargets(deviceId, state, explicitSingleItem).also { lastTargets = it }
            }
            val remaining = allTargets.filter { it.remotePath !in completedPaths }
            if (remaining.isEmpty()) {
                mutableState.update { it.copy(transferPhase = RecoveryTransferPhase.COMPLETED) }
            } else {
                executeBatch(deviceId, allTargets, remaining, destUri)
            }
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

    private suspend fun resolveTargets(
        deviceId: String,
        state: FileRecoveryUiState,
        explicitSingleItem: RecoverableFileItem?
    ): List<RecoverableFileItem> {
        if (explicitSingleItem != null) return listOf(explicitSingleItem)
        return when {
            state.mode == RecoveryMode.MEDIA && state.openAlbumPath != null ->
                state.albumItems.filter { it.isSelected }.map { it.item }

            state.mode == RecoveryMode.MEDIA -> resolveSelectedMediaFolders(deviceId, state)

            else -> resolveSelectedExplorerTargets(deviceId, state)
        }
    }

    private suspend fun resolveSelectedMediaFolders(
        deviceId: String,
        state: FileRecoveryUiState
    ): List<RecoverableFileItem> {
        val out = ArrayList<RecoverableFileItem>()
        for (folder in state.mediaFolders) {
            if (!folder.isSelected) continue
            val items = folder.summary.items.ifEmpty {
                gateway.listFolderFilesRecursive(deviceId, folder.summary.remotePath)
            }
            out += items
        }
        return out.distinctBy { it.remotePath }
    }

    private suspend fun resolveSelectedExplorerTargets(
        deviceId: String,
        state: FileRecoveryUiState
    ): List<RecoverableFileItem> {
        val out = ArrayList<RecoverableFileItem>()
        for (path in state.selectedExplorerPaths) {
            val entry = state.explorerEntries.firstOrNull { it.entry.remotePath == path }?.entry
                ?: knownExplorerEntries[path]
                ?: continue
            if (entry.isDirectory) {
                out += gateway.listFolderFilesRecursive(deviceId, entry.remotePath)
            } else {
                out += entry.toRecoverableFileItem()
            }
        }
        return out.distinctBy { it.remotePath }
    }

    private suspend fun executeBatch(
        deviceId: String,
        allTargets: List<RecoverableFileItem>,
        remaining: List<RecoverableFileItem>,
        destUri: String
    ) {
        val totalFiles = allTargets.size
        val totalBytes = allTargets.sumOf { it.sizeBytes }
        var completedBytesBefore = allTargets
            .filter { it.remotePath in completedPaths }
            .sumOf { it.sizeBytes }
        val priorCompletedBytes = completedBytesBefore
        var completedFiles = totalFiles - remaining.size
        var verifiedFiles = completedFiles
        seedInitialBatchProgress(completedFiles, totalFiles, completedBytesBefore, totalBytes)

        val batchStartMs = nowMs()
        for (target in remaining) {
            val verified = transferSingleFile(
                deviceId = deviceId,
                target = target,
                destUri = destUri,
                completedBytesBefore = completedBytesBefore,
                totalBytes = totalBytes,
                batchStartMs = batchStartMs
            )
            completedPaths += target.remotePath
            completedBytesBefore += target.sizeBytes
            completedFiles += 1
            if (verified) verifiedFiles += 1
            val elapsedMs = (nowMs() - batchStartMs).coerceAtLeast(1L)
            val speed = ((completedBytesBefore - priorCompletedBytes) * MILLIS_PER_SEC) / elapsedMs
            updateBatchProgress(
                completedFiles = completedFiles,
                verifiedFiles = verifiedFiles,
                completedBytes = completedBytesBefore,
                remainingBytes = totalBytes - completedBytesBefore,
                speed = speed
            )
        }
        recordDiagnosticEvent(
            "RECOVERY_COMPLETE",
            "Recovered $completedFiles/$totalFiles file(s) ($verifiedFiles verified)",
            LogLevel.Info
        )
        mutableState.update { it.copy(transferPhase = RecoveryTransferPhase.COMPLETED) }
    }

    private fun seedInitialBatchProgress(
        completedFiles: Int,
        totalFiles: Int,
        completedBytes: Long,
        totalBytes: Long
    ) {
        mutableState.update {
            it.copy(
                progress = RecoveryProgressUi(
                    completedFiles = completedFiles,
                    totalFiles = totalFiles,
                    verifiedFiles = completedFiles,
                    overallBytesTransferred = completedBytes,
                    overallTotalBytes = totalBytes
                )
            )
        }
    }

    private fun updateBatchProgress(
        completedFiles: Int,
        verifiedFiles: Int,
        completedBytes: Long,
        remainingBytes: Long,
        speed: Long
    ) {
        val eta = computeEtaSeconds(remainingBytes, speed)
        mutableState.update { s ->
            s.copy(
                progress = s.progress.copy(
                    completedFiles = completedFiles,
                    verifiedFiles = verifiedFiles,
                    overallBytesTransferred = completedBytes,
                    bytesPerSecond = speed,
                    estimatedSecondsRemaining = eta
                )
            )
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
        RecoveryExplorerReducer.updateItemStatus(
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
            val overall = (completedBytesBefore + clamped).coerceAtMost(totalBytes)
            val elapsedMs = (nowMs() - batchStartMs).coerceAtLeast(1L)
            val speed = (overall * MILLIS_PER_SEC) / elapsedMs
            val eta = computeEtaSeconds(totalBytes - overall, speed)
            RecoveryExplorerReducer.updateItemStatus(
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
                        overallBytesTransferred = overall,
                        bytesPerSecond = speed,
                        estimatedSecondsRemaining = eta
                    )
                )
            }
        }
        val verified = result.verificationStatus.name == "VERIFIED"
        RecoveryExplorerReducer.updateItemStatus(
            mutableState,
            target.remotePath,
            FileItemTransferStatus.Completed(sha256Verified = verified)
        )
        return verified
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
        RecoveryExplorerReducer.markActiveItems(mutableState, paused = false)
        mutableState.update {
            it.copy(transferPhase = RecoveryTransferPhase.ERROR, error = mapped)
        }
    }

    private companion object {
        const val MILLIS_PER_SEC = 1_000L
    }
}

private fun computeEtaSeconds(remainingBytes: Long, speedBps: Long): Long? =
    if (remainingBytes > 0L && speedBps > 0L) {
        (remainingBytes / speedBps).coerceAtLeast(1L)
    } else {
        null
    }

internal class ThumbnailFetchCoordinator(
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

internal class DirectorySizeCoordinator(
    private val gateway: FileRecoveryGateway,
    private val mutableState: MutableStateFlow<FileRecoveryUiState>
) {
    fun launchMeasure(
        scope: CoroutineScope,
        deviceId: String,
        dirPath: String,
        directories: List<ExplorerEntry>
    ): Job = scope.launch {
        val semaphore = Semaphore(MAX_CONCURRENT_DU)
        coroutineScope {
            directories.map { entry ->
                async {
                    semaphore.withPermit {
                        if (mutableState.value.deviceId == deviceId &&
                            mutableState.value.explorerPath == dirPath
                        ) {
                            val usage = runCatching {
                                gateway.measureDirectory(deviceId, entry.remotePath)
                            }.getOrNull()
                            if (mutableState.value.deviceId == deviceId &&
                                mutableState.value.explorerPath == dirPath
                            ) {
                                RecoveryExplorerReducer.applyDirectoryUsage(
                                    mutableState = mutableState,
                                    remoteDirPath = entry.remotePath,
                                    usage = usage,
                                    failed = usage == null
                                )
                            }
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private companion object {
        const val MAX_CONCURRENT_DU = 2
    }
}

internal fun ExplorerEntry.toRecoverableFileItem(): RecoverableFileItem {
    val relative = when {
        remotePath.startsWith("/sdcard/") -> remotePath.removePrefix("/sdcard/")
        else -> remotePath.trimStart('/')
    }
    val parent = remotePath.substringBeforeLast('/', "").substringAfterLast('/', "")
    return RecoverableFileItem(
        remotePath = remotePath,
        name = name,
        parentFolder = parent,
        relativePath = relative,
        sizeBytes = sizeBytes,
        modifiedEpochSeconds = modifiedEpochSeconds,
        mediaKind = classifyMediaKind(name)
    )
}
