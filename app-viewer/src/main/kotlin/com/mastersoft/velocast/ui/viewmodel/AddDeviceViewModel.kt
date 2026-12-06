package com.mastersoft.velocast.ui.viewmodel

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.AdbUsbState
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import com.mastersoft.velocast.ui.navigation.PairingOption
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val PAIRING_WIZARD_TOTAL_STEPS = 3
private const val PAIRING_CODE_LENGTH = 6
private const val MIN_PORT = 1
private const val MAX_PORT = 65535
private const val STOP_TIMEOUT_MS = 5_000L
private const val DIAGNOSTICS_CATEGORY_PAIRING = "PAIRING"

/** Immutable UI state for the Add Old Phone 3-option pairing wizard (`S13A`). */
@Immutable
data class AddDeviceUiState(
    val currentStep: Int = 1,
    val totalSteps: Int = PAIRING_WIZARD_TOTAL_STEPS,
    val selectedOption: PairingOption = PairingOption.QR,
    val qrPayloadText: String? = null,
    val isListeningQr: Boolean = false,
    val hostInput: String = "",
    val portInput: String = "",
    val codeInput: String = "",
    @StringRes val hostErrorRes: Int? = null,
    @StringRes val portErrorRes: Int? = null,
    @StringRes val codeErrorRes: Int? = null,
    val usbState: AdbUsbState = AdbUsbState.Disconnected(),
    val isBusy: Boolean = false,
    val error: ViewerErrorUiModel? = null
)

/** One-shot events emitted by [AddDeviceViewModel]. */
sealed interface AddDeviceEvent {
    data class NavigateToPrepareCheck(val deviceId: String) : AddDeviceEvent
    data object NavigateToRescueGuide : AddDeviceEvent
    data object ShowDiagnosticsCopied : AddDeviceEvent
}

private data class AddDeviceDraftState(
    val currentStep: Int = 1,
    val selectedOption: PairingOption = PairingOption.QR,
    val qrPayloadText: String? = null,
    val isListeningQr: Boolean = false,
    val hostInput: String = "",
    val portInput: String = "",
    val codeInput: String = "",
    @StringRes val hostErrorRes: Int? = null,
    @StringRes val portErrorRes: Int? = null,
    @StringRes val codeErrorRes: Int? = null,
    val isBusy: Boolean = false,
    val error: ViewerErrorUiModel? = null
)

/** ViewModel orchestrating QR, 6-digit code, and USB OTG pairing flows (`S13A`). */
class AddDeviceViewModel(
    private val pairingGateway: ViewerPairingGateway,
    initialOption: PairingOption = PairingOption.QR,
    private val copyDiagnostics: () -> Unit = {},
    private val recordDiagnosticEvent: (
        category: String,
        message: String,
        level: LogLevel,
        error: SessionError?
    ) -> Unit = { _, _, _, _ -> }
) : ViewModel() {
    private val draft = MutableStateFlow(AddDeviceDraftState(selectedOption = initialOption))
    private val eventChannel = Channel<AddDeviceEvent>(Channel.BUFFERED)
    val events: Flow<AddDeviceEvent> = eventChannel.receiveAsFlow()

    private var activePairingJob: Job? = null

    val uiState: StateFlow<AddDeviceUiState> = combine(
        draft,
        pairingGateway.usbState
    ) { d, usb ->
        AddDeviceUiState(
            currentStep = d.currentStep,
            totalSteps = PAIRING_WIZARD_TOTAL_STEPS,
            selectedOption = d.selectedOption,
            qrPayloadText = d.qrPayloadText,
            isListeningQr = d.isListeningQr,
            hostInput = d.hostInput,
            portInput = d.portInput,
            codeInput = d.codeInput,
            hostErrorRes = d.hostErrorRes,
            portErrorRes = d.portErrorRes,
            codeErrorRes = d.codeErrorRes,
            usbState = usb,
            isBusy = d.isBusy,
            error = d.error
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = AddDeviceUiState(selectedOption = initialOption)
    )

    fun selectOption(option: PairingOption) {
        if (draft.value.selectedOption != option) {
            activePairingJob?.cancel()
            activePairingJob = null
        }
        draft.update {
            it.copy(
                selectedOption = option,
                currentStep = 1,
                isListeningQr = false,
                isBusy = false,
                error = null
            )
        }
    }

    fun onHostChanged(value: String) {
        draft.update { it.copy(hostInput = value, hostErrorRes = null, error = null) }
    }

    fun onPortChanged(value: String) {
        val filtered = value.filter(Char::isDigit).take(MAX_PORT.toString().length)
        draft.update { it.copy(portInput = filtered, portErrorRes = null, error = null) }
    }

    fun onCodeChanged(value: String) {
        val filtered = value.filter(Char::isDigit).take(PAIRING_CODE_LENGTH)
        draft.update { it.copy(codeInput = filtered, codeErrorRes = null, error = null) }
    }

    fun startQrPairing() {
        activePairingJob?.cancel()
        draft.update {
            it.copy(
                selectedOption = PairingOption.QR,
                currentStep = 2,
                isListeningQr = true,
                isBusy = true,
                error = null
            )
        }
        recordDiagnosticEvent(
            DIAGNOSTICS_CATEGORY_PAIRING,
            "Starting Wireless Debugging QR pairing",
            LogLevel.Info,
            null
        )
        activePairingJob = viewModelScope.launch {
            runCatching {
                pairingGateway.pairWithQr { payload ->
                    draft.update { it.copy(qrPayloadText = payload.encode()) }
                    recordDiagnosticEvent(
                        DIAGNOSTICS_CATEGORY_PAIRING,
                        "QR pairing payload ready; waiting for mDNS service",
                        LogLevel.Info,
                        null
                    )
                }
            }.onSuccess { device ->
                recordDiagnosticEvent(
                    DIAGNOSTICS_CATEGORY_PAIRING,
                    "QR pairing succeeded for ${device.displayName}",
                    LogLevel.Info,
                    null
                )
                draft.update { it.copy(isListeningQr = false, isBusy = false) }
                eventChannel.send(AddDeviceEvent.NavigateToPrepareCheck(device.id))
            }.onFailure { throwable ->
                if (throwable is kotlinx.coroutines.CancellationException) throw throwable
                recordPairingFailure("QR pairing", throwable)
            }
        }
    }

    fun pairWithCode() {
        val snapshot = draft.value
        val host = snapshot.hostInput.trim()
        val port = snapshot.portInput.trim().toIntOrNull()
        val code = snapshot.codeInput.trim()

        val hostErr = if (host.isEmpty()) R.string.add_device_error_host_required else null
        val portErr = if (port == null || port !in MIN_PORT..MAX_PORT) {
            R.string.add_device_error_port_invalid
        } else {
            null
        }
        val codeErr = if (code.length != PAIRING_CODE_LENGTH || !code.all(Char::isDigit)) {
            R.string.add_device_error_code_invalid
        } else {
            null
        }
        if (hostErr != null || portErr != null || codeErr != null) {
            draft.update {
                it.copy(hostErrorRes = hostErr, portErrorRes = portErr, codeErrorRes = codeErr)
            }
            return
        }

        val validPort = port ?: return
        activePairingJob?.cancel()
        draft.update { it.copy(currentStep = 2, isBusy = true, error = null) }
        recordDiagnosticEvent(
            DIAGNOSTICS_CATEGORY_PAIRING,
            "Starting 6-digit code pairing with $host:$validPort",
            LogLevel.Info,
            null
        )
        activePairingJob = viewModelScope.launch {
            runCatching {
                pairingGateway.pairWithCode(host = host, port = validPort, code = code)
            }.onSuccess { device ->
                recordDiagnosticEvent(
                    DIAGNOSTICS_CATEGORY_PAIRING,
                    "6-digit code pairing succeeded for ${device.displayName}",
                    LogLevel.Info,
                    null
                )
                draft.update { it.copy(isBusy = false) }
                eventChannel.send(AddDeviceEvent.NavigateToPrepareCheck(device.id))
            }.onFailure { throwable ->
                if (throwable is kotlinx.coroutines.CancellationException) throw throwable
                recordPairingFailure("6-digit code pairing ($host:$validPort)", throwable)
            }
        }
    }

    fun requestUsbPermission() {
        activePairingJob?.cancel()
        draft.update { it.copy(currentStep = 2, isBusy = true, error = null) }
        recordDiagnosticEvent(
            DIAGNOSTICS_CATEGORY_PAIRING,
            "Requesting USB OTG ADB permission",
            LogLevel.Info,
            null
        )
        activePairingJob = viewModelScope.launch {
            runCatching { pairingGateway.requestUsbPermission() }
                .onSuccess { draft.update { it.copy(isBusy = false) } }
                .onFailure { throwable ->
                    if (throwable is kotlinx.coroutines.CancellationException) throw throwable
                    recordPairingFailure("USB OTG permission request", throwable)
                }
        }
    }

    fun connectUsb() {
        activePairingJob?.cancel()
        draft.update { it.copy(currentStep = 2, isBusy = true, error = null) }
        recordDiagnosticEvent(
            DIAGNOSTICS_CATEGORY_PAIRING,
            "Starting USB OTG ADB connection",
            LogLevel.Info,
            null
        )
        activePairingJob = viewModelScope.launch {
            runCatching { pairingGateway.connectUsb() }
                .onSuccess { device ->
                    recordDiagnosticEvent(
                        DIAGNOSTICS_CATEGORY_PAIRING,
                        "USB OTG ADB connection succeeded for ${device.displayName}",
                        LogLevel.Info,
                        null
                    )
                    draft.update { it.copy(isBusy = false) }
                    eventChannel.send(AddDeviceEvent.NavigateToPrepareCheck(device.id))
                }.onFailure { throwable ->
                    if (throwable is kotlinx.coroutines.CancellationException) throw throwable
                    recordPairingFailure("USB OTG ADB connection", throwable)
                }
        }
    }

    private fun recordPairingFailure(operation: String, throwable: Throwable) {
        val failure = throwable.toAdbFailure()
        val sessionError = failure.toSessionError()
        val detail = failure.detail ?: throwable.message ?: failure.errorCode.name
        recordDiagnosticEvent(
            DIAGNOSTICS_CATEGORY_PAIRING,
            "$operation failed (${failure.errorCode.name}): $detail",
            LogLevel.Error,
            sessionError
        )
        draft.update {
            it.copy(
                currentStep = 1,
                isListeningQr = false,
                isBusy = false,
                error = ViewerErrorMapper.map(failure)
            )
        }
    }

    fun onOpenRescueGuide() {
        viewModelScope.launch { eventChannel.send(AddDeviceEvent.NavigateToRescueGuide) }
    }

    fun onErrorFix(action: ErrorFixAction) {
        when (action) {
            ErrorFixAction.OpenRescueGuide -> onOpenRescueGuide()

            ErrorFixAction.ConnectUsb -> selectOption(PairingOption.USB)

            ErrorFixAction.CopyDiagnostics -> {
                copyDiagnostics()
                viewModelScope.launch { eventChannel.send(AddDeviceEvent.ShowDiagnosticsCopied) }
            }

            ErrorFixAction.Retry -> when (draft.value.selectedOption) {
                PairingOption.QR -> startQrPairing()
                PairingOption.CODE -> pairWithCode()
                PairingOption.USB -> connectUsb()
            }

            else -> draft.update { it.copy(error = null) }
        }
    }
}

private fun Throwable.toAdbFailure(): AdbFailure = when (this) {
    is AdbClientException -> failure
    is IOException -> AdbFailure.TransportError(message)
    else -> AdbFailure.TransportError(message)
}
