package com.mastersoft.velocast.ui.viewmodel

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Surface
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.IntOffset
import com.mastersoft.velocast.DiagnosticsExporter
import com.mastersoft.velocast.MirrorPreferences
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.ViewerDiagnosticsSnapshot
import com.mastersoft.velocast.ViewerDiagnosticsTracker
import com.mastersoft.velocast.client.AndroidViewerClipboardBridge
import com.mastersoft.velocast.client.ClientMediaSession
import com.mastersoft.velocast.client.ClipboardSyncPolicy
import com.mastersoft.velocast.client.ConnectionCoordinator
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.SessionMetricsSnapshot
import com.mastersoft.velocast.client.TouchPipeline
import com.mastersoft.velocast.client.UnlockPinStore
import com.mastersoft.velocast.client.sendClipboard
import com.mastersoft.velocast.client.sendText
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.protocol.DeviceAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Preferences slice observed by `SettingsViewModel` (`S13B`). */
@Immutable
data class ViewerSettingsPrefs(
    val autoConnectEnabled: Boolean = true,
    val keepOldPhoneAwake: Boolean = true,
    val qualityPreset: StreamQualityPreset = StreamQualityPreset.AUTO,
    val hudEnabled: Boolean = false,
    val hudCorner: HudCorner = HudCorner.TopEnd,
    val clipboardHostToViewerEnabled: Boolean = false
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
    val toolboxOffset: StateFlow<IntOffset>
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
}

/** Gateway backing `SettingsViewModel` (`S13B`). */
interface ViewerSettingsGateway {
    val preferencesFlow: StateFlow<ViewerSettingsPrefs>
    val telemetryFlow: StateFlow<SettingsTelemetryUi>
    val unlockPinStore: UnlockPinStore
    fun setAutoConnectEnabled(enabled: Boolean)
    fun setKeepOldPhoneAwake(enabled: Boolean)
    fun setQualityPreset(preset: StreamQualityPreset)
    fun setHudEnabled(enabled: Boolean)
    fun setHudCorner(corner: HudCorner)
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
    private val clipboardBridge = AndroidViewerClipboardBridge(context)
    private val mutableHudEnabled = MutableStateFlow(prefs.hudEnabled)
    private val mutableHudCorner = MutableStateFlow(prefs.hudCorner)
    private val mutableHudOpacity = MutableStateFlow(prefs.hudOpacity)
    private val mutableToolboxOffset = MutableStateFlow(
        IntOffset(prefs.toolboxOffsetX, prefs.toolboxOffsetY)
    )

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
    override val toolboxOffset: StateFlow<IntOffset> = mutableToolboxOffset.asStateFlow()
    override val touchPipeline: TouchPipeline?
        get() = activeSessionProvider()?.touchPipeline

    override fun registerNextFrameRenderedCallback(onNextFrame: () -> Unit) {
        activeSessionProvider()?.setNextFrameRenderedListener(onNextFrame)
    }

    fun syncPreferencesFromPrefs() {
        mutableHudEnabled.value = prefs.hudEnabled
        mutableHudCorner.value = prefs.hudCorner
        mutableHudOpacity.value = prefs.hudOpacity
    }

    override fun saveToolboxOffset(offset: IntOffset) {
        prefs.toolboxOffsetX = offset.x
        prefs.toolboxOffsetY = offset.y
        mutableToolboxOffset.value = offset
    }

    override fun bindSurface(surface: Surface?) {
        val session = activeSessionProvider() ?: return
        if (surface != null) session.attachSurface(surface) else session.detachSurface()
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
    private val mutablePrefs = MutableStateFlow(readPrefs())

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

    override fun setAutoConnectEnabled(enabled: Boolean) {
        sessionGateway.setAutoConnectEnabled(enabled)
        refreshPrefs()
    }

    override fun setKeepOldPhoneAwake(enabled: Boolean) {
        prefs.keepScreenAwake = enabled
        refreshPrefs()
    }

    override fun setQualityPreset(preset: StreamQualityPreset) {
        prefs.qualityPreset = preset
        scope.launch {
            activeSessionProvider()?.reconfigureStream(preset.toStreamConfig())
        }
        refreshPrefs()
    }

    override fun setHudEnabled(enabled: Boolean) {
        prefs.hudEnabled = enabled
        onMirrorPrefsChanged()
        refreshPrefs()
    }

    override fun setHudCorner(corner: HudCorner) {
        prefs.hudCorner = corner
        onMirrorPrefsChanged()
        refreshPrefs()
    }

    override fun setClipboardHostToViewerEnabled(enabled: Boolean) {
        prefs.clipboardHostToViewerEnabled = enabled
        activeSessionProvider()?.clipboardSync?.updatePolicy(
            ClipboardSyncPolicy(viewerToHostOnPaste = true, hostToViewerEnabled = enabled)
        )
        refreshPrefs()
    }

    override suspend fun disconnectIfActive(deviceId: String) {
        val active = coordinator.state.value as? CoordinatorState.Active
        if (active?.device?.id == deviceId) {
            coordinator.disconnect()
        }
    }

    private fun refreshPrefs() {
        mutablePrefs.value = readPrefs()
    }

    private fun readPrefs(): ViewerSettingsPrefs = ViewerSettingsPrefs(
        autoConnectEnabled = prefs.autoConnectEnabled,
        keepOldPhoneAwake = prefs.keepScreenAwake,
        qualityPreset = prefs.qualityPreset,
        hudEnabled = prefs.hudEnabled,
        hudCorner = prefs.hudCorner,
        clipboardHostToViewerEnabled = prefs.clipboardHostToViewerEnabled
    )
}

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
