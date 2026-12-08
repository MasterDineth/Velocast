package com.mastersoft.velocast.ui.viewmodel

import com.mastersoft.velocast.client.DefaultDeviceReadinessProvider
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.DeviceReadiness
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.launcher.adb.PrepareStepId
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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

internal object RecoveryFilterGrouper {
    fun recomputeDerivedState(state: FileRecoveryUiState, today: LocalDate): FileRecoveryUiState {
        val selected = state.items.filter { it.isSelected }
        val filtered = filterItems(state.items, state.mediaFilter, state.searchQuery)
        val sections = buildDateSections(filtered, state.sortOrder, today)
        return state.copy(
            visibleSections = sections,
            visibleItemCount = filtered.size,
            selectedCount = selected.size,
            totalSelectedSizeBytes = selected.sumOf { it.item.sizeBytes }
        )
    }

    private fun filterItems(
        items: List<RecoverableItemUi>,
        filter: RecoveryMediaFilter,
        query: String
    ): List<RecoverableItemUi> {
        val trimmedQuery = query.trim()
        return items.filter { itemUi ->
            val kindMatches = when (filter) {
                RecoveryMediaFilter.ALL -> true

                RecoveryMediaFilter.PHOTOS -> itemUi.item.mediaKind == RecoverableMediaKind.IMAGE

                RecoveryMediaFilter.VIDEOS -> itemUi.item.mediaKind == RecoverableMediaKind.VIDEO

                RecoveryMediaFilter.DOCS ->
                    itemUi.item.mediaKind == RecoverableMediaKind.DOCUMENT ||
                        itemUi.item.mediaKind == RecoverableMediaKind.OTHER
            }
            val queryMatches = trimmedQuery.isEmpty() ||
                itemUi.item.name.contains(trimmedQuery, ignoreCase = true) ||
                itemUi.item.parentFolder.contains(trimmedQuery, ignoreCase = true)
            kindMatches && queryMatches
        }
    }

    private fun buildDateSections(
        items: List<RecoverableItemUi>,
        sortOrder: RecoverySortOrder,
        today: LocalDate
    ): List<RecoveryDateSectionUi> {
        val yesterday = today.minusDays(1L)
        val zoneId = ZoneId.systemDefault()
        val grouped = items.groupBy { itemUi ->
            classifyDateGroup(itemUi.item.modifiedEpochSeconds, today, yesterday, zoneId)
        }
        return RecoveryDateGroup.entries.mapNotNull { group ->
            val list = grouped[group].orEmpty()
            if (list.isEmpty()) {
                null
            } else {
                val sorted = sortItems(list, sortOrder)
                RecoveryDateSectionUi(
                    group = group,
                    items = sorted,
                    allSelectedInGroup = sorted.all { it.isSelected }
                )
            }
        }
    }

    private fun classifyDateGroup(
        epochSeconds: Long,
        today: LocalDate,
        yesterday: LocalDate,
        zoneId: ZoneId
    ): RecoveryDateGroup {
        if (epochSeconds <= 0L) return RecoveryDateGroup.EARLIER
        val itemDate = Instant.ofEpochSecond(epochSeconds).atZone(zoneId).toLocalDate()
        return when {
            !itemDate.isBefore(today) -> RecoveryDateGroup.TODAY
            itemDate == yesterday -> RecoveryDateGroup.YESTERDAY
            else -> RecoveryDateGroup.EARLIER
        }
    }

    private fun sortItems(
        items: List<RecoverableItemUi>,
        sortOrder: RecoverySortOrder
    ): List<RecoverableItemUi> = when (sortOrder) {
        RecoverySortOrder.NEWEST -> items.sortedWith(
            compareByDescending<RecoverableItemUi> { it.item.modifiedEpochSeconds }
                .thenBy { it.item.name.lowercase(Locale.ROOT) }
        )

        RecoverySortOrder.LARGEST -> items.sortedWith(
            compareByDescending<RecoverableItemUi> { it.item.sizeBytes }
                .thenBy { it.item.name.lowercase(Locale.ROOT) }
        )

        RecoverySortOrder.NAME_ASC -> items.sortedWith(
            compareBy<RecoverableItemUi> { it.item.name.lowercase(Locale.ROOT) }
                .thenByDescending { it.item.modifiedEpochSeconds }
        )
    }
}
