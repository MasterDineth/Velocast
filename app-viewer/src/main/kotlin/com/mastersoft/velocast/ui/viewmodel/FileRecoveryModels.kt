package com.mastersoft.velocast.ui.viewmodel

import androidx.compose.runtime.Immutable
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import com.mastersoft.velocast.ui.navigation.PairingOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Top-level mode switch on `FileRecoveryScreen` (`S18A`). */
enum class RecoveryMode {
    MEDIA,
    ADVANCED
}

/** Display layout mode for Photos & Videos (applies to both album list and drilldown). */
enum class RecoveryViewMode {
    GRID,
    LIST
}

/** Sort field shared across Photos & Videos and Advanced Explorer. */
enum class RecoverySortField {
    DATE,
    SIZE,
    NAME
}

/** High-level recovery transfer phase. */
enum class RecoveryTransferPhase {
    IDLE,
    TRANSFERRING,
    PAUSED,
    COMPLETED,
    ERROR
}

/** Per-item transfer status rendered inside the gallery/list. */
sealed interface FileItemTransferStatus {
    data object Idle : FileItemTransferStatus
    data class InProgress(val bytesTransferred: Long, val totalBytes: Long) : FileItemTransferStatus
    data class PausedPartial(val bytesTransferred: Long, val totalBytes: Long) :
        FileItemTransferStatus
    data class Completed(val sha256Verified: Boolean) : FileItemTransferStatus
    data object Failed : FileItemTransferStatus
}

/** Immutable thumbnail/preview payload wrapper so Compose avoids unnecessary recomposition. */
@Immutable
class ThumbnailBytes(val bytes: ByteArray) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is ThumbnailBytes && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = bytes.contentHashCode()
}

/** UI model for a discovered media folder card/row (`S18A`). */
@Immutable
data class MediaFolderUi(
    val summary: MediaFolderSummary,
    val isSelected: Boolean = false,
    val coverThumbnail: ThumbnailBytes? = null
)

/** UI row/tile model combining [RecoverableFileItem] with selection and transfer state. */
@Immutable
data class RecoverableItemUi(
    val item: RecoverableFileItem,
    val isSelected: Boolean,
    val transferStatus: FileItemTransferStatus = FileItemTransferStatus.Idle,
    val thumbnail: ThumbnailBytes? = null
)

/** UI row model for an item in the Advanced `/sdcard` explorer. */
@Immutable
data class ExplorerEntryUi(
    val entry: ExplorerEntry,
    val isSelected: Boolean = false,
    val isCalculatingSize: Boolean = false,
    val calculatedSizeBytes: Long? = null,
    val calculatedItemCount: Int? = null,
    val sizeUnavailable: Boolean = false,
    val thumbnail: ThumbnailBytes? = null
) {
    val effectiveSizeBytes: Long
        get() = if (entry.isDirectory) calculatedSizeBytes ?: 0L else entry.sizeBytes

    fun mediaItemOrNull(): RecoverableFileItem? = if (entry.isDirectory) {
        null
    } else {
        entry.toRecoverableFileItem().takeIf {
            it.mediaKind == RecoverableMediaKind.IMAGE ||
                it.mediaKind == RecoverableMediaKind.VIDEO
        }
    }
}

/** State for an individual Device Data Backup card (Contacts or SMS & Calls). */
sealed interface DeviceBackupStatusUi {
    data object Idle : DeviceBackupStatusUi
    data object Running : DeviceBackupStatusUi
    data class Completed(val result: DeviceDataBackupResult) : DeviceBackupStatusUi
    data object Restricted : DeviceBackupStatusUi
    data object Failed : DeviceBackupStatusUi
}

/** Lightbox preview overlay state (`S18A`). */
@Immutable
data class LightboxPreviewUi(
    val item: RecoverableFileItem,
    val fallbackThumbnail: ThumbnailBytes?,
    val previewBytes: ThumbnailBytes? = null,
    val isLoading: Boolean = true
)

/** Paired device summary shown in the header switcher pill and modal bottom sheet. */
@Immutable
data class RecoveryDeviceOptionUi(
    val id: String,
    val displayName: String,
    val modelName: String?,
    val method: LaunchMethod,
    val status: DeviceStatus,
    val isSelected: Boolean
)

/** Live consumer transfer progress summary displayed while transferring or paused (`S18A`). */
@Immutable
data class RecoveryProgressUi(
    val completedFiles: Int = 0,
    val totalFiles: Int = 0,
    val verifiedFiles: Int = 0,
    val activeFileName: String = "",
    val activeFileBytes: Long = 0L,
    val activeFileTotalBytes: Long = 0L,
    val overallBytesTransferred: Long = 0L,
    val overallTotalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val estimatedSecondsRemaining: Long? = null
)

/** Immutable UI state for `FileRecoveryScreen` (`S18A`). */
@Immutable
data class FileRecoveryUiState(
    val deviceId: String,
    val deviceName: String = "",
    val deviceStatus: DeviceStatus = DeviceStatus.Offline,
    val pairedDevices: List<RecoveryDeviceOptionUi> = emptyList(),
    val isDevicePickerOpen: Boolean = false,
    val mode: RecoveryMode = RecoveryMode.MEDIA,
    val hasLoadedMedia: Boolean = false,
    val isScanningMedia: Boolean = false,
    val viewMode: RecoveryViewMode = RecoveryViewMode.GRID,
    val explorerViewMode: RecoveryViewMode = RecoveryViewMode.LIST,
    val sortField: RecoverySortField = RecoverySortField.NAME,
    val sortAscending: Boolean = true,
    val isSortSheetOpen: Boolean = false,
    val mediaFolders: List<MediaFolderUi> = emptyList(),
    val totalMediaItemCount: Int = 0,
    val totalMediaBytes: Long = 0L,
    val selectedFolderCount: Int = 0,
    val selectedFolderItemCount: Int = 0,
    val selectedFolderBytes: Long = 0L,
    val openAlbumPath: String? = null,
    val openAlbumTitle: String = "",
    val openAlbumItemCount: Int = 0,
    val openAlbumTotalBytes: Long = 0L,
    val albumItems: List<RecoverableItemUi> = emptyList(),
    val selectedMediaItems: Map<String, RecoverableFileItem> = emptyMap(),
    val selectedPhotoCount: Int = 0,
    val selectedPhotoBytes: Long = 0L,
    val lightbox: LightboxPreviewUi? = null,
    val explorerPath: String = DEFAULT_EXPLORER_ROOT,
    val hasLoadedExplorer: Boolean = false,
    val isLoadingExplorer: Boolean = false,
    val explorerEntries: List<ExplorerEntryUi> = emptyList(),
    val selectedExplorerPaths: Set<String> = emptySet(),
    val contactsBackupState: DeviceBackupStatusUi = DeviceBackupStatusUi.Idle,
    val smsCallsBackupState: DeviceBackupStatusUi = DeviceBackupStatusUi.Idle,
    val pendingBackupConfirmation: DeviceDataBackupKind? = null,
    val backupBannerKind: DeviceDataBackupKind? = null,
    val destinationTreeUri: String? = null,
    val destinationLabel: String? = null,
    val transferPhase: RecoveryTransferPhase = RecoveryTransferPhase.IDLE,
    val isTransferSheetOpen: Boolean = false,
    val progress: RecoveryProgressUi = RecoveryProgressUi(),
    val error: ViewerErrorUiModel? = null
) {
    val activeSelectionCount: Int
        get() = when {
            mode == RecoveryMode.ADVANCED -> selectedExplorerPaths.size
            openAlbumPath != null -> selectedPhotoCount
            else -> selectedFolderCount + selectedPhotoCount
        }

    val isBusyScanning: Boolean
        get() = isScanningMedia || isLoadingExplorer

    val canResumeRecovery: Boolean
        get() = (
            transferPhase == RecoveryTransferPhase.PAUSED ||
                transferPhase == RecoveryTransferPhase.ERROR
            ) &&
            lastTargetsCount > 0

    internal val lastTargetsCount: Int
        get() = maxOf(selectedPhotoCount, selectedFolderCount, selectedExplorerPaths.size)

    companion object {
        const val DEFAULT_EXPLORER_ROOT = "/sdcard"
    }
}

/** User interactions dispatched to [FileRecoveryViewModel]. */
sealed interface FileRecoveryAction {
    data object OpenDevicePicker : FileRecoveryAction
    data object DismissDevicePicker : FileRecoveryAction
    data class SelectDevice(val deviceId: String) : FileRecoveryAction
    data class SetMode(val mode: RecoveryMode) : FileRecoveryAction
    data object LoadFiles : FileRecoveryAction
    data object Refresh : FileRecoveryAction
    data class SetViewMode(val mode: RecoveryViewMode) : FileRecoveryAction
    data object ToggleExplorerViewMode : FileRecoveryAction
    data object OpenSortSheet : FileRecoveryAction
    data object DismissSortSheet : FileRecoveryAction
    data class SetSortField(val field: RecoverySortField) : FileRecoveryAction
    data class SetSortAscending(val ascending: Boolean) : FileRecoveryAction
    data class ToggleFolderSelection(val folderRemotePath: String) : FileRecoveryAction
    data object ToggleSelectAllFolders : FileRecoveryAction
    data object DiscardFolderSelection : FileRecoveryAction
    data class OpenAlbum(val folderRemotePath: String) : FileRecoveryAction
    data object CloseAlbum : FileRecoveryAction
    data class TogglePhotoSelection(val remotePath: String) : FileRecoveryAction
    data object SelectAllPhotos : FileRecoveryAction
    data object DiscardPhotoSelection : FileRecoveryAction
    data class OpenLightbox(val item: RecoverableFileItem) : FileRecoveryAction
    data object DismissLightbox : FileRecoveryAction
    data class SaveSingleFile(val item: RecoverableFileItem) : FileRecoveryAction
    data class OpenExplorerDir(val remotePath: String) : FileRecoveryAction
    data object NavigateExplorerUp : FileRecoveryAction
    data class ToggleExplorerSelection(val remotePath: String) : FileRecoveryAction
    data object ToggleSelectAllExplorer : FileRecoveryAction
    data object DiscardExplorerSelection : FileRecoveryAction
    data class RequestDeviceBackup(val kind: DeviceDataBackupKind) : FileRecoveryAction
    data object DismissBackupConfirmation : FileRecoveryAction
    data object ConfirmDeviceBackup : FileRecoveryAction
    data class StartDeviceBackup(val kind: DeviceDataBackupKind) : FileRecoveryAction
    data object DismissBackupBanner : FileRecoveryAction
    data object ChooseDestination : FileRecoveryAction
    data class DestinationSelected(val treeUri: String, val displayName: String) :
        FileRecoveryAction
    data object StartCopy : FileRecoveryAction
    data object PauseRecovery : FileRecoveryAction
    data object CancelRecovery : FileRecoveryAction
    data object ResumeRecovery : FileRecoveryAction
    data object OpenTransferSheet : FileRecoveryAction
    data object DismissTransferSheet : FileRecoveryAction
    data class ErrorFix(val action: ErrorFixAction) : FileRecoveryAction
}

/** One-shot events emitted by [FileRecoveryViewModel]. */
sealed interface FileRecoveryEvent {
    data object LaunchOpenDocumentTree : FileRecoveryEvent
    data object NavigateToRescueGuide : FileRecoveryEvent
    data class NavigateToAddDevice(val option: PairingOption) : FileRecoveryEvent
    data object ShowDiagnosticsCopied : FileRecoveryEvent
    data object DeviceRemoved : FileRecoveryEvent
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

internal fun formatDurationSeconds(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val hours = safe / SECONDS_PER_HOUR
    val minutes = (safe % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val secs = safe % SECONDS_PER_MINUTE
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, secs)
    }
}

internal fun formatEtaText(seconds: Long): String {
    val safe = seconds.coerceAtLeast(1L)
    return when {
        safe < SECONDS_PER_MINUTE -> "${safe}s"
        safe < SECONDS_PER_HOUR -> "${safe / SECONDS_PER_MINUTE}m ${safe % SECONDS_PER_MINUTE}s"
        else -> "${safe / SECONDS_PER_HOUR}h ${(safe % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE}m"
    }
}

internal fun formatShortTimestamp(
    epochSeconds: Long,
    zoneId: ZoneId = ZoneId.systemDefault()
): String {
    if (epochSeconds <= 0L) return ""
    val zoned = Instant.ofEpochSecond(epochSeconds).atZone(zoneId)
    return SHORT_TIMESTAMP_FORMATTER.format(zoned)
}

internal fun explorerParentPath(currentPath: String): String? {
    val normalized = currentPath.trimEnd('/')
    return if (normalized == FileRecoveryUiState.DEFAULT_EXPLORER_ROOT || '/' !in normalized) {
        null
    } else {
        val parent = normalized.substringBeforeLast('/', FileRecoveryUiState.DEFAULT_EXPLORER_ROOT)
        if (parent.length < FileRecoveryUiState.DEFAULT_EXPLORER_ROOT.length) {
            FileRecoveryUiState.DEFAULT_EXPLORER_ROOT
        } else {
            parent
        }
    }
}

internal fun resolveRecoveryBackAction(state: FileRecoveryUiState): FileRecoveryAction? {
    val hasExplorerSelection = state.mode == RecoveryMode.ADVANCED &&
        (state.selectedExplorerPaths.isNotEmpty() || state.explorerEntries.any { it.isSelected })
    val hasRootMediaSelection = state.mode == RecoveryMode.MEDIA &&
        state.openAlbumPath == null &&
        (state.selectedPhotoCount > 0 || state.selectedFolderCount > 0)
    return when {
        state.lightbox != null -> FileRecoveryAction.DismissLightbox

        state.openAlbumPath != null -> FileRecoveryAction.CloseAlbum

        hasExplorerSelection -> FileRecoveryAction.DiscardExplorerSelection

        hasRootMediaSelection -> FileRecoveryAction.DiscardFolderSelection

        state.mode == RecoveryMode.ADVANCED && explorerParentPath(state.explorerPath) != null ->
            FileRecoveryAction.NavigateExplorerUp

        else -> null
    }
}

private val SHORT_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US)

private const val KIB = 1_024L
private const val MIB = 1_024L * 1_024L
private const val GIB = 1_024L * 1_024L * 1_024L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3_600L
