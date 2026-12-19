@file:Suppress("MagicNumber", "TooManyFunctions")

package com.mastersoft.velocast.ui

import android.view.Surface
import androidx.compose.ui.unit.IntOffset
import com.mastersoft.velocast.HudBitrateUnit
import com.mastersoft.velocast.StreamCodecPreference
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.ViewerDiagnosticsSnapshot
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.InMemoryUnlockPinStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.RecordingResult
import com.mastersoft.velocast.client.RecordingState
import com.mastersoft.velocast.client.SessionMetricsSnapshot
import com.mastersoft.velocast.client.TouchPipeline
import com.mastersoft.velocast.client.UnlockPinStore
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.launcher.adb.AdbQrPayload
import com.mastersoft.velocast.launcher.adb.AdbUsbState
import com.mastersoft.velocast.launcher.adb.PrepareReport
import com.mastersoft.velocast.launcher.adb.PrepareStepId
import com.mastersoft.velocast.launcher.adb.PrepareStepResult
import com.mastersoft.velocast.launcher.adb.PrepareStepStatus
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.recording.MediaStoreRecordingOutput
import com.mastersoft.velocast.ui.viewmodel.FeatureFlagController
import com.mastersoft.velocast.ui.viewmodel.MirrorRecordingController
import com.mastersoft.velocast.ui.viewmodel.OnboardingGateway
import com.mastersoft.velocast.ui.viewmodel.SettingsTelemetryUi
import com.mastersoft.velocast.ui.viewmodel.StreamAndRecordingSettingsController
import com.mastersoft.velocast.ui.viewmodel.ToolboxCustomizationController
import com.mastersoft.velocast.ui.viewmodel.ViewerDiagnosticsGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerMirrorGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerPairingGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerPrepareGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerSessionGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerSettingsGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerSettingsPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) :
    TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

class FakeOnboardingGateway : OnboardingGateway {
    var completedCalls = 0
        private set
    var notificationRequestCalls = 0
        private set

    override fun markOnboardingCompleted() {
        completedCalls += 1
    }

    override fun requestNotificationPermission() {
        notificationRequestCalls += 1
    }
}

class FakeViewerSessionGateway(initialAutoConnect: Boolean = true) : ViewerSessionGateway {
    val mutableCoordinatorState = MutableStateFlow<CoordinatorState>(CoordinatorState.Idle)
    override val coordinatorState: StateFlow<CoordinatorState> = mutableCoordinatorState

    val mutableAutoConnect = MutableStateFlow(initialAutoConnect)
    override val autoConnectEnabled: StateFlow<Boolean> = mutableAutoConnect

    val connectedDeviceIds = mutableListOf<String>()
    val wokenDeviceIds = mutableListOf<String>()
    var retryCalls = 0
    var disconnectCalls = 0
    var copyCalls = 0
    var diagnosticsPayload = "redacted_diagnostics_line"

    override fun connectDevice(deviceId: String) {
        connectedDeviceIds += deviceId
    }

    override fun retryNow() {
        retryCalls += 1
    }

    override suspend fun disconnect() {
        disconnectCalls += 1
        mutableCoordinatorState.value = CoordinatorState.Idle
    }

    override suspend fun wakeDevice(deviceId: String) {
        wokenDeviceIds += deviceId
    }

    override fun setAutoConnectEnabled(enabled: Boolean) {
        mutableAutoConnect.value = enabled
    }

    override fun copyDiagnostics(): String {
        copyCalls += 1
        return diagnosticsPayload
    }
}

class FakeViewerMirrorGateway(
    val sessionGateway: FakeViewerSessionGateway = FakeViewerSessionGateway()
) : ViewerMirrorGateway {
    override val coordinatorState: StateFlow<CoordinatorState> = sessionGateway.coordinatorState
    val mutableMetricsState = MutableStateFlow(SessionMetricsSnapshot())
    override val metricsState: StateFlow<SessionMetricsSnapshot> = mutableMetricsState

    val mutableHudEnabled = MutableStateFlow(false)
    override val hudEnabled: StateFlow<Boolean> = mutableHudEnabled

    val mutableHudCorner = MutableStateFlow(HudCorner.TopEnd)
    override val hudCorner: StateFlow<HudCorner> = mutableHudCorner

    val mutableHudOpacity = MutableStateFlow(0.85f)
    override val hudOpacity: StateFlow<Float> = mutableHudOpacity

    val mutableHudShowFps = MutableStateFlow(true)
    override val hudShowFps: StateFlow<Boolean> = mutableHudShowFps

    val mutableHudShowLatency = MutableStateFlow(true)
    override val hudShowLatency: StateFlow<Boolean> = mutableHudShowLatency

    val mutableHudShowBitrate = MutableStateFlow(true)
    override val hudShowBitrate: StateFlow<Boolean> = mutableHudShowBitrate

    val mutableHudBitrateUnit = MutableStateFlow(HudBitrateUnit.MBPS)
    override val hudBitrateUnit: StateFlow<HudBitrateUnit> = mutableHudBitrateUnit

    val mutableToolboxOffset = MutableStateFlow(IntOffset.Zero)
    override val toolboxOffset: StateFlow<IntOffset> = mutableToolboxOffset
    val mutableEnabledToolboxActions = MutableStateFlow(ToolboxAction.entries.toSet())
    override val enabledToolboxActions: StateFlow<Set<ToolboxAction>> =
        mutableEnabledToolboxActions
    override val touchPipeline: TouchPipeline? = null

    val sentActions = mutableListOf<DeviceAction>()
    val sentKeyCodes = mutableListOf<Int>()
    val sentTexts = mutableListOf<String>()
    val sentClipboard = mutableListOf<Pair<String, Boolean>>()
    var clipboardText: String? = null
    var pauseCalls = 0
    var resumeCalls = 0
    var attachCalls = 0
    var detachCalls = 0

    override fun saveToolboxOffset(offset: IntOffset) {
        mutableToolboxOffset.value = offset
    }

    override fun bindSurface(surface: Surface?) {
        if (surface != null) attachCalls += 1 else detachCalls += 1
    }

    override suspend fun setPaused(paused: Boolean) {
        if (paused) pauseCalls += 1 else resumeCalls += 1
    }

    override fun retryNow() = sessionGateway.retryNow()

    override suspend fun disconnect() = sessionGateway.disconnect()

    override fun sendDeviceAction(action: DeviceAction) {
        sentActions += action
    }

    override fun sendKeyPress(keyCode: Int) {
        sentKeyCodes += keyCode
    }

    override suspend fun sendText(text: String) {
        sentTexts += text
    }

    override suspend fun sendClipboard(text: String, paste: Boolean) {
        sentClipboard += text to paste
    }

    var audioMuteToggleCount = 0

    override fun readViewerClipboardText(): String? = clipboardText

    override val onToggleAudioMute: () -> Unit = {
        audioMuteToggleCount++
    }

    val mutableRecordingState = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val mutableRecordingResults = MutableSharedFlow<RecordingResult>(extraBufferCapacity = 8)
    var startRecordingCalls = 0
    var stopRecordingCalls = 0
    var startRecordingReturnValue = true
    var recordingSubfolderValue = MediaStoreRecordingOutput.DEFAULT_SUBFOLDER

    override val recording: MirrorRecordingController = object : MirrorRecordingController {
        override val recordingSubfolder: String
            get() = recordingSubfolderValue
        override val state: StateFlow<RecordingState> = mutableRecordingState
        override val results: Flow<RecordingResult> = mutableRecordingResults
        override fun startRecording(): Boolean {
            startRecordingCalls += 1
            return startRecordingReturnValue
        }

        override fun stopRecording() {
            stopRecordingCalls += 1
        }
    }
}

class FakeViewerSettingsGateway(
    override val unlockPinStore: UnlockPinStore = InMemoryUnlockPinStore()
) : ViewerSettingsGateway {
    val mutablePrefs = MutableStateFlow(ViewerSettingsPrefs())
    override val preferencesFlow: StateFlow<ViewerSettingsPrefs> = mutablePrefs

    val mutableTelemetry = MutableStateFlow(SettingsTelemetryUi())
    override val telemetryFlow: StateFlow<SettingsTelemetryUi> = mutableTelemetry

    val disconnectedDeviceIds = mutableListOf<String>()

    override val featureFlags: FeatureFlagController = object : FeatureFlagController {
        override fun setFileRecoveryEnabled(enabled: Boolean) {
            mutablePrefs.value = mutablePrefs.value.copy(fileRecoveryEnabled = enabled)
        }

        override fun setAudioForwardingEnabled(enabled: Boolean) {
            mutablePrefs.value = mutablePrefs.value.copy(audioForwardingEnabled = enabled)
        }
    }

    override val toolboxCustomization: ToolboxCustomizationController =
        object : ToolboxCustomizationController {
            override fun setActionEnabled(action: ToolboxAction, enabled: Boolean) {
                val updated = if (enabled) {
                    mutablePrefs.value.enabledToolboxActions + action
                } else {
                    mutablePrefs.value.enabledToolboxActions - action
                }
                mutablePrefs.value = mutablePrefs.value.copy(enabledToolboxActions = updated)
            }

            override fun resetToDefaults() {
                mutablePrefs.value = mutablePrefs.value.copy(
                    enabledToolboxActions = ToolboxAction.entries.toSet()
                )
            }
        }

    override val streamAndRecording: StreamAndRecordingSettingsController =
        object : StreamAndRecordingSettingsController {
            override fun setStreamCodecPreference(preference: StreamCodecPreference) {
                mutablePrefs.value = mutablePrefs.value.copy(streamCodecPreference = preference)
            }

            override fun setCustomBitrateMbps(bitrateMbps: Int?) {
                mutablePrefs.value = mutablePrefs.value.copy(customBitrateMbps = bitrateMbps)
            }

            override fun setStreamResolutionScale(scale: Float) {
                mutablePrefs.value = mutablePrefs.value.copy(streamResolutionScale = scale)
            }

            override fun setRecordingIncludeAudio(enabled: Boolean) {
                mutablePrefs.value = mutablePrefs.value.copy(recordingIncludeAudio = enabled)
            }

            override fun setRecordingSubfolder(subfolder: String) {
                mutablePrefs.value = mutablePrefs.value.copy(
                    recordingSubfolder = MediaStoreRecordingOutput.sanitizeSubfolder(subfolder)
                )
            }
        }

    override fun setAutoConnectEnabled(enabled: Boolean) {
        mutablePrefs.value = mutablePrefs.value.copy(autoConnectEnabled = enabled)
    }

    override fun setKeepOldPhoneAwake(enabled: Boolean) {
        mutablePrefs.value = mutablePrefs.value.copy(keepOldPhoneAwake = enabled)
    }

    override fun setQualityPreset(preset: StreamQualityPreset) {
        mutablePrefs.value = mutablePrefs.value.copy(
            qualityPreset = preset,
            customBitrateMbps = null,
            streamResolutionScale = preset.scale
        )
    }

    override fun setHudEnabled(enabled: Boolean) {
        mutablePrefs.value = mutablePrefs.value.copy(hudEnabled = enabled)
    }

    override fun setHudCorner(corner: HudCorner) {
        mutablePrefs.value = mutablePrefs.value.copy(hudCorner = corner)
    }

    override fun setHudShowFps(enabled: Boolean) {
        mutablePrefs.value = mutablePrefs.value.copy(hudShowFps = enabled)
    }

    override fun setHudShowLatency(enabled: Boolean) {
        mutablePrefs.value = mutablePrefs.value.copy(hudShowLatency = enabled)
    }

    override fun setHudShowBitrate(enabled: Boolean) {
        mutablePrefs.value = mutablePrefs.value.copy(hudShowBitrate = enabled)
    }

    override fun setHudBitrateUnit(unit: HudBitrateUnit) {
        mutablePrefs.value = mutablePrefs.value.copy(hudBitrateUnit = unit)
    }

    override fun setClipboardHostToViewerEnabled(enabled: Boolean) {
        mutablePrefs.value = mutablePrefs.value.copy(clipboardHostToViewerEnabled = enabled)
    }

    override suspend fun disconnectIfActive(deviceId: String) {
        disconnectedDeviceIds += deviceId
    }
}

class FakeViewerDiagnosticsGateway : ViewerDiagnosticsGateway {
    val mutableSnapshot = MutableStateFlow(ViewerDiagnosticsSnapshot())
    override val snapshot: StateFlow<ViewerDiagnosticsSnapshot> = mutableSnapshot

    val mutableRedactIp = MutableStateFlow(true)
    override val redactIpAddresses: StateFlow<Boolean> = mutableRedactIp

    var refreshCalls = 0
    val copiedReports = mutableListOf<String>()
    val sharedReports = mutableListOf<String>()

    override fun setRedactIpAddresses(redact: Boolean) {
        mutableRedactIp.value = redact
    }

    override fun refresh() {
        refreshCalls += 1
    }

    override fun copyReport(reportText: String) {
        copiedReports += reportText
    }

    override fun shareReport(reportText: String) {
        sharedReports += reportText
    }
}

class FakeViewerPairingGateway : ViewerPairingGateway {
    val mutableUsbState = MutableStateFlow<AdbUsbState>(AdbUsbState.Disconnected())
    override val usbState: StateFlow<AdbUsbState> = mutableUsbState

    var qrHandler: suspend ((AdbQrPayload) -> Unit) -> Device = { onQr ->
        val payload = AdbQrPayload("studio-test123456", "SecretPass12")
        onQr(payload)
        sampleDevice(id = "qr-dev-1")
    }
    var codeHandler: suspend (String, Int, String) -> Device = { host, port, _ ->
        sampleDevice(id = "code-dev-1", lastAddress = "$host:$port")
    }
    var usbHandler: suspend () -> Device = {
        sampleDevice(id = "usb-dev-1", method = LaunchMethod.ADB_USB, lastAddress = "USB123")
    }
    var permissionRequestedCount = 0

    override suspend fun pairWithQr(onQrPayload: (AdbQrPayload) -> Unit): Device =
        qrHandler(onQrPayload)

    override suspend fun pairWithCode(host: String, port: Int, code: String): Device =
        codeHandler(host, port, code)

    override suspend fun requestUsbPermission() {
        permissionRequestedCount += 1
    }

    override suspend fun connectUsb(): Device = usbHandler()
}

class FakeViewerPrepareGateway : ViewerPrepareGateway {
    var runner: suspend (String, (PrepareStepResult) -> Unit) -> PrepareReport = { _, onStep ->
        val results = PrepareStepId.entries.map { id ->
            val result = PrepareStepResult(id = id, status = PrepareStepStatus.Done)
            onStep(result)
            result
        }
        PrepareReport(results)
    }

    override suspend fun runPrepareChecks(
        deviceId: String,
        onStepComplete: (PrepareStepResult) -> Unit
    ): PrepareReport = runner(deviceId, onStepComplete)
}

fun sampleDevice(
    id: String = "pixel-4a",
    displayName: String = "Pixel 4a",
    model: String? = "Pixel 4a",
    lastAddress: String? = "192.168.1.42:5555",
    method: LaunchMethod = LaunchMethod.ADB_WIFI,
    lastSeen: Long = 1_733_280_000_000L,
    preparedItems: Set<String> = PrepareStepId.entries.map { it.storageKey }.toSet()
): Device = Device(
    id = id,
    displayName = displayName,
    model = model,
    lastAddress = lastAddress,
    method = method,
    lastSeen = lastSeen,
    preparedItems = preparedItems
)
