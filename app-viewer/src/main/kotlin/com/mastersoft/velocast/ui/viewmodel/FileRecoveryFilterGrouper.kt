package com.mastersoft.velocast.ui.viewmodel

import com.mastersoft.velocast.client.DefaultDeviceReadinessProvider
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.DeviceReadiness
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.launcher.adb.PrepareStepId
import java.util.Locale

internal object RecoveryDeviceSync {
    fun applyDeviceList(
        state: FileRecoveryUiState,
        devices: List<Device>,
        selectedId: String
    ): FileRecoveryUiState {
        val options = devices.map { device ->
            RecoveryDeviceOptionUi(
                id = device.id,
                displayName = device.displayName,
                modelName = device.model,
                method = device.method,
                status = resolveDeviceStatus(device),
                isSelected = device.id == selectedId
            )
        }
        val selected = options.firstOrNull { it.id == selectedId }
        return state.copy(
            deviceId = selectedId,
            deviceName = selected?.displayName.orEmpty(),
            deviceStatus = selected?.status ?: DeviceStatus.Offline,
            pairedDevices = options
        )
    }

    fun resolveSelectedDeviceId(
        currentId: String,
        preferredId: String,
        devices: List<Device>
    ): String {
        val matchingCurrent = currentId.takeIf { id ->
            id.isNotBlank() && devices.any { it.id == id }
        }
        val matchingPreferred = preferredId.takeIf { id ->
            id.isNotBlank() && devices.any { it.id == id }
        }
        val firstReady = devices.firstOrNull { resolveDeviceStatus(it) == DeviceStatus.Ready }?.id
        return matchingCurrent
            ?: matchingPreferred
            ?: firstReady
            ?: devices.firstOrNull()?.id
            ?: currentId
    }

    private fun resolveDeviceStatus(device: Device): DeviceStatus {
        val unresolved = (PrepareStepId.entries.size - device.preparedItems.size).coerceAtLeast(0)
        return when {
            DefaultDeviceReadinessProvider.readinessOf(device) == DeviceReadiness.OFFLINE ->
                DeviceStatus.Offline

            unresolved > 0 ||
                DefaultDeviceReadinessProvider.readinessOf(device) ==
                DeviceReadiness.NEEDS_ATTENTION -> DeviceStatus.NeedsAttention

            else -> DeviceStatus.Ready
        }
    }
}

internal object RecoverySorter {
    fun recomputeAll(state: FileRecoveryUiState): FileRecoveryUiState {
        val sortedFolders = sortFolders(state.mediaFolders, state.sortField, state.sortAscending)
        val sortedPhotos = sortItems(state.albumItems, state.sortField, state.sortAscending)
        val sortedExplorer = sortExplorer(
            state.explorerEntries,
            state.sortField,
            state.sortAscending
        )
        val selFolders = sortedFolders.filter { it.isSelected }
        val selMediaCount = state.selectedMediaItems.size
        val selMediaBytes = state.selectedMediaItems.values.sumOf { it.sizeBytes }
        return state.copy(
            mediaFolders = sortedFolders,
            totalMediaItemCount = sortedFolders.sumOf { it.summary.itemCount },
            totalMediaBytes = sortedFolders.sumOf { it.summary.totalBytes },
            selectedFolderCount = selFolders.size,
            selectedFolderItemCount = selFolders.sumOf { it.summary.itemCount },
            selectedFolderBytes = selFolders.sumOf { it.summary.totalBytes },
            albumItems = sortedPhotos,
            selectedPhotoCount = selMediaCount,
            selectedPhotoBytes = selMediaBytes,
            explorerEntries = sortedExplorer
        )
    }

    fun sortFolders(
        folders: List<MediaFolderUi>,
        field: RecoverySortField,
        ascending: Boolean
    ): List<MediaFolderUi> {
        val cmp = when (field) {
            RecoverySortField.DATE -> compareBy<MediaFolderUi>(
                { it.summary.latestModifiedEpochSeconds },
                { it.summary.name.lowercase(Locale.ROOT) }
            )

            RecoverySortField.SIZE -> compareBy<MediaFolderUi>(
                { it.summary.totalBytes },
                { it.summary.name.lowercase(Locale.ROOT) }
            )

            RecoverySortField.NAME -> compareBy<MediaFolderUi>(
                { it.summary.name.lowercase(Locale.ROOT) },
                { it.summary.latestModifiedEpochSeconds }
            )
        }
        return folders.sortedWith(if (ascending) cmp else cmp.reversed())
    }

    fun sortItems(
        items: List<RecoverableItemUi>,
        field: RecoverySortField,
        ascending: Boolean
    ): List<RecoverableItemUi> {
        val cmp = when (field) {
            RecoverySortField.DATE -> compareBy<RecoverableItemUi>(
                { it.item.modifiedEpochSeconds },
                { it.item.name.lowercase(Locale.ROOT) }
            )

            RecoverySortField.SIZE -> compareBy<RecoverableItemUi>(
                { it.item.sizeBytes },
                { it.item.name.lowercase(Locale.ROOT) }
            )

            RecoverySortField.NAME -> compareBy<RecoverableItemUi>(
                { it.item.name.lowercase(Locale.ROOT) },
                { it.item.modifiedEpochSeconds }
            )
        }
        return items.sortedWith(if (ascending) cmp else cmp.reversed())
    }

    fun sortExplorer(
        entries: List<ExplorerEntryUi>,
        field: RecoverySortField,
        ascending: Boolean
    ): List<ExplorerEntryUi> {
        val cmp = when (field) {
            RecoverySortField.DATE -> compareBy<ExplorerEntryUi>(
                { it.entry.modifiedEpochSeconds },
                { it.entry.name.lowercase(Locale.ROOT) }
            )

            RecoverySortField.SIZE -> compareBy<ExplorerEntryUi>(
                { it.effectiveSizeBytes },
                { it.entry.name.lowercase(Locale.ROOT) }
            )

            RecoverySortField.NAME -> compareBy<ExplorerEntryUi>(
                { it.entry.name.lowercase(Locale.ROOT) },
                { it.entry.modifiedEpochSeconds }
            )
        }
        val ordered = entries.sortedWith(if (ascending) cmp else cmp.reversed())
        return ordered.sortedByDescending { it.entry.isDirectory }
    }
}
