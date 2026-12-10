package com.mastersoft.velocast.ui.viewmodel

import com.mastersoft.velocast.NoOpRecoveryTransferNotifier
import com.mastersoft.velocast.RecoveryTransferNotifier
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbDirectoryUsage
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal data class CancelCleanupRequest(
    val destinationTreeUri: String,
    val items: List<RecoverableFileItem>
)

internal class RecoveryTransferCoordinator(
    private val scope: CoroutineScope,
    private val deviceIdProvider: () -> String,
    private val gateway: FileRecoveryGateway,
    private val mutableState: MutableStateFlow<FileRecoveryUiState>,
    private val knownExplorerEntries: Map<String, ExplorerEntry>,
    private val recordDiagnosticEvent: (String, String, LogLevel) -> Unit,
    private val nowMs: () -> Long,
    private val notifier: RecoveryTransferNotifier = NoOpRecoveryTransferNotifier
) {
    private val completedPaths = HashSet<String>()
    private val transferGeneration = AtomicLong(0L)
    private var lastTargets: List<RecoverableFileItem> = emptyList()
    private var transferJob: Job? = null

    @Volatile
    private var activeTracker: BatchProgressTracker? = null

    fun clearSession() {
        transferGeneration.incrementAndGet()
        transferJob?.cancel()
        transferJob = null
        activeTracker = null
        completedPaths.clear()
        lastTargets = emptyList()
        notifier.cancel()
    }

    fun launch(resumeOnly: Boolean, explicitSingleItem: RecoverableFileItem? = null) {
        transferJob?.cancel()
        val generation = transferGeneration.incrementAndGet()
        transferJob = scope.launch {
            runTransfer(generation, resumeOnly, explicitSingleItem)
        }
    }

    fun stopTransfer(cancel: Boolean) {
        transferGeneration.incrementAndGet()
        val activeJob = transferJob
        transferJob = null
        activeJob?.cancel()
        val tracker = activeTracker
        activeTracker = null
        if (cancel) {
            val cleanup = RecoveryTransferStateOps.applyCancel(
                mutableState = mutableState,
                notifier = notifier,
                lastTargets = lastTargets,
                completedPaths = completedPaths
            )
            lastTargets = emptyList()
            if (cleanup != null) {
                scope.launch {
                    activeJob?.join()
                    for (item in cleanup.items) {
                        runCatching { gateway.deletePartialFile(item, cleanup.destinationTreeUri) }
                    }
                }
            }
        } else {
            RecoveryTransferStateOps.applyPause(mutableState, notifier, tracker)
        }
    }

    fun onCleared() {
        transferGeneration.incrementAndGet()
        transferJob?.cancel()
        transferJob = null
        activeTracker = null
        if (mutableState.value.transferPhase == RecoveryTransferPhase.TRANSFERRING) {
            val prog = mutableState.value.progress
            notifier.showInterrupted(prog.completedFiles, prog.totalFiles)
        }
    }

    private suspend fun runTransfer(
        generation: Long,
        resumeOnly: Boolean,
        explicitSingleItem: RecoverableFileItem?
    ) {
        val job = currentCoroutineContext()[Job]
        val state = mutableState.value
        val destUri = state.destinationTreeUri
        val deviceId = deviceIdProvider()
        if (destUri == null || deviceId.isBlank() || !isActiveGeneration(generation, job)) return
        mutableState.update {
            it.copy(
                transferPhase = RecoveryTransferPhase.TRANSFERRING,
                isTransferSheetOpen = true,
                error = null
            )
        }
        try {
            val allTargets = resolveAllTargets(
                generation,
                job,
                deviceId,
                state,
                resumeOnly,
                explicitSingleItem
            )
            if (!isActiveGeneration(generation, job)) return
            val remaining = allTargets.filter { it.remotePath !in completedPaths }
            if (remaining.isEmpty()) {
                val destLabel = state.destinationLabel.orEmpty().ifBlank { DEFAULT_DEST_LABEL }
                mutableState.update { it.copy(transferPhase = RecoveryTransferPhase.COMPLETED) }
                notifier.showCompleted(allTargets.size, destLabel)
            } else {
                executeBatch(generation, job, deviceId, allTargets, remaining, destUri)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AdbClientException) {
            handleTransferError(generation, job, e)
        } catch (e: IOException) {
            handleTransferError(generation, job, e)
        } catch (e: SecurityException) {
            handleTransferError(generation, job, e)
        } catch (e: IllegalStateException) {
            handleTransferError(generation, job, e)
        }
    }

    private fun handleTransferError(generation: Long, job: Job?, e: Throwable) {
        if (isActiveGeneration(generation, job)) {
            activeTracker = null
            RecoveryTransferStateOps.applyError(mutableState, notifier, recordDiagnosticEvent, e)
        }
    }

    private suspend fun resolveAllTargets(
        generation: Long,
        job: Job?,
        deviceId: String,
        state: FileRecoveryUiState,
        resumeOnly: Boolean,
        explicitSingleItem: RecoverableFileItem?
    ): List<RecoverableFileItem> {
        if (resumeOnly && lastTargets.isNotEmpty()) return lastTargets
        completedPaths.clear()
        val resolved = RecoveryTargetResolver.resolve(
            gateway = gateway,
            deviceId = deviceId,
            state = state,
            knownExplorerEntries = knownExplorerEntries,
            explicitSingleItem = explicitSingleItem
        )
        if (isActiveGeneration(generation, job)) {
            lastTargets = resolved
        }
        return resolved
    }

    private suspend fun executeBatch(
        generation: Long,
        job: Job?,
        deviceId: String,
        allTargets: List<RecoverableFileItem>,
        remaining: List<RecoverableFileItem>,
        destUri: String
    ) {
        val totalFiles = allTargets.size
        val totalBytes = allTargets.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val priorCompletedBytes = allTargets
            .filter { it.remotePath in completedPaths }
            .sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val tracker = BatchProgressTracker(
            totalFiles = totalFiles,
            totalBytes = totalBytes,
            priorCompletedBytes = priorCompletedBytes,
            nowMs = nowMs,
            initialCompletedFiles = totalFiles - remaining.size
        )
        activeTracker = tracker
        if (isActiveGeneration(generation, job)) {
            RecoveryTransferStateOps.seedBatch(mutableState, notifier, tracker)
        }
        var idx = 0
        while (idx < remaining.size && isActiveGeneration(generation, job)) {
            currentCoroutineContext().ensureActive()
            val target = remaining[idx++]
            val verified = transferSingleFile(generation, job, deviceId, target, destUri, tracker)
            if (isActiveGeneration(generation, job)) {
                completedPaths += target.remotePath
                RecoveryTransferStateOps.emitFileDone(
                    mutableState,
                    notifier,
                    tracker,
                    target,
                    verified
                )
            }
        }
        if (isActiveGeneration(generation, job)) {
            activeTracker = null
            RecoveryTransferStateOps.finishBatch(
                mutableState,
                notifier,
                recordDiagnosticEvent,
                tracker,
                totalFiles
            )
        }
    }

    private suspend fun transferSingleFile(
        generation: Long,
        job: Job?,
        deviceId: String,
        target: RecoverableFileItem,
        destUri: String,
        tracker: BatchProgressTracker
    ): Boolean {
        tracker.startFile(target)
        if (isActiveGeneration(generation, job)) {
            RecoveryTransferStateOps.emitFileStart(mutableState, target, tracker)
        }
        val result = gateway.pullFile(
            deviceId = deviceId,
            item = target,
            destinationTreeUri = destUri
        ) { done, _ ->
            if (!isActiveGeneration(generation, job)) return@pullFile
            val emit = tracker.onFileChunk(done, target.sizeBytes) ?: return@pullFile
            if (isActiveGeneration(generation, job)) {
                RecoveryTransferStateOps.emitChunk(mutableState, notifier, target, tracker, emit)
            }
        }
        currentCoroutineContext().ensureActive()
        val verified = result.verificationStatus.name == "VERIFIED"
        if (isActiveGeneration(generation, job)) {
            RecoveryExplorerReducer.updateItemStatus(
                mutableState,
                target.remotePath,
                FileItemTransferStatus.Completed(sha256Verified = verified)
            )
        }
        return verified
    }

    private fun isActiveGeneration(generation: Long, job: Job?): Boolean =
        transferGeneration.get() == generation && (job == null || job.isActive)

    private companion object {
        const val DEFAULT_DEST_LABEL = "Selected folder"
    }
}

private object RecoveryTransferStateOps {
    private const val DEFAULT_DEST_LABEL = "Selected folder"

    fun applyPause(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        notifier: RecoveryTransferNotifier,
        tracker: BatchProgressTracker?
    ) {
        val activePath = tracker?.activeRemotePath
        if (activePath != null) {
            RecoveryExplorerReducer.updateItemStatus(
                mutableState,
                activePath,
                FileItemTransferStatus.PausedPartial(
                    tracker.activeFileBytes,
                    tracker.activeFileTotalBytes
                )
            )
        }
        RecoveryExplorerReducer.markActiveItems(mutableState, paused = true)
        mutableState.update { s ->
            val updatedProgress = if (tracker != null) {
                s.progress.copy(
                    activeFileBytes = tracker.activeFileBytes,
                    activeFileTotalBytes = tracker.activeFileTotalBytes,
                    overallBytesTransferred = maxOf(
                        s.progress.overallBytesTransferred,
                        tracker.maxOverallBytes
                    )
                )
            } else {
                s.progress
            }
            s.copy(
                transferPhase = RecoveryTransferPhase.PAUSED,
                isTransferSheetOpen = true,
                progress = updatedProgress
            )
        }
        val prog = mutableState.value.progress
        notifier.showPaused(prog.completedFiles, prog.totalFiles)
    }

    fun applyCancel(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        notifier: RecoveryTransferNotifier,
        lastTargets: List<RecoverableFileItem>,
        completedPaths: MutableSet<String>
    ): CancelCleanupRequest? {
        val destUri = mutableState.value.destinationTreeUri
        val itemsToClean = if (destUri != null) {
            lastTargets.filter { it.remotePath !in completedPaths }
        } else {
            emptyList()
        }
        completedPaths.clear()
        RecoveryExplorerReducer.clearActiveOrPausedItems(mutableState)
        mutableState.update {
            it.copy(
                transferPhase = RecoveryTransferPhase.IDLE,
                isTransferSheetOpen = false,
                progress = RecoveryProgressUi(),
                error = null
            )
        }
        notifier.cancel()
        return if (destUri != null && itemsToClean.isNotEmpty()) {
            CancelCleanupRequest(destinationTreeUri = destUri, items = itemsToClean)
        } else {
            null
        }
    }

    fun seedBatch(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        notifier: RecoveryTransferNotifier,
        tracker: BatchProgressTracker
    ) {
        mutableState.update {
            it.copy(
                progress = RecoveryProgressUi(
                    completedFiles = tracker.completedFiles,
                    totalFiles = tracker.totalFiles,
                    verifiedFiles = tracker.verifiedFiles,
                    overallBytesTransferred = tracker.maxOverallBytes,
                    overallTotalBytes = tracker.totalBytes
                )
            )
        }
        notifier.showOngoing(tracker.completedFiles, tracker.totalFiles, tracker.currentPercent())
    }

    fun emitFileStart(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        target: RecoverableFileItem,
        tracker: BatchProgressTracker
    ) {
        RecoveryExplorerReducer.updateItemStatus(
            mutableState,
            target.remotePath,
            FileItemTransferStatus.InProgress(0L, tracker.activeFileTotalBytes)
        )
        mutableState.update { s ->
            s.copy(
                progress = s.progress.copy(
                    activeFileName = target.name,
                    activeFileBytes = 0L,
                    activeFileTotalBytes = tracker.activeFileTotalBytes
                )
            )
        }
    }

    fun emitChunk(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        notifier: RecoveryTransferNotifier,
        target: RecoverableFileItem,
        tracker: BatchProgressTracker,
        emit: ProgressEmit
    ) {
        RecoveryExplorerReducer.updateItemStatus(
            mutableState,
            target.remotePath,
            FileItemTransferStatus.InProgress(emit.clampedFileBytes, emit.fileTotalBytes)
        )
        mutableState.update { s ->
            s.copy(
                progress = s.progress.copy(
                    activeFileName = target.name,
                    activeFileBytes = emit.clampedFileBytes,
                    activeFileTotalBytes = emit.fileTotalBytes,
                    overallBytesTransferred = emit.overallBytes,
                    bytesPerSecond = emit.bytesPerSecond,
                    estimatedSecondsRemaining = emit.estimatedSecondsRemaining
                )
            )
        }
        notifier.showOngoing(tracker.completedFiles, tracker.totalFiles, tracker.currentPercent())
    }

    fun emitFileDone(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        notifier: RecoveryTransferNotifier,
        tracker: BatchProgressTracker,
        target: RecoverableFileItem,
        verified: Boolean
    ) {
        val emit = tracker.completeFile(target, verified)
        mutableState.update { s ->
            s.copy(
                progress = s.progress.copy(
                    completedFiles = tracker.completedFiles,
                    verifiedFiles = tracker.verifiedFiles,
                    activeFileBytes = emit.clampedFileBytes,
                    activeFileTotalBytes = emit.fileTotalBytes,
                    overallBytesTransferred = emit.overallBytes,
                    bytesPerSecond = emit.bytesPerSecond,
                    estimatedSecondsRemaining = emit.estimatedSecondsRemaining
                )
            )
        }
        notifier.showOngoing(tracker.completedFiles, tracker.totalFiles, tracker.currentPercent())
    }

    fun finishBatch(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        notifier: RecoveryTransferNotifier,
        recordDiagnosticEvent: (String, String, LogLevel) -> Unit,
        tracker: BatchProgressTracker,
        totalFiles: Int
    ) {
        val destLabel = mutableState.value.destinationLabel.orEmpty().ifBlank { DEFAULT_DEST_LABEL }
        recordDiagnosticEvent(
            "RECOVERY_COMPLETE",
            "Recovered ${tracker.completedFiles}/$totalFiles file(s) " +
                "(${tracker.verifiedFiles} verified)",
            LogLevel.Info
        )
        mutableState.update { it.copy(transferPhase = RecoveryTransferPhase.COMPLETED) }
        notifier.showCompleted(totalFiles, destLabel)
    }

    fun applyError(
        mutableState: MutableStateFlow<FileRecoveryUiState>,
        notifier: RecoveryTransferNotifier,
        recordDiagnosticEvent: (String, String, LogLevel) -> Unit,
        e: Throwable
    ) {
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
        notifier.showInterrupted(prog.completedFiles, prog.totalFiles)
    }
}

private object RecoveryTargetResolver {
    suspend fun resolve(
        gateway: FileRecoveryGateway,
        deviceId: String,
        state: FileRecoveryUiState,
        knownExplorerEntries: Map<String, ExplorerEntry>,
        explicitSingleItem: RecoverableFileItem?
    ): List<RecoverableFileItem> {
        if (explicitSingleItem != null) return listOf(explicitSingleItem)
        return when (state.mode) {
            RecoveryMode.MEDIA -> resolveMediaTargets(gateway, deviceId, state)

            RecoveryMode.ADVANCED ->
                resolveExplorerTargets(gateway, deviceId, state, knownExplorerEntries)
        }
    }

    private suspend fun resolveMediaTargets(
        gateway: FileRecoveryGateway,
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
        out += state.selectedMediaItems.values
        return out.distinctBy { it.remotePath }
    }

    private suspend fun resolveExplorerTargets(
        gateway: FileRecoveryGateway,
        deviceId: String,
        state: FileRecoveryUiState,
        knownExplorerEntries: Map<String, ExplorerEntry>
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
}

private data class ProgressEmit(
    val clampedFileBytes: Long,
    val fileTotalBytes: Long,
    val overallBytes: Long,
    val bytesPerSecond: Long,
    val estimatedSecondsRemaining: Long?
)

private class BatchProgressTracker(
    val totalFiles: Int,
    val totalBytes: Long,
    private val priorCompletedBytes: Long,
    private val nowMs: () -> Long,
    initialCompletedFiles: Int
) {
    private val batchStartMs: Long = nowMs()
    private var lastSampleMs: Long = batchStartMs
    private var lastSampleSessionBytes: Long = 0L
    private var lastEmitMs: Long = Long.MIN_VALUE
    private var smoothedBps: Double = 0.0
    private var hasSpeedSample: Boolean = false

    var completedFiles: Int = initialCompletedFiles
        private set
    var verifiedFiles: Int = initialCompletedFiles
        private set
    var completedBytesBefore: Long = priorCompletedBytes
        private set
    var maxOverallBytes: Long = priorCompletedBytes.coerceAtMost(totalBytes)
        private set
    var activeRemotePath: String? = null
        private set
    var activeFileBytes: Long = 0L
        private set
    var activeFileTotalBytes: Long = 0L
        private set

    fun startFile(target: RecoverableFileItem) {
        activeRemotePath = target.remotePath
        activeFileBytes = 0L
        activeFileTotalBytes = target.sizeBytes.coerceAtLeast(0L)
    }

    fun onFileChunk(done: Long, targetSizeBytes: Long): ProgressEmit? {
        val cap = targetSizeBytes.coerceAtLeast(0L)
        val clamped = done.coerceIn(0L, cap)
        val rawOverall = (completedBytesBefore + clamped).coerceAtMost(totalBytes)
        val overall = maxOf(maxOverallBytes, rawOverall).coerceAtMost(totalBytes)
        maxOverallBytes = overall
        activeFileBytes = clamped
        activeFileTotalBytes = cap

        val now = nowMs()
        val isCompleteBytes = totalBytes > 0L && overall >= totalBytes
        val shouldEmit = lastEmitMs == Long.MIN_VALUE ||
            (now - lastEmitMs) >= PROGRESS_THROTTLE_MS ||
            isCompleteBytes
        if (!shouldEmit) return null

        lastEmitMs = now
        val speed = updateEwmaSpeed(overall, now)
        val eta = computeEtaSeconds((totalBytes - overall).coerceAtLeast(0L), speed)
        return ProgressEmit(
            clampedFileBytes = clamped,
            fileTotalBytes = cap,
            overallBytes = overall,
            bytesPerSecond = speed,
            estimatedSecondsRemaining = eta
        )
    }

    fun completeFile(target: RecoverableFileItem, verified: Boolean): ProgressEmit {
        val size = target.sizeBytes.coerceAtLeast(0L)
        completedBytesBefore = (completedBytesBefore + size).coerceAtMost(totalBytes)
        maxOverallBytes = maxOf(maxOverallBytes, completedBytesBefore).coerceAtMost(totalBytes)
        completedFiles += 1
        if (verified) verifiedFiles += 1
        activeRemotePath = null
        activeFileBytes = size
        activeFileTotalBytes = size

        val now = nowMs()
        lastEmitMs = now
        val speed = updateEwmaSpeed(maxOverallBytes, now)
        val eta = computeEtaSeconds((totalBytes - maxOverallBytes).coerceAtLeast(0L), speed)
        return ProgressEmit(
            clampedFileBytes = size,
            fileTotalBytes = size,
            overallBytes = maxOverallBytes,
            bytesPerSecond = speed,
            estimatedSecondsRemaining = eta
        )
    }

    fun currentPercent(): Int = if (totalBytes > 0L) {
        ((maxOverallBytes.toDouble() / totalBytes.toDouble()) * PERCENT_MAX)
            .toInt()
            .coerceIn(0, PERCENT_MAX)
    } else {
        0
    }

    private fun updateEwmaSpeed(overall: Long, now: Long): Long {
        val sessionBytes = (overall - priorCompletedBytes).coerceAtLeast(0L)
        val deltaMs = now - lastSampleMs
        if (deltaMs > 0L) {
            val deltaBytes = (sessionBytes - lastSampleSessionBytes).coerceAtLeast(0L)
            val instantBps = (deltaBytes.toDouble() * MILLIS_PER_SEC) / deltaMs.toDouble()
            smoothedBps = if (!hasSpeedSample) {
                hasSpeedSample = true
                instantBps
            } else {
                EWMA_ALPHA * instantBps + (1.0 - EWMA_ALPHA) * smoothedBps
            }
            lastSampleMs = now
            lastSampleSessionBytes = sessionBytes
        } else if (!hasSpeedSample) {
            lastSampleSessionBytes = sessionBytes
        }
        return smoothedBps.toLong().coerceAtLeast(0L)
    }

    private companion object {
        const val MILLIS_PER_SEC = 1_000L
        const val PROGRESS_THROTTLE_MS = 400L
        const val EWMA_ALPHA = 0.25
        const val PERCENT_MAX = 100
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
    private val isForegroundBusy: () -> Boolean,
    private val onThumbnailReady: (String, ByteArray) -> Unit,
    private val cacheDir: File? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val cleanupScope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher)
) {
    private val semaphore = Semaphore(MAX_CONCURRENT_THUMBS)
    private val diskMutex = Mutex()
    private val cacheGeneration = AtomicLong(0L)
    private var completedDiskWipeGen = 0L
    private val lock = Any()
    private val inFlight = HashSet<Pair<String, String>>()
    private val memoryCache = LinkedHashMap<Pair<String, String>, ThumbnailBytes>(
        MAX_MEMORY_THUMBS,
        LRU_LOAD_FACTOR,
        true
    )
    private val diskIndex = LinkedHashMap<Pair<String, String>, File>(
        MAX_DISK_THUMBS,
        LRU_LOAD_FACTOR,
        true
    )

    fun get(deviceId: String, remotePath: String): ThumbnailBytes? {
        if (deviceId.isBlank()) return null
        return synchronized(lock) { memoryCache[deviceId to remotePath] }
    }

    private fun loadFromDisk(
        key: Pair<String, String>,
        diskFile: File,
        expectedGen: Long
    ): ThumbnailBytes? {
        val bytes = runCatching { if (diskFile.isFile) diskFile.readBytes() else null }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
        val wrapped = bytes?.let(::ThumbnailBytes)
        if (wrapped != null) {
            synchronized(lock) {
                if (cacheGeneration.get() == expectedGen) {
                    putMemoryLocked(key, wrapped)
                }
            }
        }
        return wrapped
    }

    suspend fun request(item: RecoverableFileItem) {
        val targetDeviceId = deviceIdProvider()
        if (targetDeviceId.isBlank()) return
        val key = targetDeviceId to item.remotePath
        val cached = get(targetDeviceId, item.remotePath)
        if (cached != null) {
            onThumbnailReady(item.remotePath, cached.bytes)
            return
        }
        val reqGen = cacheGeneration.get()
        val diskFile = synchronized(lock) { diskIndex[key] }
        val fromDisk = diskFile?.let { file ->
            withContext(ioDispatcher) { loadFromDisk(key, file, reqGen) }
        }
        if (fromDisk != null && targetDeviceId == deviceIdProvider() &&
            cacheGeneration.get() == reqGen
        ) {
            onThumbnailReady(item.remotePath, fromDisk.bytes)
        } else if (fromDisk == null) {
            fetchUncached(targetDeviceId, item)
        }
    }

    private suspend fun fetchUncached(targetDeviceId: String, item: RecoverableFileItem) {
        val key = targetDeviceId to item.remotePath
        val fetchGen = cacheGeneration.get()
        val shouldFetch = !isForegroundBusy() && synchronized(lock) {
            cacheGeneration.get() == fetchGen && inFlight.add(key)
        }
        if (!shouldFetch) return
        try {
            semaphore.withPermit {
                if (!isForegroundBusy() &&
                    targetDeviceId == deviceIdProvider() &&
                    cacheGeneration.get() == fetchGen
                ) {
                    val bytes = runCatching {
                        gateway.fetchThumbnail(targetDeviceId, item)
                    }.getOrNull()?.takeIf { it.isNotEmpty() }
                    if (bytes != null &&
                        targetDeviceId == deviceIdProvider() &&
                        cacheGeneration.get() == fetchGen
                    ) {
                        val committed = put(key, ThumbnailBytes(bytes), fetchGen)
                        if (committed) {
                            onThumbnailReady(item.remotePath, bytes)
                        }
                    }
                }
            }
        } finally {
            synchronized(lock) {
                if (cacheGeneration.get() == fetchGen) {
                    inFlight.remove(key)
                }
            }
        }
    }

    fun clear() {
        val clearedGen = cacheGeneration.incrementAndGet()
        synchronized(lock) {
            inFlight.clear()
            memoryCache.clear()
            diskIndex.clear()
        }
        cacheDir?.let { dir ->
            cleanupScope.launch(ioDispatcher) {
                diskMutex.withLock {
                    if (completedDiskWipeGen < clearedGen) {
                        runCatching { dir.deleteRecursively() }
                        completedDiskWipeGen = clearedGen
                    }
                }
            }
        }
    }

    private suspend fun put(
        key: Pair<String, String>,
        value: ThumbnailBytes,
        expectedGen: Long
    ): Boolean {
        var evicted: Pair<Pair<String, String>, ThumbnailBytes>? = null
        val accepted = synchronized(lock) {
            if (cacheGeneration.get() != expectedGen) {
                false
            } else {
                evicted = putMemoryLocked(key, value)
                true
            }
        }
        if (!accepted) return false
        val dir = cacheDir
        if (dir != null) {
            val targetKey = evicted?.first ?: key
            val targetBytes = evicted?.second ?: value
            withContext(ioDispatcher) {
                writeDiskEntry(dir, targetKey, targetBytes.bytes, expectedGen)
            }
        }
        return cacheGeneration.get() == expectedGen
    }

    private fun putMemoryLocked(
        key: Pair<String, String>,
        value: ThumbnailBytes
    ): Pair<Pair<String, String>, ThumbnailBytes>? {
        memoryCache[key] = value
        return if (memoryCache.size > MAX_MEMORY_THUMBS) {
            val eldest = memoryCache.entries.iterator().next()
            val pair = eldest.key to eldest.value
            memoryCache.remove(eldest.key)
            pair
        } else {
            null
        }
    }

    private suspend fun writeDiskEntry(
        dir: File,
        key: Pair<String, String>,
        bytes: ByteArray,
        expectedGen: Long
    ) {
        diskMutex.withLock {
            val currentGen = cacheGeneration.get()
            if (currentGen == expectedGen) {
                if (completedDiskWipeGen < currentGen) {
                    runCatching { dir.deleteRecursively() }
                    completedDiskWipeGen = currentGen
                }
                val file = runCatching {
                    if (!dir.exists()) dir.mkdirs()
                    val outFile = File(dir, "${hashKey(key)}.bin")
                    outFile.writeBytes(bytes)
                    outFile
                }.getOrNull()
                if (file != null) {
                    var fileToDelete: File? = null
                    synchronized(lock) {
                        if (cacheGeneration.get() != expectedGen) {
                            fileToDelete = file
                        } else {
                            diskIndex[key] = file
                            if (diskIndex.size > MAX_DISK_THUMBS) {
                                val eldest = diskIndex.entries.iterator().next()
                                fileToDelete = eldest.value
                                diskIndex.remove(eldest.key)
                            }
                        }
                    }
                    fileToDelete?.let { runCatching { it.delete() } }
                }
            }
        }
    }

    private fun hashKey(key: Pair<String, String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${key.first}\u0000${key.second}".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MAX_CONCURRENT_THUMBS = 2
        const val MAX_MEMORY_THUMBS = 256
        const val MAX_DISK_THUMBS = 512
        const val LRU_LOAD_FACTOR = 0.75f
    }
}

internal class DirectorySizeCoordinator(
    private val gateway: FileRecoveryGateway,
    private val mutableState: MutableStateFlow<FileRecoveryUiState>
) {
    private val sizeCache = HashMap<Pair<String, String>, AdbDirectoryUsage>()

    fun getCached(deviceId: String, remoteDirPath: String): AdbDirectoryUsage? =
        synchronized(sizeCache) { sizeCache[deviceId to remoteDirPath] }

    fun clear() {
        synchronized(sizeCache) { sizeCache.clear() }
    }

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
                            if (usage != null) {
                                synchronized(sizeCache) {
                                    sizeCache[deviceId to entry.remotePath] = usage
                                }
                            }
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
