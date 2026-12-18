package com.mastersoft.velocast.ui.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.FeatureFlags
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val MS_PER_DAY = 86_400_000L
private const val STOP_TIMEOUT_MS = 5_000L

/** Immutable UI state for the Device Details screen (`S13A`). */
@Immutable
data class DeviceDetailsUiState(
    val isLoading: Boolean = true,
    val deviceFound: Boolean = false,
    val deviceId: String = "",
    val displayName: String = "",
    val modelName: String? = null,
    val status: DeviceStatus = DeviceStatus.Offline,
    val method: LaunchMethod = LaunchMethod.ADB_WIFI,
    val lastSeenMs: Long = 0L,
    val authAgeDays: Int? = null,
    val batteryPercent: Int? = null,
    val hostAppVersion: String? = null,
    val unresolvedPrepareCount: Int = 0,
    val isOffline: Boolean = false,
    val activeError: ViewerErrorUiModel? = null,
    val showRenameDialog: Boolean = false,
    val showForgetDialog: Boolean = false,
    val fileRecoveryEnabled: Boolean = FeatureFlags.FILE_RECOVERY
)

/** One-shot events emitted by [DeviceDetailsViewModel]. */
sealed interface DeviceDetailsEvent {
    data object NavigateBackToDevices : DeviceDetailsEvent
    data class NavigateToConnecting(val deviceId: String) : DeviceDetailsEvent
    data class NavigateToPrepareCheck(val deviceId: String) : DeviceDetailsEvent
    data class NavigateToFileRecovery(val deviceId: String) : DeviceDetailsEvent
    data object NavigateToUnlockHelper : DeviceDetailsEvent
    data object NavigateToRescueGuide : DeviceDetailsEvent
    data object NavigateToUsbPairing : DeviceDetailsEvent
    data object ShowDiagnosticsCopied : DeviceDetailsEvent
}

private data class DetailsModalFlags(
    val showRenameDialog: Boolean = false,
    val showForgetDialog: Boolean = false
)

/** ViewModel backing [DeviceDetailsScreen] and the tablet two-pane right detail panel (`S13A`). */
class DeviceDetailsViewModel(
    private val deviceId: String,
    private val deviceStore: DeviceStore,
    private val sessionGateway: ViewerSessionGateway,
    fileRecoveryEnabledFlow: Flow<Boolean> = flowOf(FeatureFlags.FILE_RECOVERY),
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {
    private val modals = MutableStateFlow(DetailsModalFlags())
    private val eventChannel = Channel<DeviceDetailsEvent>(Channel.BUFFERED)
    val events: Flow<DeviceDetailsEvent> = eventChannel.receiveAsFlow()

    val uiState: StateFlow<DeviceDetailsUiState> = combine(
        deviceStore.devices,
        sessionGateway.coordinatorState,
        modals,
        fileRecoveryEnabledFlow
    ) { devices, coordinator, flags, recoveryEnabled ->
        val device = devices.firstOrNull { it.id == deviceId }
        if (device == null) {
            DeviceDetailsUiState(isLoading = false, deviceFound = false, deviceId = deviceId)
        } else {
            buildDetailsState(device, coordinator, flags, recoveryEnabled, nowMs())
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = DeviceDetailsUiState(isLoading = true, deviceId = deviceId)
    )

    fun onConnect() {
        sessionGateway.connectDevice(deviceId)
        eventChannel.trySend(DeviceDetailsEvent.NavigateToConnecting(deviceId))
    }

    fun onWake() {
        viewModelScope.launch {
            sessionGateway.wakeDevice(deviceId)
        }
    }

    fun onOpenPrepareCheck() {
        eventChannel.trySend(DeviceDetailsEvent.NavigateToPrepareCheck(deviceId))
    }

    fun onOpenFileRecovery() {
        eventChannel.trySend(DeviceDetailsEvent.NavigateToFileRecovery(deviceId))
    }

    fun onOpenUnlockHelper() {
        eventChannel.trySend(DeviceDetailsEvent.NavigateToUnlockHelper)
    }

    fun setRenameDialogVisible(visible: Boolean) {
        modals.value = modals.value.copy(showRenameDialog = visible)
    }

    fun onConfirmRename(newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isNotEmpty()) {
            deviceStore.get(deviceId)?.let { existing ->
                deviceStore.upsert(existing.copy(displayName = trimmed))
            }
        }
        modals.value = modals.value.copy(showRenameDialog = false)
    }

    fun onStartForget() {
        modals.value = modals.value.copy(showForgetDialog = true)
    }

    fun onConfirmForget() {
        deviceStore.delete(deviceId)
        modals.value = modals.value.copy(showForgetDialog = false)
        eventChannel.trySend(DeviceDetailsEvent.NavigateBackToDevices)
    }

    fun onDismissForget() {
        modals.value = modals.value.copy(showForgetDialog = false)
    }

    fun onErrorFix(action: ErrorFixAction) {
        when (action) {
            ErrorFixAction.OpenRescueGuide ->
                eventChannel.trySend(DeviceDetailsEvent.NavigateToRescueGuide)

            ErrorFixAction.ConnectUsb ->
                eventChannel.trySend(DeviceDetailsEvent.NavigateToUsbPairing)

            ErrorFixAction.Retry -> sessionGateway.retryNow()

            ErrorFixAction.WakeDevice -> onWake()

            ErrorFixAction.OpenUnlockHelper -> onOpenUnlockHelper()

            ErrorFixAction.CopyDiagnostics -> {
                sessionGateway.copyDiagnostics()
                eventChannel.trySend(DeviceDetailsEvent.ShowDiagnosticsCopied)
            }

            ErrorFixAction.OpenAddDevice ->
                eventChannel.trySend(DeviceDetailsEvent.NavigateBackToDevices)

            ErrorFixAction.RemoveDevice -> viewModelScope.launch {
                sessionGateway.disconnect()
                deviceStore.delete(deviceId)
                eventChannel.send(DeviceDetailsEvent.NavigateBackToDevices)
            }

            ErrorFixAction.GiveUp -> viewModelScope.launch { sessionGateway.disconnect() }
        }
    }
}

private fun buildDetailsState(
    device: Device,
    coordinator: CoordinatorState,
    flags: DetailsModalFlags,
    fileRecoveryEnabled: Boolean,
    currentTimeMs: Long
): DeviceDetailsUiState {
    val summary = mapDeviceItem(device, coordinator)
    val active = coordinator as? CoordinatorState.Active
    val isThisDevice = active != null && active.device.id == device.id
    val activeError = if (isThisDevice) {
        when (val state = active.sessionState) {
            is SessionState.Failed -> ViewerErrorMapper.map(state.error)
            is SessionState.Reconnecting -> ViewerErrorMapper.map(state.lastError)
            else -> null
        }
    } else {
        null
    }
    val authAgeDays = if (device.lastSeen > 0L && currentTimeMs >= device.lastSeen) {
        ((currentTimeMs - device.lastSeen) / MS_PER_DAY).toInt()
    } else {
        null
    }
    val batteryPercent: Int? = null
    return DeviceDetailsUiState(
        isLoading = false,
        deviceFound = true,
        deviceId = device.id,
        displayName = device.displayName,
        modelName = device.model,
        status = summary.status,
        method = device.method,
        lastSeenMs = device.lastSeen,
        authAgeDays = authAgeDays,
        batteryPercent = batteryPercent,
        hostAppVersion = device.hostAppVersion,
        unresolvedPrepareCount = summary.unresolvedPrepareCount,
        isOffline = summary.status == DeviceStatus.Offline,
        activeError = activeError,
        showRenameDialog = flags.showRenameDialog,
        showForgetDialog = flags.showForgetDialog,
        fileRecoveryEnabled = fileRecoveryEnabled
    )
}
