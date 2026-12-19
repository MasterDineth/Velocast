package com.mastersoft.velocast.ui.viewmodel

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Surface
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.IntOffset
import com.mastersoft.velocast.DiagnosticsExporter
import com.mastersoft.velocast.FeatureFlags
import com.mastersoft.velocast.HudBitrateUnit
import com.mastersoft.velocast.MirrorPreferences
import com.mastersoft.velocast.StreamCodecPreference
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.ViewerDiagnosticsSnapshot
import com.mastersoft.velocast.ViewerDiagnosticsTracker
import com.mastersoft.velocast.client.AndroidViewerClipboardBridge
import com.mastersoft.velocast.client.ClientMediaSession
import com.mastersoft.velocast.client.ClipboardSyncPolicy
import com.mastersoft.velocast.client.ConnectionCoordinator
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.RecordingResult
import com.mastersoft.velocast.client.RecordingState
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.SessionMetricsSnapshot
import com.mastersoft.velocast.client.TouchPipeline
import com.mastersoft.velocast.client.UnlockPinStore
import com.mastersoft.velocast.client.sendClipboard
import com.mastersoft.velocast.client.sendText
import com.mastersoft.velocast.client.startRecording
import com.mastersoft.velocast.client.stopRecording
import com.mastersoft.velocast.client.toggleAudioMute
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.recording.MediaStoreRecordingOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Preferences slice observed by `SettingsViewModel` (`S13B`). */
@Immutable
data class ViewerSettingsPrefs(
    val autoConnectEnabled: Boolean = true,
    val keepOldPhoneAwake: Boolean = true,
    val qualityPreset: StreamQualityPreset = StreamQualityPreset.AUTO,
    val streamCodecPreference: StreamCodecPreference = StreamCodecPreference.AUTO,
    val customBitrateMbps: Int? = null,
    val streamResolutionScale: Float = 1.0f,
    val recordingIncludeAudio: Boolean = true,
    val recordingSubfolder: String = MediaStoreRecordingOutput.DEFAULT_SUBFOLDER,
    val hudEnabled: Boolean = false,
    val hudCorner: HudCorner = HudCorner.TopEnd,
    val hudShowFps: Boolean = true,
    val hudShowLatency: Boolean = true,
    val hudShowBitrate: Boolean = true,
    val hudBitrateUnit: HudBitrateUnit = HudBitrateUnit.MBPS,
    val clipboardHostToViewerEnabled: Boolean = false,
    val fileRecoveryEnabled: Boolean = FeatureFlags.FILE_RECOVERY,
    val audioForwardingEnabled: Boolean = FeatureFlags.AUDIO_FORWARDING,
    val enabledToolboxActions: Set<ToolboxAction> = ToolboxAction.entries.toSet()
)

/** Live-vs-preview telemetry slice rendered in Settings (`FUN-12`). */
@Immutable
data class SettingsTelemetryUi(
    val isLive: Boolean = false,
    val latencyMs: Int? = null,
    val fps: Int? = null,
    val bitrateMbps: Float? = null
)

/** Gateway backing `MirrorViewerViewModel` (`S13B`). */
interface ViewerMirrorGateway {
    val coordinatorState: StateFlow<CoordinatorState>
    val metricsState: StateFlow<SessionMetricsSnapshot>
    val hudEnabled: StateFlow<Boolean>
    val hudCorner: StateFlow<HudCorner>
    val hudOpacity: StateFlow<Float>
    val hudShowFps: StateFlow<Boolean>
    val hudShowLatency: StateFlow<Boolean>
    val hudShowBitrate: StateFlow<Boolean>
    val hudBitrateUnit: StateFlow<HudBitrateUnit>
    val toolboxOffset: StateFlow<IntOffset>
    val enabledToolboxActions: StateFlow<Set<ToolboxAction>>
        get() = DEFAULT_TOOLBOX_ACTIONS_FLOW
    val touchPipeline: TouchPipeline?
    fun registerNextFrameRenderedCallback(onNextFrame: () -> Unit) = Unit
    fun saveToolboxOffset(offset: IntOffset)
    fun bindSurface(surface: Surface?)
    suspend fun setPaused(paused: Boolean)
    fun retryNow()
    suspend fun disconnect()
    fun sendDeviceAction(action: DeviceAction)
    fun sendKeyPress(keyCode: Int)
    suspend fun sendText(text: String)
    suspend fun sendClipboard(text: String, paste: Boolean = true)
    fun readViewerClipboardText(): String?
    val onToggleAudioMute: () -> Unit
        get() = {}
    val recording: MirrorRecordingController
        get() = NoOpMirrorRecordingController
}

/** Screen recording controller exposed via [ViewerMirrorGateway.recording] (`S18C`). */
interface MirrorRecordingController {
    val recordingSubfolder: String
        get() = MediaStoreRecordingOutput.DEFAULT_SUBFOLDER
    val state: StateFlow<RecordingState>
        get() = DEFAULT_RECORDING_STATE_FLOW
    val results: Flow<RecordingResult>
        get() = emptyFlow()
    fun startRecording(): Boolean = false
    fun stopRecording() = Unit
}

private object NoOpMirrorRecordingController : MirrorRecordingController

/** Feature-flag controller exposed via [ViewerSettingsGateway.featureFlags] (`S18A`, `S18B`). */
interface FeatureFlagController {
    fun setFileRecoveryEnabled(enabled: Boolean) = Unit
    fun setAudioForwardingEnabled(enabled: Boolean) = Unit
}

/** Mirror toolbox customization controller exposed via [ViewerSettingsGateway.toolboxCustomization]. */
interface ToolboxCustomizationController {
    fun setActionEnabled(action: ToolboxAction, enabled: Boolean) = Unit
    fun resetToDefaults() = Unit
}

/** Stream encoder & MP4 recording preferences controller (`S18C`). */
interface StreamAndRecordingSettingsController {
    fun setStreamCodecPreference(preference: StreamCodecPreference) = Unit
    fun setCustomBitrateMbps(bitrateMbps: Int?) = Unit
    fun setStreamResolutionScale(scale: Float) = Unit
    fun setRecordingIncludeAudio(enabled: Boolean) = Unit
    fun setRecordingSubfolder(subfolder: String) = Unit
}

/** Gateway backing `SettingsViewModel` (`S13B`). */
interface ViewerSettingsGateway {
    val preferencesFlow: StateFlow<ViewerSettingsPrefs>
    val telemetryFlow: StateFlow<SettingsTelemetryUi>
    val unlockPinStore: UnlockPinStore
    val featureFlags: FeatureFlagController
        get() = object : FeatureFlagController {}
    val toolboxCustomization: ToolboxCustomizationController
        get() = object : ToolboxCustomizationController {}
    val streamAndRecording: StreamAndRecordingSettingsController
        get() = object : StreamAndRecordingSettingsController {}
    fun setAutoConnectEnabled(enabled: Boolean)
    fun setKeepOldPhoneAwake(enabled: Boolean)
    fun setQualityPreset(preset: StreamQualityPreset)
    fun setHudEnabled(enabled: Boolean)
    fun setHudCorner(corner: HudCorner)
    fun setHudShowFps(enabled: Boolean)
    fun setHudShowLatency(enabled: Boolean)
    fun setHudShowBitrate(enabled: Boolean)
    fun setHudBitrateUnit(unit: HudBitrateUnit)
    fun setClipboardHostToViewerEnabled(enabled: Boolean)
    suspend fun disconnectIfActive(deviceId: String)
}

/** Gateway backing `DiagnosticsViewModel` (`S13B`). */
interface ViewerDiagnosticsGateway {
    val snapshot: StateFlow<ViewerDiagnosticsSnapshot>
    val redactIpAddresses: StateFlow<Boolean>
    fun setRedactIpAddresses(redact: Boolean)
    fun refresh()
    fun copyReport(reportText: String)
    fun shareReport(reportText: String)
    fun recordEvent(
        category: String,
        message: String,
        level: LogLevel = LogLevel.Info,
        error: SessionError? = null
    ) = Unit
}

/** Production implementation of [ViewerMirrorGateway]. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CoordinatorMirrorGateway(
    context: Context,
    private val coordinator: ConnectionCoordinator,
    private val prefs: MirrorPreferences,
    private val activeSessionProvider: () -> ClientMediaSession?,
    scope: CoroutineScope
) : ViewerMirrorGateway {
    private val appContext = context.applicationContext
    private val clipboardBridge = AndroidViewerClipboardBridge(context)
    private val mutableHudEnabled = MutableStateFlow(prefs.hudEnabled)
    private val mutableHudCorner = MutableStateFlow(prefs.hudCorner)
    private val mutableHudOpacity = MutableStateFlow(prefs.hudOpacity)
    private val mutableHudShowFps = MutableStateFlow(prefs.hudShowFps)
    private val mutableHudShowLatency = MutableStateFlow(prefs.hudShowLatency)
    private val mutableHudShowBitrate = MutableStateFlow(prefs.hudShowBitrate)
    private val mutableHudBitrateUnit = MutableStateFlow(prefs.hudBitrateUnit)
    private val mutableToolboxOffset = MutableStateFlow(
        IntOffset(prefs.toolboxOffsetX, prefs.toolboxOffsetY)
    )
    private val mutableEnabledToolboxActions = MutableStateFlow(prefs.enabledToolboxActions)

    override val coordinatorState: StateFlow<CoordinatorState> = coordinator.state

    override val metricsState: StateFlow<SessionMetricsSnapshot> = coordinator.state
        .flatMapLatest { state ->
            val session = if (state is CoordinatorState.Active) activeSessionProvider() else null
            session?.metricsState ?: emptyFlow()
        }
        .stateIn(scope, SharingStarted.Eagerly, SessionMetricsSnapshot())

    override val hudEnabled: StateFlow<Boolean> = mutableHudEnabled.asStateFlow()
    override val hudCorner: StateFlow<HudCorner> = mutableHudCorner.asStateFlow()
    override val hudOpacity: StateFlow<Float> = mutableHudOpacity.asStateFlow()
    override val hudShowFps: StateFlow<Boolean> = mutableHudShowFps.asStateFlow()
    override val hudShowLatency: StateFlow<Boolean> = mutableHudShowLatency.asStateFlow()
    override val hudShowBitrate: StateFlow<Boolean> = mutableHudShowBitrate.asStateFlow()
    override val hudBitrateUnit: StateFlow<HudBitrateUnit> = mutableHudBitrateUnit.asStateFlow()
    override val toolboxOffset: StateFlow<IntOffset> = mutableToolboxOffset.asStateFlow()
    override val enabledToolboxActions: StateFlow<Set<ToolboxAction>> =
        mutableEnabledToolboxActions.asStateFlow()
    override val touchPipeline: TouchPipeline?
        get() = activeSessionProvider()?.touchPipeline

    override fun registerNextFrameRenderedCallback(onNextFrame: () -> Unit) {
        activeSessionProvider()?.nextFrameRenderedListener = onNextFrame
    }

    val syncPreferencesFromPrefs: () -> Unit = {
        mutableHudEnabled.value = prefs.hudEnabled
        mutableHudCorner.value = prefs.hudCorner
        mutableHudOpacity.value = prefs.hudOpacity
        mutableHudShowFps.value = prefs.hudShowFps
        mutableHudShowLatency.value = prefs.hudShowLatency
        mutableHudShowBitrate.value = prefs.hudShowBitrate
        mutableHudBitrateUnit.value = prefs.hudBitrateUnit
        mutableEnabledToolboxActions.value = prefs.enabledToolboxActions
    }

    override fun saveToolboxOffset(offset: IntOffset) {
        prefs.toolboxOffsetX = offset.x
        prefs.toolboxOffsetY = offset.y
        mutableToolboxOffset.value = offset
    }

    override fun bindSurface(surface: Surface?) {
        activeSessionProvider()?.bindSurface(surface)
    }

    override suspend fun setPaused(paused: Boolean) {
        val engine = coordinator.activeEngine ?: return
        if (paused) engine.pause() else engine.resume()
    }

    override fun retryNow() = coordinator.retryNow()

    override suspend fun disconnect() = coordinator.disconnect()

    override fun sendDeviceAction(action: DeviceAction) {
        activeSessionProvider()?.sendDeviceAction(action)
    }

    override fun sendKeyPress(keyCode: Int) {
        activeSessionProvider()?.sendKeyPress(keyCode)
    }

    override suspend fun sendText(text: String) {
        val engine = coordinator.activeEngine ?: return
        if (engine.isSessionEncrypted) engine.sendText(text)
    }

    override suspend fun sendClipboard(text: String, paste: Boolean) {
        val engine = coordinator.activeEngine ?: return
        if (engine.isSessionEncrypted) engine.sendClipboard(text, paste)
    }

    override fun readViewerClipboardText(): String? = clipboardBridge.getText()

    override val onToggleAudioMute: () -> Unit = {
        activeSessionProvider()?.toggleAudioMute()
    }

    override val recording: MirrorRecordingController = object : MirrorRecordingController {
        override val recordingSubfolder: String
            get() = prefs.recordingSubfolder

        override val state: StateFlow<RecordingState> = coordinator.state
            .flatMapLatest { state ->
                val session =
                    if (state is CoordinatorState.Active) activeSessionProvider() else null
                session?.recordingState ?: flowOf(RecordingState.Idle)
            }
            .stateIn(scope, SharingStarted.Eagerly, RecordingState.Idle)

        override val results: Flow<RecordingResult> = coordinator.state
            .mapNotNull { activeSessionProvider() }
            .distinctUntilChanged()
            .flatMapLatest { session -> session.recordingResults }

        override fun startRecording(): Boolean {
            val session = activeSessionProvider() ?: return false
            val target = MediaStoreRecordingOutput.create(
                context = appContext,
                subfolder = prefs.recordingSubfolder
            )
            return session.startRecording(
                outputTarget = target,
                includeAudio = prefs.recordingIncludeAudio
            )
        }

        override fun stopRecording() {
            activeSessionProvider()?.stopRecording()
        }
    }
}

/** Production implementation of [ViewerSettingsGateway]. */
class PreferencesViewerSettingsGateway(
    private val prefs: MirrorPreferences,
    private val coordinator: ConnectionCoordinator,
    private val sessionGateway: CoordinatorViewerSessionGateway,
    private val activeSessionProvider: () -> ClientMediaSession?,
    override val unlockPinStore: UnlockPinStore,
    diagnosticsTracker: ViewerDiagnosticsTracker,
    private val scope: CoroutineScope,
    private val onMirrorPrefsChanged: () -> Unit = {}
) : ViewerSettingsGateway {
    private val mutablePrefs = MutableStateFlow(readViewerSettingsPrefs(prefs))

    override val preferencesFlow: StateFlow<ViewerSettingsPrefs> = mutablePrefs.asStateFlow()

    override val telemetryFlow: StateFlow<SettingsTelemetryUi> = diagnosticsTracker.snapshot
        .map { snap ->
            SettingsTelemetryUi(
                isLive = snap.hasLiveTelemetry,
                latencyMs = snap.liveLatencyMs,
                fps = snap.liveFps,
                bitrateMbps = snap.liveBitrateMbps
            )
        }
        .stateIn(scope, SharingStarted.Eagerly, SettingsTelemetryUi())

    override val featureFlags: FeatureFlagController = object : FeatureFlagController {
        override fun setFileRecoveryEnabled(enabled: Boolean) {
            prefs.fileRecoveryEnabled = enabled
            mutablePrefs.value = readViewerSettingsPrefs(prefs)
        }

        override fun setAudioForwardingEnabled(enabled: Boolean) {
            prefs.audioForwardingEnabled = enabled
            mutablePrefs.value = readViewerSettingsPrefs(prefs)
        }
    }

    override val toolboxCustomization: ToolboxCustomizationController =
        object : ToolboxCustomizationController {
            override fun setActionEnabled(action: ToolboxAction, enabled: Boolean) {
                val updated = if (enabled) {
                    prefs.enabledToolboxActions + action
                } else {
                    prefs.enabledToolboxActions - action
                }
                prefs.enabledToolboxActions = updated
                onMirrorPrefsChanged()
                mutablePrefs.value = readViewerSettingsPrefs(prefs)
            }

            override fun resetToDefaults() {
                prefs.resetToolboxActions()
                onMirrorPrefsChanged()
                mutablePrefs.value = readViewerSettingsPrefs(prefs)
            }
        }

    override val streamAndRecording: StreamAndRecordingSettingsController =
        object : StreamAndRecordingSettingsController {
            override fun setStreamCodecPreference(preference: StreamCodecPreference) {
                prefs.streamCodecPreference = preference
                mutablePrefs.value = readViewerSettingsPrefs(prefs)
            }

            override fun setCustomBitrateMbps(bitrateMbps: Int?) {
                prefs.customBitrateMbps = bitrateMbps
                scope.launch {
                    activeSessionProvider()?.reconfigureStream(prefs.resolveStreamConfig())
                }
                mutablePrefs.value = readViewerSettingsPrefs(prefs)
            }

            override fun setStreamResolutionScale(scale: Float) {
                prefs.streamResolutionScale = scale
                scope.launch {
                    activeSessionProvider()?.reconfigureStream(prefs.resolveStreamConfig())
                }
                mutablePrefs.value = readViewerSettingsPrefs(prefs)
            }

            override fun setRecordingIncludeAudio(enabled: Boolean) {
                prefs.recordingIncludeAudio = enabled
                mutablePrefs.value = readViewerSettingsPrefs(prefs)
            }

            override fun setRecordingSubfolder(subfolder: String) {
                prefs.recordingSubfolder = subfolder
                mutablePrefs.value = readViewerSettingsPrefs(prefs)
            }
        }

    override fun setAutoConnectEnabled(enabled: Boolean) {
        sessionGateway.setAutoConnectEnabled(enabled)
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override fun setKeepOldPhoneAwake(enabled: Boolean) {
        prefs.keepScreenAwake = enabled
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override fun setQualityPreset(preset: StreamQualityPreset) {
        prefs.qualityPreset = preset
        prefs.clearStreamOverrides()
        scope.launch {
            activeSessionProvider()?.reconfigureStream(prefs.resolveStreamConfig())
        }
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override fun setHudEnabled(enabled: Boolean) {
        prefs.hudEnabled = enabled
        onMirrorPrefsChanged()
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override fun setHudCorner(corner: HudCorner) {
        prefs.hudCorner = corner
        onMirrorPrefsChanged()
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override fun setHudShowFps(enabled: Boolean) {
        prefs.hudShowFps = enabled
        onMirrorPrefsChanged()
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override fun setHudShowLatency(enabled: Boolean) {
        prefs.hudShowLatency = enabled
        onMirrorPrefsChanged()
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override fun setHudShowBitrate(enabled: Boolean) {
        prefs.hudShowBitrate = enabled
        onMirrorPrefsChanged()
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override fun setHudBitrateUnit(unit: HudBitrateUnit) {
        prefs.hudBitrateUnit = unit
        onMirrorPrefsChanged()
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override fun setClipboardHostToViewerEnabled(enabled: Boolean) {
        prefs.clipboardHostToViewerEnabled = enabled
        activeSessionProvider()?.clipboardSync?.updatePolicy(
            ClipboardSyncPolicy(viewerToHostOnPaste = true, hostToViewerEnabled = enabled)
        )
        mutablePrefs.value = readViewerSettingsPrefs(prefs)
    }

    override suspend fun disconnectIfActive(deviceId: String) {
        val active = coordinator.state.value as? CoordinatorState.Active
        if (active?.device?.id == deviceId) {
            coordinator.disconnect()
        }
    }
}

private fun readViewerSettingsPrefs(prefs: MirrorPreferences): ViewerSettingsPrefs =
    ViewerSettingsPrefs(
        autoConnectEnabled = prefs.autoConnectEnabled,
        keepOldPhoneAwake = prefs.keepScreenAwake,
        qualityPreset = prefs.qualityPreset,
        streamCodecPreference = prefs.streamCodecPreference,
        customBitrateMbps = prefs.customBitrateMbps,
        streamResolutionScale = prefs.streamResolutionScale,
        recordingIncludeAudio = prefs.recordingIncludeAudio,
        recordingSubfolder = prefs.recordingSubfolder,
        hudEnabled = prefs.hudEnabled,
        hudCorner = prefs.hudCorner,
        hudShowFps = prefs.hudShowFps,
        hudShowLatency = prefs.hudShowLatency,
        hudShowBitrate = prefs.hudShowBitrate,
        hudBitrateUnit = prefs.hudBitrateUnit,
        clipboardHostToViewerEnabled = prefs.clipboardHostToViewerEnabled,
        fileRecoveryEnabled = prefs.fileRecoveryEnabled,
        audioForwardingEnabled = prefs.audioForwardingEnabled,
        enabledToolboxActions = prefs.enabledToolboxActions
    )

private val DEFAULT_TOOLBOX_ACTIONS_FLOW: StateFlow<Set<ToolboxAction>> =
    MutableStateFlow(ToolboxAction.entries.toSet())

private val DEFAULT_RECORDING_STATE_FLOW: StateFlow<RecordingState> =
    MutableStateFlow(RecordingState.Idle)

/** Production implementation of [ViewerDiagnosticsGateway]. */
class TrackerViewerDiagnosticsGateway(
    private val context: Context,
    private val prefs: MirrorPreferences,
    private val tracker: ViewerDiagnosticsTracker,
    private val onShareText: (String) -> Unit
) : ViewerDiagnosticsGateway {
    private val mutableRedactIp = MutableStateFlow(prefs.redactDiagnosticsIp)

    override val snapshot: StateFlow<ViewerDiagnosticsSnapshot> = tracker.snapshot
    override val redactIpAddresses: StateFlow<Boolean> = mutableRedactIp.asStateFlow()

    override fun setRedactIpAddresses(redact: Boolean) {
        prefs.redactDiagnosticsIp = redact
        mutableRedactIp.value = redact
    }

    override fun refresh() = tracker.refreshSnapshot()

    override fun copyReport(reportText: String) {
        val safe = DiagnosticsExporter.redact(reportText, mutableRedactIp.value)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(CLIP_DIAGNOSTICS_LABEL, safe))
    }

    override fun shareReport(reportText: String) {
        val safe = DiagnosticsExporter.redact(reportText, mutableRedactIp.value)
        onShareText(safe)
    }

    override fun recordEvent(
        category: String,
        message: String,
        level: LogLevel,
        error: SessionError?
    ) = tracker.recordEvent(category, message, level, error)

    private companion object {
        const val CLIP_DIAGNOSTICS_LABEL = "VeloCast diagnostics"
    }
}
