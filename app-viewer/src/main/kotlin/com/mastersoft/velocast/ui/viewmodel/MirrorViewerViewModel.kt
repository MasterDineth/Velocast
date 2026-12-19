package com.mastersoft.velocast.ui.viewmodel

import android.view.Surface
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.HudBitrateUnit
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.AudioPlaybackStatus
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.client.RecordingResult
import com.mastersoft.velocast.client.RecordingState
import com.mastersoft.velocast.client.SessionMetricsSnapshot
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.client.SystemSessionClock
import com.mastersoft.velocast.client.TouchPipeline
import com.mastersoft.velocast.client.UnlockAttemptState
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.KeyCodes
import com.mastersoft.velocast.protocol.VideoSize
import com.mastersoft.velocast.recording.MediaStoreRecordingOutput
import com.mastersoft.velocast.screenshot.ScreenshotSaveResult
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import com.mastersoft.velocast.ui.navigation.PairingOption
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Immutable UI state for `MirrorViewerScreen` (`S13B`). */
@Immutable
data class MirrorViewerUiState(
    val deviceId: String,
    val deviceName: String = "",
    val streamWidth: Int = 0,
    val streamHeight: Int = 0,
    val isStreaming: Boolean = false,
    val isPaused: Boolean = false,
    val isReconnecting: Boolean = false,
    val reconnectAttempt: Int = 0,
    val reconnectCountdownSec: Int = 0,
    val isScreenOff: Boolean = false,
    val isDisplayPowerOn: Boolean = true,
    val isScreenLocked: Boolean = false,
    val unlockAttemptState: UnlockAttemptState = UnlockAttemptState.Idle,
    val hudVisible: Boolean = false,
    val hudCorner: HudCorner = HudCorner.TopEnd,
    val hudOpacity: Float = DEFAULT_HUD_OPACITY,
    val hudShowFps: Boolean = true,
    val hudShowLatency: Boolean = true,
    val hudShowBitrate: Boolean = true,
    val hudBitrateUnit: HudBitrateUnit = HudBitrateUnit.MBPS,
    val hudLatencyMs: Int = 0,
    val hudBitrateMbps: Float = 0f,
    val hudFps: Int = 0,
    val isToolboxExpanded: Boolean = false,
    val toolboxOffset: IntOffset = IntOffset.Zero,
    val enabledToolboxActions: Set<ToolboxAction> = ToolboxAction.entries.toSet(),
    val isKeyboardSheetOpen: Boolean = false,
    val keyboardDraft: String = "",
    val audioStatus: AudioPlaybackStatus = AudioPlaybackStatus.Disabled,
    val isAudioMuted: Boolean = false,
    val recordingState: RecordingState = RecordingState.Idle,
    val recordingElapsedMs: Long = 0L,
    val nonFatalError: ViewerErrorUiModel? = null,
    val fatalError: ViewerErrorUiModel? = null
) {
    val isRecordingActive: Boolean
        get() = recordingState is RecordingState.Starting ||
            recordingState is RecordingState.Recording

    val isAudioAvailable: Boolean
        get() = audioStatus == AudioPlaybackStatus.Waiting ||
            audioStatus == AudioPlaybackStatus.Playing ||
            audioStatus == AudioPlaybackStatus.Muted

    val visibleToolboxActions: Set<ToolboxAction>
        get() = if (isAudioAvailable) {
            enabledToolboxActions
        } else {
            enabledToolboxActions - ToolboxAction.AudioMute
        }

    private companion object {
        const val DEFAULT_HUD_OPACITY = 0.85f
    }
}

/** Keyboard & paste sheet actions grouped for concise ViewModel handling. */
sealed interface MirrorKeyboardAction {
    data class DraftChanged(val text: String) : MirrorKeyboardAction
    data object SendDraft : MirrorKeyboardAction
    data object SendEnter : MirrorKeyboardAction
    data object SendBackspace : MirrorKeyboardAction
    data object PasteFromViewerClipboard : MirrorKeyboardAction
    data object Close : MirrorKeyboardAction
}

/** Session banner and overlay actions grouped for concise ViewModel handling. */
sealed interface MirrorSessionAction {
    data object Wake : MirrorSessionAction
    data object OpenKeyboard : MirrorSessionAction
    data object OpenUnlockHelper : MirrorSessionAction
    data object RetryNow : MirrorSessionAction
    data object Resume : MirrorSessionAction
    data object Disconnect : MirrorSessionAction
    data object ToggleToolbox : MirrorSessionAction
    data object StopRecording : MirrorSessionAction
}

/** One-shot events emitted by [MirrorViewerViewModel]. */
sealed interface MirrorViewerEvent {
    data object ReturnToDevices : MirrorViewerEvent
    data object NavigateToRescueGuide : MirrorViewerEvent
    data object NavigateToSettings : MirrorViewerEvent
    data class NavigateToAddDevice(val option: PairingOption) : MirrorViewerEvent
    data class RequestScreenshotCapture(val videoSize: VideoSize?) : MirrorViewerEvent
    data object RequestLegacyStoragePermission : MirrorViewerEvent
    data class ShowRecordingSaved(
        val displayName: String,
        val uriString: String,
        val subfolder: String = MediaStoreRecordingOutput.DEFAULT_SUBFOLDER
    ) : MirrorViewerEvent
    data class ShowMessage(@StringRes val messageRes: Int, val arg: String? = null) :
        MirrorViewerEvent
    data object ShowDiagnosticsCopied : MirrorViewerEvent
}

/**
 * ViewModel for the full-screen Mirror viewer (`S13B`): drives HUD (off by default), floating
 * `ToolboxSheet`, Keyboard/Paste sheet (`TEXT` + `CLIPBOARD`), Screen-off/Locked/Reconnecting/Paused
 * banners, pause-on-stop/resume-on-start, and stream-resolution screenshots (`FUN-11`).
 */
class MirrorViewerViewModel(
    private val deviceId: String,
    private val deviceStore: DeviceStore,
    private val mirrorGateway: ViewerMirrorGateway,
    private val copyDiagnosticsAction: () -> Unit = {},
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val monotonicNowMs: () -> Long = SystemSessionClock::monotonicMillis
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        MirrorViewerUiState(
            deviceId = deviceId,
            deviceName = deviceStore.get(deviceId)?.displayName.orEmpty(),
            hudVisible = mirrorGateway.hudEnabled.value,
            hudCorner = mirrorGateway.hudCorner.value,
            hudOpacity = mirrorGateway.hudOpacity.value,
            hudShowFps = mirrorGateway.hudShowFps.value,
            hudShowLatency = mirrorGateway.hudShowLatency.value,
            hudShowBitrate = mirrorGateway.hudShowBitrate.value,
            hudBitrateUnit = mirrorGateway.hudBitrateUnit.value,
            toolboxOffset = mirrorGateway.toolboxOffset.value,
            enabledToolboxActions = mirrorGateway.enabledToolboxActions.value
        )
    )
    val uiState: StateFlow<MirrorViewerUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<MirrorViewerEvent>(Channel.BUFFERED)
    val events: Flow<MirrorViewerEvent> = eventChannel.receiveAsFlow()

    val touchPipeline: TouchPipeline?
        get() = mirrorGateway.touchPipeline

    fun registerNextFrameRenderedCallback(onNextFrame: () -> Unit) =
        mirrorGateway.registerNextFrameRenderedCallback(onNextFrame)

    private val stateMapper = MirrorViewerStateMapper(
        deviceId = deviceId,
        deviceStore = deviceStore,
        scope = viewModelScope,
        mutableState = mutableState,
        nowMs = nowMs
    )

    private val recordingObserver = MirrorRecordingObserver(
        controller = mirrorGateway.recording,
        scope = viewModelScope,
        mutableState = mutableState,
        eventChannel = eventChannel,
        monotonicNowMs = monotonicNowMs
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val activeMetricsFlow: Flow<SessionMetricsSnapshot> =
        mirrorGateway.hudEnabled.flatMapLatest { enabled ->
            if (enabled) mirrorGateway.metricsState else flowOf(EMPTY_METRICS_SNAPSHOT)
        }

    init {
        val hudConfigFlow = combine(
            mirrorGateway.hudEnabled,
            mirrorGateway.hudCorner,
            mirrorGateway.hudOpacity,
            mirrorGateway.hudShowFps,
            mirrorGateway.hudShowLatency
        ) { enabled, corner, opacity, showFps, showLatency ->
            HudConfigPartial(enabled, corner, opacity, showFps, showLatency)
        }.combine(mirrorGateway.hudShowBitrate) { partial, showBitrate ->
            partial to showBitrate
        }.combine(mirrorGateway.hudBitrateUnit) { (partial, showBitrate), unit ->
            HudConfig(
                enabled = partial.enabled,
                corner = partial.corner,
                opacity = partial.opacity,
                showFps = partial.showFps,
                showLatency = partial.showLatency,
                showBitrate = showBitrate,
                bitrateUnit = unit
            )
        }
        viewModelScope.launch {
            combine(
                mirrorGateway.coordinatorState,
                activeMetricsFlow,
                hudConfigFlow,
                mirrorGateway.enabledToolboxActions
            ) { coordinatorState, metrics, hudConfig, enabledToolboxActions ->
                MirrorCombinedInput(coordinatorState, metrics, hudConfig, enabledToolboxActions)
            }.collect { input ->
                stateMapper.apply(input)
            }
        }
        recordingObserver.start()
    }

    private companion object {
        val EMPTY_METRICS_SNAPSHOT = SessionMetricsSnapshot()
    }

    fun onSurfaceChanged(surface: Surface?) = mirrorGateway.bindSurface(surface)

    fun onHostLifecycleChanged(started: Boolean) {
        val current = (mirrorGateway.coordinatorState.value as? CoordinatorState.Active)
            ?.sessionState
        if (started && current is SessionState.Paused) {
            viewModelScope.launch { mirrorGateway.setPaused(false) }
        } else if (!started && current is SessionState.Streaming) {
            viewModelScope.launch { mirrorGateway.setPaused(true) }
        }
    }

    fun onToolboxOffsetChanged(offset: IntOffset) {
        mirrorGateway.saveToolboxOffset(offset)
        mutableState.update { it.copy(toolboxOffset = offset) }
    }

    fun onToolboxAction(action: ToolboxAction) {
        when (action) {
            ToolboxAction.Back -> mirrorGateway.sendDeviceAction(DeviceAction.BACK)

            ToolboxAction.Home -> mirrorGateway.sendDeviceAction(DeviceAction.HOME)

            ToolboxAction.Recents -> mirrorGateway.sendDeviceAction(DeviceAction.RECENTS)

            ToolboxAction.VolumeDown -> mirrorGateway.sendKeyPress(KeyCodes.VOLUME_DOWN)

            ToolboxAction.VolumeUp -> mirrorGateway.sendKeyPress(KeyCodes.VOLUME_UP)

            ToolboxAction.Wake -> wakeRemoteDevice(
                mirrorGateway,
                mutableState.value.isDisplayPowerOn
            )

            ToolboxAction.ScreenOff -> {
                val cmd = if (mutableState.value.isDisplayPowerOn) {
                    DeviceAction.DISPLAY_POWER_OFF
                } else {
                    DeviceAction.DISPLAY_POWER_ON
                }
                mirrorGateway.sendDeviceAction(cmd)
            }

            ToolboxAction.Keyboard -> mutableState.update {
                it.copy(isKeyboardSheetOpen = true, isToolboxExpanded = false)
            }

            ToolboxAction.Screenshot -> {
                mutableState.update { it.copy(isToolboxExpanded = false) }
                eventChannel.trySend(
                    MirrorViewerEvent.RequestScreenshotCapture(stateMapper.latestVideoSize)
                )
            }

            ToolboxAction.AudioMute -> {
                mirrorGateway.onToggleAudioMute()
                mutableState.update { it.copy(isAudioMuted = !it.isAudioMuted) }
            }

            ToolboxAction.Record -> {
                mutableState.update { it.copy(isToolboxExpanded = false) }
                recordingObserver.toggleRecording()
            }
        }
    }

    fun onKeyboardAction(action: MirrorKeyboardAction) {
        when (action) {
            is MirrorKeyboardAction.DraftChanged -> mutableState.update {
                it.copy(keyboardDraft = action.text)
            }

            MirrorKeyboardAction.SendDraft -> {
                val text = mutableState.value.keyboardDraft
                if (text.isNotEmpty()) {
                    mutableState.update { it.copy(keyboardDraft = "") }
                    viewModelScope.launch { mirrorGateway.sendText(text) }
                }
            }

            MirrorKeyboardAction.SendEnter -> mirrorGateway.sendKeyPress(KeyCodes.ENTER)

            MirrorKeyboardAction.SendBackspace -> mirrorGateway.sendKeyPress(KeyCodes.DEL)

            MirrorKeyboardAction.PasteFromViewerClipboard -> {
                val text = mirrorGateway.readViewerClipboardText()
                if (text.isNullOrEmpty()) {
                    eventChannel.trySend(
                        MirrorViewerEvent.ShowMessage(R.string.viewer_clipboard_empty)
                    )
                } else {
                    viewModelScope.launch { mirrorGateway.sendClipboard(text, paste = true) }
                }
            }

            MirrorKeyboardAction.Close -> mutableState.update {
                it.copy(isKeyboardSheetOpen = false)
            }
        }
    }

    fun onSessionAction(action: MirrorSessionAction) {
        when (action) {
            MirrorSessionAction.Wake -> wakeRemoteDevice(
                mirrorGateway,
                mutableState.value.isDisplayPowerOn
            )

            MirrorSessionAction.OpenKeyboard -> mutableState.update {
                it.copy(isKeyboardSheetOpen = true, isToolboxExpanded = false)
            }

            MirrorSessionAction.OpenUnlockHelper ->
                eventChannel.trySend(MirrorViewerEvent.NavigateToSettings)

            MirrorSessionAction.RetryNow -> mirrorGateway.retryNow()

            MirrorSessionAction.Resume -> viewModelScope.launch { mirrorGateway.setPaused(false) }

            MirrorSessionAction.Disconnect -> disconnectSession()

            MirrorSessionAction.ToggleToolbox -> mutableState.update {
                it.copy(isToolboxExpanded = !it.isToolboxExpanded)
            }

            MirrorSessionAction.StopRecording -> mirrorGateway.recording.stopRecording()
        }
    }

    fun onErrorFix(action: ErrorFixAction) {
        when (action) {
            ErrorFixAction.OpenRescueGuide ->
                eventChannel.trySend(MirrorViewerEvent.NavigateToRescueGuide)

            ErrorFixAction.ConnectUsb ->
                eventChannel.trySend(MirrorViewerEvent.NavigateToAddDevice(PairingOption.USB))

            ErrorFixAction.OpenAddDevice ->
                eventChannel.trySend(MirrorViewerEvent.NavigateToAddDevice(PairingOption.QR))

            ErrorFixAction.RemoveDevice -> disconnectSession(deleteDevice = true)

            ErrorFixAction.OpenUnlockHelper ->
                eventChannel.trySend(MirrorViewerEvent.NavigateToSettings)

            ErrorFixAction.CopyDiagnostics -> onCopyDiagnostics()

            ErrorFixAction.Retry -> mirrorGateway.retryNow()

            ErrorFixAction.WakeDevice -> wakeRemoteDevice(
                mirrorGateway,
                mutableState.value.isDisplayPowerOn
            )

            ErrorFixAction.GiveUp -> disconnectSession()
        }
    }

    fun onCopyDiagnostics() {
        copyDiagnosticsAction()
        eventChannel.trySend(MirrorViewerEvent.ShowDiagnosticsCopied)
    }

    fun onScreenshotResult(result: ScreenshotSaveResult) {
        when (result) {
            is ScreenshotSaveResult.Saved -> eventChannel.trySend(
                MirrorViewerEvent.ShowMessage(
                    R.string.viewer_screenshot_saved,
                    result.displayLocation
                )
            )

            ScreenshotSaveResult.NeedsLegacyStoragePermission ->
                eventChannel.trySend(MirrorViewerEvent.RequestLegacyStoragePermission)

            is ScreenshotSaveResult.Failed -> eventChannel.trySend(
                MirrorViewerEvent.ShowMessage(
                    R.string.viewer_screenshot_failed,
                    result.reason
                )
            )
        }
    }

    private fun disconnectSession(deleteDevice: Boolean = false) {
        stateMapper.cancelCountdown()
        recordingObserver.cancelTimer()
        viewModelScope.launch {
            try {
                mirrorGateway.disconnect()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort teardown; always navigate back to Devices.
            } finally {
                if (deleteDevice) {
                    deviceStore.delete(deviceId)
                    eventChannel.trySend(
                        MirrorViewerEvent.ShowMessage(R.string.device_removed_feedback)
                    )
                }
                eventChannel.send(MirrorViewerEvent.ReturnToDevices)
            }
        }
    }
}

private fun wakeRemoteDevice(mirrorGateway: ViewerMirrorGateway, isDisplayPowerOn: Boolean) {
    mirrorGateway.sendDeviceAction(DeviceAction.WAKE)
    if (!isDisplayPowerOn) {
        mirrorGateway.sendDeviceAction(DeviceAction.DISPLAY_POWER_ON)
    }
}

private class MirrorRecordingObserver(
    private val controller: MirrorRecordingController,
    private val scope: CoroutineScope,
    private val mutableState: MutableStateFlow<MirrorViewerUiState>,
    private val eventChannel: Channel<MirrorViewerEvent>,
    private val monotonicNowMs: () -> Long
) {
    private var timerJob: Job? = null
    private var activeRecordingOriginMs: Long? = null

    fun start() {
        scope.launch {
            controller.state.collect { state ->
                applyRecordingState(state)
            }
        }
        scope.launch {
            controller.results.collect { result ->
                when (result) {
                    is RecordingResult.Saved -> eventChannel.trySend(
                        MirrorViewerEvent.ShowRecordingSaved(
                            displayName = result.displayName,
                            uriString = result.uriString,
                            subfolder = controller.recordingSubfolder
                        )
                    )

                    is RecordingResult.Failed -> eventChannel.trySend(
                        MirrorViewerEvent.ShowMessage(
                            R.string.viewer_recording_failed,
                            result.reason
                        )
                    )
                }
            }
        }
    }

    fun toggleRecording() {
        val current = mutableState.value.recordingState
        when (current) {
            is RecordingState.Starting, is RecordingState.Recording -> controller.stopRecording()

            RecordingState.Idle -> {
                val started = controller.startRecording()
                if (!started) {
                    eventChannel.trySend(
                        MirrorViewerEvent.ShowMessage(R.string.viewer_recording_unavailable)
                    )
                }
            }

            RecordingState.Finalizing -> Unit
        }
    }

    fun cancelTimer() {
        activeRecordingOriginMs = null
        timerJob?.cancel()
        timerJob = null
    }

    private fun applyRecordingState(state: RecordingState) {
        when (state) {
            is RecordingState.Recording -> {
                val alreadyTicking =
                    activeRecordingOriginMs == state.startedAtMs && timerJob?.isActive == true
                if (alreadyTicking) {
                    mutableState.update { it.copy(recordingState = state) }
                } else {
                    activeRecordingOriginMs = state.startedAtMs
                    val startedAt = monotonicNowMs()
                    mutableState.update {
                        it.copy(recordingState = state, recordingElapsedMs = 0L)
                    }
                    startTicker(startedAt)
                }
            }

            RecordingState.Starting -> {
                cancelTimer()
                mutableState.update { it.copy(recordingState = state, recordingElapsedMs = 0L) }
            }

            RecordingState.Finalizing, RecordingState.Idle -> {
                cancelTimer()
                mutableState.update { it.copy(recordingState = state, recordingElapsedMs = 0L) }
            }
        }
    }

    private fun startTicker(startedAtMs: Long) {
        timerJob?.cancel()
        timerJob = scope.launch {
            var tickElapsed = 0L
            while (true) {
                delay(TICK_INTERVAL_MS)
                tickElapsed += TICK_INTERVAL_MS
                val clockElapsed = (monotonicNowMs() - startedAtMs).coerceAtLeast(0L)
                mutableState.update {
                    it.copy(recordingElapsedMs = maxOf(tickElapsed, clockElapsed))
                }
            }
        }
    }

    private companion object {
        const val TICK_INTERVAL_MS = 1_000L
    }
}

private data class HudConfigPartial(
    val enabled: Boolean,
    val corner: HudCorner,
    val opacity: Float,
    val showFps: Boolean,
    val showLatency: Boolean
)

private data class HudConfig(
    val enabled: Boolean,
    val corner: HudCorner,
    val opacity: Float,
    val showFps: Boolean,
    val showLatency: Boolean,
    val showBitrate: Boolean,
    val bitrateUnit: HudBitrateUnit
)

private data class MirrorCombinedInput(
    val coordinatorState: CoordinatorState,
    val metrics: SessionMetricsSnapshot,
    val hudConfig: HudConfig,
    val enabledToolboxActions: Set<ToolboxAction>
)

private class MirrorViewerStateMapper(
    private val deviceId: String,
    private val deviceStore: DeviceStore,
    private val scope: CoroutineScope,
    private val mutableState: MutableStateFlow<MirrorViewerUiState>,
    private val nowMs: () -> Long
) {
    var latestVideoSize: VideoSize? = null
        private set

    private var countdownJob: Job? = null
    private var lastHudUpdateMs: Long = 0L
    private var activeReconnectAttempt: Int = -1

    fun apply(input: MirrorCombinedInput) {
        val active = input.coordinatorState as? CoordinatorState.Active
        val session = active?.sessionState
        updateCountdownTimer(session)
        latestVideoSize = extractVideoSize(session) ?: latestVideoSize

        mutableState.update { current ->
            buildUpdatedState(
                current = current,
                input = input,
                deviceName = resolveDeviceName(active, current.deviceName),
                session = session
            )
        }
    }

    fun cancelCountdown() {
        activeReconnectAttempt = -1
        countdownJob?.cancel()
        countdownJob = null
    }

    private fun buildUpdatedState(
        current: MirrorViewerUiState,
        input: MirrorCombinedInput,
        deviceName: String,
        session: SessionState?
    ): MirrorViewerUiState {
        val streaming = session as? SessionState.Streaming
        val reconnecting = session as? SessionState.Reconnecting
        val failed = session as? SessionState.Failed
        val hudConfig = input.hudConfig
        val isNowStreaming = streaming != null
        val hudMetrics = resolveHudMetrics(current, input.metrics, streaming, hudConfig.enabled)
        val (audioStatus, isAudioMuted) = resolveAudioState(streaming, current)
        return current.copy(
            deviceName = deviceName,
            streamWidth = latestVideoSize?.streamWidth ?: current.streamWidth,
            streamHeight = latestVideoSize?.streamHeight ?: current.streamHeight,
            isStreaming = isNowStreaming,
            isPaused = session is SessionState.Paused,
            isReconnecting = reconnecting != null,
            reconnectAttempt = reconnecting?.attempt ?: 0,
            reconnectCountdownSec = if (reconnecting != null) current.reconnectCountdownSec else 0,
            isScreenOff = streaming?.let { it.isScreenOff || !it.isDisplayPowerOn } ?: false,
            isDisplayPowerOn = streaming?.isDisplayPowerOn ?: true,
            isScreenLocked = streaming?.isScreenLocked ?: false,
            unlockAttemptState = streaming?.unlockAttemptState ?: UnlockAttemptState.Idle,
            hudVisible = hudConfig.enabled,
            hudCorner = hudConfig.corner,
            hudOpacity = hudConfig.opacity,
            hudShowFps = hudConfig.showFps,
            hudShowLatency = hudConfig.showLatency,
            hudShowBitrate = hudConfig.showBitrate,
            hudBitrateUnit = hudConfig.bitrateUnit,
            hudLatencyMs = hudMetrics.latencyMs,
            hudBitrateMbps = hudMetrics.bitrateMbps,
            hudFps = hudMetrics.fps,
            enabledToolboxActions = input.enabledToolboxActions,
            audioStatus = audioStatus,
            isAudioMuted = isAudioMuted,
            nonFatalError = streaming?.nonFatalError?.let { ViewerErrorMapper.map(it) },
            fatalError = failed?.error?.let { ViewerErrorMapper.map(it) }
        )
    }

    private fun resolveAudioState(
        streaming: SessionState.Streaming?,
        current: MirrorViewerUiState
    ): Pair<AudioPlaybackStatus, Boolean> = if (streaming != null) {
        streaming.audioStatus to streaming.isAudioMuted
    } else {
        AudioPlaybackStatus.Disabled to current.isAudioMuted
    }

    private fun resolveHudMetrics(
        current: MirrorViewerUiState,
        metrics: SessionMetricsSnapshot,
        streaming: SessionState.Streaming?,
        hudEnabled: Boolean
    ): HudMetricsSnapshot {
        val now = nowMs()
        val isNowStreaming = streaming != null
        val turnedOn = !current.hudVisible && hudEnabled
        val streamToggled = current.isStreaming != isNowStreaming
        val intervalElapsed =
            lastHudUpdateMs == 0L || now - lastHudUpdateMs >= HUD_REFRESH_INTERVAL_MS
        return when {
            !hudEnabled -> {
                lastHudUpdateMs = 0L
                HudMetricsSnapshot(latencyMs = 0, bitrateMbps = 0f, fps = 0)
            }

            !turnedOn && !streamToggled && !intervalElapsed -> HudMetricsSnapshot(
                latencyMs = current.hudLatencyMs,
                bitrateMbps = current.hudBitrateMbps,
                fps = current.hudFps
            )

            else -> {
                lastHudUpdateMs = now
                HudMetricsSnapshot(
                    latencyMs = resolveLatencyMs(metrics, streaming, current.hudLatencyMs),
                    bitrateMbps = if (streaming != null) metrics.throughputMbps else 0f,
                    fps = metrics.fps.roundToInt()
                )
            }
        }
    }

    private data class HudMetricsSnapshot(val latencyMs: Int, val bitrateMbps: Float, val fps: Int)
    private fun resolveDeviceName(active: CoordinatorState.Active?, fallback: String): String =
        active?.device?.displayName ?: deviceStore.get(deviceId)?.displayName ?: fallback

    private fun extractVideoSize(session: SessionState?): VideoSize? = when (session) {
        is SessionState.Streaming -> session.videoSize
        is SessionState.Paused -> session.videoSize
        else -> null
    }

    private fun resolveLatencyMs(
        metrics: SessionMetricsSnapshot,
        streaming: SessionState.Streaming?,
        fallback: Int
    ): Int = metrics.latestRttUs?.let { (it / MICROS_PER_MILLI).toInt() }
        ?: streaming?.rttMs?.toInt()
        ?: fallback

    private fun updateCountdownTimer(session: SessionState?) {
        if (session !is SessionState.Reconnecting) {
            cancelCountdown()
            return
        }
        if (activeReconnectAttempt == session.attempt && countdownJob?.isActive == true) return
        activeReconnectAttempt = session.attempt
        countdownJob?.cancel()
        val initialSeconds = ((session.nextRetryDelayMs + MILLIS_ROUND_UP) / MILLIS_PER_SEC)
            .toInt()
            .coerceAtLeast(0)
        mutableState.update { it.copy(reconnectCountdownSec = initialSeconds) }
        countdownJob = scope.launch {
            var remaining = initialSeconds
            while (remaining > 0) {
                delay(MILLIS_PER_SEC)
                remaining -= 1
                mutableState.update { it.copy(reconnectCountdownSec = remaining) }
            }
        }
    }

    private companion object {
        const val MICROS_PER_MILLI = 1_000L
        const val MILLIS_PER_SEC = 1_000L
        const val MILLIS_ROUND_UP = 999L
        const val HUD_REFRESH_INTERVAL_MS = 1_000L
    }
}
