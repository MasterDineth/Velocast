package com.mastersoft.velocast.ui.viewmodel

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.designsystem.components.StepState
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import com.mastersoft.velocast.ui.navigation.PairingOption
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Single step row rendered in `ConnectingScreen` via `:designsystem`'s `ProgressSteps`. */
@Immutable
data class ConnectingStepUi(@StringRes val titleRes: Int, val state: StepState)

/** Immutable UI state for `ConnectingScreen` (`S13B`). */
@Immutable
data class ConnectingUiState(
    val deviceId: String,
    val deviceName: String = "",
    val steps: List<ConnectingStepUi> = ConnectingViewModel.defaultConnectingSteps(0),
    val activeError: ViewerErrorUiModel? = null,
    val isTimedOut: Boolean = false
)

/** One-shot navigation/feedback events emitted by [ConnectingViewModel]. */
sealed interface ConnectingEvent {
    data class NavigateToViewer(val deviceId: String) : ConnectingEvent
    data object ReturnToDevices : ConnectingEvent
    data object DeviceRemoved : ConnectingEvent
    data object NavigateToRescueGuide : ConnectingEvent
    data class NavigateToAddDevice(val option: PairingOption) : ConnectingEvent
    data object NavigateToSettings : ConnectingEvent
    data object ShowDiagnosticsCopied : ConnectingEvent
}

/**
 * Drives the Connecting progress ring & `ProgressSteps` from [SessionState], enforces the 20 s
 * connection timeout with a typed [ErrorPanel], and handles Cancel -> Devices (`S13B`).
 */
class ConnectingViewModel(
    private val deviceId: String,
    private val deviceStore: DeviceStore,
    private val sessionGateway: ViewerSessionGateway,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS
) : ViewModel() {
    private val device = deviceStore.get(deviceId)
    private val mutableState = MutableStateFlow(
        ConnectingUiState(
            deviceId = deviceId,
            deviceName = device?.displayName.orEmpty(),
            steps = defaultConnectingSteps(0)
        )
    )
    val uiState: StateFlow<ConnectingUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<ConnectingEvent>(Channel.BUFFERED)
    val events: Flow<ConnectingEvent> = eventChannel.receiveAsFlow()

    private var timeoutJob: Job? = null
    private var highestStage = 0
    private var latestSessionState: SessionState? = null
    private var navigatedToViewer = false

    init {
        startTimeoutTimer()
        viewModelScope.launch {
            sessionGateway.coordinatorState.collect { coordinatorState ->
                onCoordinatorState(coordinatorState)
            }
        }
    }

    fun onCancel() {
        timeoutJob?.cancel()
        viewModelScope.launch {
            sessionGateway.disconnect()
            eventChannel.send(ConnectingEvent.ReturnToDevices)
        }
    }

    fun onErrorFix(action: ErrorFixAction) {
        when (action) {
            ErrorFixAction.OpenRescueGuide -> {
                timeoutJob?.cancel()
                eventChannel.trySend(ConnectingEvent.NavigateToRescueGuide)
            }

            ErrorFixAction.ConnectUsb -> {
                timeoutJob?.cancel()
                eventChannel.trySend(ConnectingEvent.NavigateToAddDevice(PairingOption.USB))
            }

            ErrorFixAction.OpenAddDevice -> {
                timeoutJob?.cancel()
                eventChannel.trySend(ConnectingEvent.NavigateToAddDevice(PairingOption.QR))
            }

            ErrorFixAction.RemoveDevice -> removeRevokedDevice()

            ErrorFixAction.OpenUnlockHelper -> {
                timeoutJob?.cancel()
                eventChannel.trySend(ConnectingEvent.NavigateToSettings)
            }

            ErrorFixAction.CopyDiagnostics -> onCopyDiagnostics()

            ErrorFixAction.Retry -> retryConnection()

            ErrorFixAction.WakeDevice -> {
                viewModelScope.launch { sessionGateway.wakeDevice(deviceId) }
            }

            ErrorFixAction.GiveUp -> onCancel()
        }
    }

    fun onCopyDiagnostics() {
        sessionGateway.copyDiagnostics()
        eventChannel.trySend(ConnectingEvent.ShowDiagnosticsCopied)
    }

    private fun removeRevokedDevice() {
        timeoutJob?.cancel()
        viewModelScope.launch {
            sessionGateway.disconnect()
            deviceStore.delete(deviceId)
            eventChannel.send(ConnectingEvent.DeviceRemoved)
        }
    }

    private fun retryConnection() {
        highestStage = 0
        navigatedToViewer = false
        mutableState.update {
            it.copy(
                steps = defaultConnectingSteps(0),
                activeError = null,
                isTimedOut = false
            )
        }
        startTimeoutTimer()
        val current = (sessionGateway.coordinatorState.value as? CoordinatorState.Active)
            ?.sessionState
        if (current is SessionState.Reconnecting) {
            sessionGateway.retryNow()
        } else {
            sessionGateway.connectDevice(deviceId)
        }
    }

    private fun onCoordinatorState(coordinatorState: CoordinatorState) {
        val active = coordinatorState as? CoordinatorState.Active
        val sessionState = active?.sessionState
        latestSessionState = sessionState
        val resolvedName = active?.device?.displayName
            ?: deviceStore.get(deviceId)?.displayName
            ?: mutableState.value.deviceName

        when (sessionState) {
            is SessionState.Streaming -> {
                timeoutJob?.cancel()
                val stage = if (sessionState.isScreenOff) STAGE_WAKING else STAGE_COMPLETE
                highestStage = maxOf(highestStage, stage)
                mutableState.update {
                    it.copy(
                        deviceName = resolvedName,
                        steps = defaultConnectingSteps(highestStage),
                        activeError = null,
                        isTimedOut = false
                    )
                }
                if (!navigatedToViewer) {
                    navigatedToViewer = true
                    eventChannel.trySend(ConnectingEvent.NavigateToViewer(deviceId))
                }
            }

            is SessionState.Failed -> {
                timeoutJob?.cancel()
                mutableState.update {
                    it.copy(
                        deviceName = resolvedName,
                        activeError = ViewerErrorMapper.map(sessionState.error),
                        isTimedOut = false
                    )
                }
            }

            is SessionState.Reconnecting -> {
                timeoutJob?.cancel()
                mutableState.update {
                    it.copy(
                        deviceName = resolvedName,
                        steps = defaultConnectingSteps(maxOf(highestStage, STAGE_AUTH)),
                        activeError = ViewerErrorMapper.map(sessionState.lastError),
                        isTimedOut = false
                    )
                }
            }

            else -> updateInProgressState(resolvedName, sessionState)
        }
    }

    private fun updateInProgressState(deviceName: String, sessionState: SessionState?) {
        val rawStage = when (sessionState) {
            null, SessionState.Idle, is SessionState.Discovering -> STAGE_FOUND

            is SessionState.Connecting, is SessionState.Handshaking -> STAGE_AUTH

            is SessionState.StartingServer -> STAGE_STARTING

            is SessionState.Paused -> STAGE_COMPLETE

            is SessionState.Streaming,
            is SessionState.Reconnecting,
            is SessionState.Failed -> highestStage
        }
        highestStage = maxOf(highestStage, rawStage)
        if (!mutableState.value.isTimedOut) {
            mutableState.update {
                it.copy(
                    deviceName = deviceName,
                    steps = defaultConnectingSteps(highestStage),
                    activeError = null
                )
            }
        }
    }

    private fun startTimeoutTimer() {
        timeoutJob?.cancel()
        timeoutJob = viewModelScope.launch {
            delay(timeoutMs)
            val currentSession = latestSessionState
            if (currentSession !is SessionState.Streaming &&
                currentSession !is SessionState.Failed &&
                currentSession !is SessionState.Reconnecting
            ) {
                val timeoutError = mapTimeoutError(currentSession)
                mutableState.update {
                    it.copy(
                        activeError = ViewerErrorMapper.map(timeoutError),
                        isTimedOut = true
                    )
                }
            }
        }
    }

    private fun mapTimeoutError(sessionState: SessionState?): SessionError {
        val method = deviceStore.get(deviceId)?.method ?: device?.method
        return when (sessionState) {
            is SessionState.Handshaking ->
                SessionError.AuthExpired("Timed out authenticating with the host device")

            is SessionState.StartingServer ->
                SessionError.ServerStartFailed("Timed out starting the mirror service")

            else -> if (method == LaunchMethod.ADB_USB) {
                SessionError.DebuggingOff("Timed out waiting for USB debugging")
            } else {
                SessionError.DifferentNetwork("Timed out reaching the host device on Wi-Fi")
            }
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 20_000L
        private const val STAGE_FOUND = 0
        private const val STAGE_AUTH = 1
        private const val STAGE_STARTING = 2
        private const val STAGE_WAKING = 3
        private const val STAGE_COMPLETE = 4

        fun defaultConnectingSteps(currentStage: Int): List<ConnectingStepUi> {
            val titles = listOf(
                R.string.connecting_step_found,
                R.string.connecting_step_authenticated,
                R.string.connecting_step_starting,
                R.string.connecting_step_waking
            )
            return titles.mapIndexed { index, titleRes ->
                val state = when {
                    index < currentStage -> StepState.Done
                    index == currentStage -> StepState.Current
                    else -> StepState.Pending
                }
                ConnectingStepUi(titleRes = titleRes, state = state)
            }
        }
    }
}
