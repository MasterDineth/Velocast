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

/** Display layout mode for `FileRecoveryScreen`. */
enum class RecoveryViewMode {
    GRID,
    LIST
}

/** Media category filter chips in the Style A gallery toolbar. */
enum class RecoveryMediaFilter {
    ALL,
    PHOTOS,
    VIDEOS,
    DOCS
}

/** Sort cycler order in the Style A gallery toolbar. */
enum class RecoverySortOrder {
    NEWEST,
    LARGEST,
    NAME_ASC;

    fun next(): RecoverySortOrder = when (this) {
        NEWEST -> LARGEST
        LARGEST -> NAME_ASC
        NAME_ASC -> NEWEST
    }
}

/** Date section buckets used to group gallery items. */
enum class RecoveryDateGroup {
    TODAY,
    YESTERDAY,
    EARLIER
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

/** Date-grouped gallery section with per-group select-all state. */
@Immutable
data class RecoveryDateSectionUi(
    val group: RecoveryDateGroup,
    val items: List<RecoverableItemUi>,
    val allSelectedInGroup: Boolean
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
    val overallTotalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L
)

/** Immutable UI state for `FileRecoveryScreen` (`S18A`). */
@Immutable
data class FileRecoveryUiState(
    val deviceId: String,
    val deviceName: String = "",
    val deviceStatus: DeviceStatus = DeviceStatus.Offline,
    val pairedDevices: List<RecoveryDeviceOptionUi> = emptyList(),
    val isDevicePickerOpen: Boolean = false,
    val activePreset: RescuePreset? = null,
    val presetTotalBytes: Map<RescuePreset, Long> = emptyMap(),
    val isScanning: Boolean = false,
    val viewMode: RecoveryViewMode = RecoveryViewMode.GRID,
    val searchQuery: String = "",
    val mediaFilter: RecoveryMediaFilter = RecoveryMediaFilter.ALL,
    val sortOrder: RecoverySortOrder = RecoverySortOrder.NEWEST,
    val items: List<RecoverableItemUi> = emptyList(),
    val visibleSections: List<RecoveryDateSectionUi> = emptyList(),
    val visibleItemCount: Int = 0,
    val selectedCount: Int = 0,
    val totalSelectedSizeBytes: Long = 0L,
    val destinationTreeUri: String? = null,
    val destinationLabel: String? = null,
    val transferPhase: RecoveryTransferPhase = RecoveryTransferPhase.IDLE,
    val isTransferSheetOpen: Boolean = false,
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
    data object OpenDevicePicker : FileRecoveryAction
    data object DismissDevicePicker : FileRecoveryAction
    data class SelectDevice(val deviceId: String) : FileRecoveryAction
    data class SelectPreset(val preset: RescuePreset) : FileRecoveryAction
    data class SearchQueryChanged(val query: String) : FileRecoveryAction
    data object CycleSortOrder : FileRecoveryAction
    data class SetMediaFilter(val filter: RecoveryMediaFilter) : FileRecoveryAction
    data object ResetFilters : FileRecoveryAction
    data class ToggleSelection(val remotePath: String) : FileRecoveryAction
    data class ToggleGroupSelection(val group: RecoveryDateGroup) : FileRecoveryAction
    data object SelectAll : FileRecoveryAction
    data object ClearSelection : FileRecoveryAction
    data class SetViewMode(val mode: RecoveryViewMode) : FileRecoveryAction
    data object ChooseDestination : FileRecoveryAction
    data class DestinationSelected(val treeUri: String, val displayName: String) :
        FileRecoveryAction
    data object StartRecovery : FileRecoveryAction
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

internal fun formatTransferSpeedMbPerSec(bytesPerSecond: Long): String {
    val mbPerSec = bytesPerSecond.coerceAtLeast(0L).toDouble() / MIB.toDouble()
    return String.format(Locale.US, "%.1f MB/s", mbPerSec)
}

internal fun formatShortTimestamp(
    epochSeconds: Long,
    zoneId: ZoneId = ZoneId.systemDefault()
): String {
    if (epochSeconds <= 0L) return ""
    val zoned = Instant.ofEpochSecond(epochSeconds).atZone(zoneId)
    return SHORT_TIMESTAMP_FORMATTER.format(zoned)
}

private val SHORT_TIMESTAMP_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US)

private const val KIB = 1_024L
private const val MIB = 1_024L * 1_024L
private const val GIB = 1_024L * 1_024L * 1_024L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3_600L
