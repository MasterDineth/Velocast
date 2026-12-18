package com.mastersoft.velocast.ui.viewmodel

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.DefaultDeviceReadinessProvider
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.DeviceReadiness
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.launcher.adb.PrepareStepId
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Immutable summary item rendered in a `:designsystem` `DeviceCard`. */
@Immutable
data class DeviceListItemUi(
    val id: String,
    val displayName: String,
    val modelName: String?,
    val lastSeenMs: Long,
    val status: DeviceStatus,
    @StringRes val fixHintRes: Int?,
    val unresolvedPrepareCount: Int,
    val method: LaunchMethod
)

/** Immutable UI state for the Devices home screen (phone list + expanded tablet detail selection). */
@Immutable
data class DevicesUiState(
    val isLoading: Boolean = true,
    val devices: List<DeviceListItemUi> = emptyList(),
    val selectedDeviceId: String? = null,
    val autoConnectEnabled: Boolean = true,
    val activeError: ViewerErrorUiModel? = null,
    val renameDialogDevice: DeviceListItemUi? = null,
    val forgetDialogDevice: DeviceListItemUi? = null
)

/** One-shot navigation/UI events emitted by [DevicesViewModel]. */
sealed interface DevicesEvent {
    data object NavigateToAddDevice : DevicesEvent
    data object NavigateToUsbPairing : DevicesEvent
    data class NavigateToDeviceDetails(val deviceId: String) : DevicesEvent
    data class NavigateToConnecting(val deviceId: String) : DevicesEvent
    data object NavigateToRescueGuide : DevicesEvent
    data object NavigateToSettings : DevicesEvent
    data object ShowDiagnosticsCopied : DevicesEvent
}

private data class DevicesModalState(
    val selectedDeviceId: String? = null,
    val renameDeviceId: String? = null,
    val forgetDeviceId: String? = null,
    val dismissedError: Boolean = false
)

/** ViewModel for the Devices home screen (`S13A`). */
class DevicesViewModel(
    private val deviceStore: DeviceStore,
    private val sessionGateway: ViewerSessionGateway
) : ViewModel() {
    private val modalState = MutableStateFlow(DevicesModalState())
    private val eventChannel = Channel<DevicesEvent>(Channel.BUFFERED)
    val events: Flow<DevicesEvent> = eventChannel.receiveAsFlow()

    val uiState: StateFlow<DevicesUiState> = combine(
        deviceStore.devices,
        sessionGateway.coordinatorState,
        sessionGateway.autoConnectEnabled,
        modalState
    ) { devices, coordinator, autoConnect, modals ->
        buildDevicesUiState(devices, coordinator, autoConnect, modals)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = DevicesUiState(isLoading = true)
    )

    fun onConnect(deviceId: String) {
        modalState.value = modalState.value.copy(dismissedError = false)
        sessionGateway.connectDevice(deviceId)
        eventChannel.trySend(DevicesEvent.NavigateToConnecting(deviceId))
    }

    fun onSelectDevice(deviceId: String) {
        modalState.value = modalState.value.copy(selectedDeviceId = deviceId)
    }

    fun onOpenDetails(deviceId: String) {
        modalState.value = modalState.value.copy(selectedDeviceId = deviceId)
        eventChannel.trySend(DevicesEvent.NavigateToDeviceDetails(deviceId))
    }

    fun onAddDevice() {
        eventChannel.trySend(DevicesEvent.NavigateToAddDevice)
    }

    fun onToggleAutoConnect(enabled: Boolean) {
        sessionGateway.setAutoConnectEnabled(enabled)
    }

    fun setRenameDevice(deviceId: String?) {
        modalState.value = modalState.value.copy(renameDeviceId = deviceId)
    }

    fun onConfirmRename(deviceId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isNotEmpty()) {
            deviceStore.get(deviceId)?.let { existing ->
                deviceStore.upsert(existing.copy(displayName = trimmed))
            }
        }
        modalState.value = modalState.value.copy(renameDeviceId = null)
    }

    fun setForgetDevice(deviceId: String?) {
        modalState.value = modalState.value.copy(forgetDeviceId = deviceId)
    }

    fun onConfirmForget(deviceId: String) {
        deviceStore.delete(deviceId)
        modalState.value = modalState.value.copy(forgetDeviceId = null)
    }

    fun onCopyDiagnostics() {
        sessionGateway.copyDiagnostics()
        eventChannel.trySend(DevicesEvent.ShowDiagnosticsCopied)
    }

    fun onErrorFix(action: ErrorFixAction) {
        when (action) {
            ErrorFixAction.OpenRescueGuide ->
                eventChannel.trySend(DevicesEvent.NavigateToRescueGuide)

            ErrorFixAction.ConnectUsb ->
                eventChannel.trySend(DevicesEvent.NavigateToUsbPairing)

            ErrorFixAction.OpenAddDevice ->
                eventChannel.trySend(DevicesEvent.NavigateToAddDevice)

            ErrorFixAction.RemoveDevice -> {
                val active = sessionGateway.coordinatorState.value as? CoordinatorState.Active
                val activeDeviceId = active?.device?.id
                viewModelScope.launch {
                    sessionGateway.disconnect()
                    if (activeDeviceId != null) {
                        deviceStore.delete(activeDeviceId)
                    }
                }
            }

            ErrorFixAction.CopyDiagnostics -> onCopyDiagnostics()

            ErrorFixAction.Retry -> sessionGateway.retryNow()

            ErrorFixAction.OpenUnlockHelper ->
                eventChannel.trySend(DevicesEvent.NavigateToSettings)

            ErrorFixAction.WakeDevice -> Unit

            ErrorFixAction.GiveUp -> viewModelScope.launch { sessionGateway.disconnect() }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

private fun buildDevicesUiState(
    devices: List<Device>,
    coordinator: CoordinatorState,
    autoConnect: Boolean,
    modals: DevicesModalState
): DevicesUiState {
    val items = devices.map { device -> mapDeviceItem(device, coordinator) }
    val selectedId = modals.selectedDeviceId
        ?.takeIf { id -> items.any { it.id == id } }
        ?: items.firstOrNull()?.id
    val activeError = if (modals.dismissedError) {
        null
    } else {
        extractActiveError(coordinator)
    }
    return DevicesUiState(
        isLoading = false,
        devices = items,
        selectedDeviceId = selectedId,
        autoConnectEnabled = autoConnect,
        activeError = activeError,
        renameDialogDevice = items.firstOrNull { it.id == modals.renameDeviceId },
        forgetDialogDevice = items.firstOrNull { it.id == modals.forgetDeviceId }
    )
}

internal fun mapDeviceItem(device: Device, coordinator: CoordinatorState): DeviceListItemUi {
    val unresolvedCount = (PrepareStepId.entries.size - device.preparedItems.size).coerceAtLeast(0)
    val active = coordinator as? CoordinatorState.Active
    val isThisDeviceActive = active != null && active.device.id == device.id
    val status = resolveDeviceStatus(device, unresolvedCount, active, isThisDeviceActive)
    val fixHintRes = when (status) {
        DeviceStatus.Offline -> R.string.devices_hint_offline
        DeviceStatus.NeedsAttention -> R.string.devices_hint_needs_prepare
        DeviceStatus.Ready, DeviceStatus.Connecting -> null
    }
    return DeviceListItemUi(
        id = device.id,
        displayName = device.displayName,
        modelName = device.model,
        lastSeenMs = device.lastSeen,
        status = status,
        fixHintRes = fixHintRes,
        unresolvedPrepareCount = unresolvedCount,
        method = device.method
    )
}

private fun resolveDeviceStatus(
    device: Device,
    unresolvedCount: Int,
    active: CoordinatorState.Active?,
    isThisDeviceActive: Boolean
): DeviceStatus = when {
    isThisDeviceActive && active != null -> when (active.sessionState) {
        is SessionState.Discovering,
        is SessionState.Connecting,
        is SessionState.StartingServer,
        is SessionState.Handshaking,
        is SessionState.Reconnecting -> DeviceStatus.Connecting

        is SessionState.Failed -> DeviceStatus.Offline

        is SessionState.Streaming,
        is SessionState.Paused,
        SessionState.Idle -> if (unresolvedCount > 0) {
            DeviceStatus.NeedsAttention
        } else {
            DeviceStatus.Ready
        }
    }

    DefaultDeviceReadinessProvider.readinessOf(device) == DeviceReadiness.OFFLINE ->
        DeviceStatus.Offline

    unresolvedCount > 0 ||
        DefaultDeviceReadinessProvider.readinessOf(device) == DeviceReadiness.NEEDS_ATTENTION ->
        DeviceStatus.NeedsAttention

    else -> DeviceStatus.Ready
}

private fun extractActiveError(coordinator: CoordinatorState): ViewerErrorUiModel? {
    val active = coordinator as? CoordinatorState.Active ?: return null
    val sessionError = when (val state = active.sessionState) {
        is SessionState.Failed -> state.error
        is SessionState.Reconnecting -> state.lastError
        else -> null
    }
    return sessionError?.let { ViewerErrorMapper.map(it) }
}
