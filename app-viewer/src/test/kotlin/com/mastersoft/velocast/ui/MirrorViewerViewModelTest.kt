@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.ui.unit.IntOffset
import com.mastersoft.velocast.HudBitrateUnit
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.AudioPlaybackStatus
import com.mastersoft.velocast.client.ConnectionLaunchSource
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.client.RecordingResult
import com.mastersoft.velocast.client.RecordingState
import com.mastersoft.velocast.client.ServerEndpoint
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.SessionMetricsSnapshot
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.KeyCodes
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.protocol.VideoSize
import com.mastersoft.velocast.ui.screens.formatRecordingDuration
import com.mastersoft.velocast.ui.viewmodel.MirrorKeyboardAction
import com.mastersoft.velocast.ui.viewmodel.MirrorSessionAction
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerEvent
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerViewModel
import com.mastersoft.velocast.ui.viewmodel.ViewerMirrorGateway
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MirrorViewerViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    @Test
    fun `hud is off by default and toolbox actions dispatch expected commands`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            val secret = SessionSecrets.generate()
            val auth = HkdfAuthenticator(secret)
            val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)
            val videoSize = VideoSize(1080, 2400, DisplayGeometry(1080, 2400, 0))

            try {
                mirrorGateway.sessionGateway.mutableCoordinatorState.value =
                    CoordinatorState.Active(
                        device = device,
                        sessionState = SessionState.Streaming(
                            endpoint = endpoint,
                            negotiatedVersion = ProtocolV2.VERSION,
                            negotiatedFeatures = Features.SECURE_CHANNEL,
                            videoSize = videoSize,
                            isDisplayPowerOn = true
                        ),
                        launchSource = ConnectionLaunchSource.USER_SELECTION
                    )

                val vm = MirrorViewerViewModel(device.id, store, mirrorGateway)
                runCurrent()
                assertFalse(vm.uiState.value.hudVisible)

                vm.onToolboxOffsetChanged(IntOffset(24, -36))
                assertEquals(IntOffset(24, -36), vm.uiState.value.toolboxOffset)
                assertEquals(IntOffset(24, -36), mirrorGateway.toolboxOffset.value)

                vm.onToolboxAction(ToolboxAction.Back)
                vm.onToolboxAction(ToolboxAction.Home)
                vm.onToolboxAction(ToolboxAction.Recents)
                vm.onToolboxAction(ToolboxAction.Wake)
                vm.onToolboxAction(ToolboxAction.ScreenOff)
                assertEquals(
                    listOf(
                        DeviceAction.BACK,
                        DeviceAction.HOME,
                        DeviceAction.RECENTS,
                        DeviceAction.WAKE,
                        DeviceAction.DISPLAY_POWER_OFF
                    ),
                    mirrorGateway.sentActions
                )

                vm.onToolboxAction(ToolboxAction.Keyboard)
                assertTrue(vm.uiState.value.isKeyboardSheetOpen)

                vm.onToolboxAction(ToolboxAction.Screenshot)
                assertEquals(
                    MirrorViewerEvent.RequestScreenshotCapture(videoSize),
                    vm.events.first()
                )
            } finally {
                secret.fill(0)
                auth.close()
            }
        }

    @Test
    fun `keyboard sheet sends TEXT, ENTER, DEL, and clipboard paste`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway().apply {
                clipboardText = "Hello café 🌍"
            }
            val vm = MirrorViewerViewModel(device.id, store, mirrorGateway)
            runCurrent()

            vm.onKeyboardAction(MirrorKeyboardAction.DraftChanged("1234"))
            vm.onKeyboardAction(MirrorKeyboardAction.SendDraft)
            vm.onKeyboardAction(MirrorKeyboardAction.SendEnter)
            vm.onKeyboardAction(MirrorKeyboardAction.SendBackspace)
            vm.onKeyboardAction(MirrorKeyboardAction.PasteFromViewerClipboard)
            runCurrent()

            assertEquals("", vm.uiState.value.keyboardDraft)
            assertEquals(listOf("1234"), mirrorGateway.sentTexts)
            assertEquals(listOf(KeyCodes.ENTER, KeyCodes.DEL), mirrorGateway.sentKeyCodes)
            assertEquals(listOf("Hello café 🌍" to true), mirrorGateway.sentClipboard)
        }

    @Test
    fun `lifecycle stop pauses streaming and start resumes paused session`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            val secret = SessionSecrets.generate()
            val auth = HkdfAuthenticator(secret)
            val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)

            try {
                mirrorGateway.sessionGateway.mutableCoordinatorState.value =
                    CoordinatorState.Active(
                        device = device,
                        sessionState = SessionState.Streaming(
                            endpoint = endpoint,
                            negotiatedVersion = ProtocolV2.VERSION,
                            negotiatedFeatures = Features.SECURE_CHANNEL
                        ),
                        launchSource = ConnectionLaunchSource.USER_SELECTION
                    )
                val vm = MirrorViewerViewModel(device.id, store, mirrorGateway)
                runCurrent()

                vm.onHostLifecycleChanged(started = false)
                runCurrent()
                assertEquals(1, mirrorGateway.pauseCalls)

                mirrorGateway.sessionGateway.mutableCoordinatorState.value =
                    CoordinatorState.Active(
                        device = device,
                        sessionState = SessionState.Paused(
                            endpoint = endpoint,
                            negotiatedVersion = ProtocolV2.VERSION,
                            negotiatedFeatures = Features.SECURE_CHANNEL
                        ),
                        launchSource = ConnectionLaunchSource.USER_SELECTION
                    )
                runCurrent()
                assertTrue(vm.uiState.value.isPaused)

                vm.onHostLifecycleChanged(started = true)
                runCurrent()
                assertEquals(1, mirrorGateway.resumeCalls)
            } finally {
                secret.fill(0)
                auth.close()
            }
        }

    @Test
    fun `reconnecting state drives countdown and disconnect exits cleanly`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            val vm = MirrorViewerViewModel(device.id, store, mirrorGateway)
            runCurrent()

            mirrorGateway.sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Reconnecting(
                    attempt = 2,
                    nextRetryDelayMs = 4_000L,
                    elapsedMs = 1_000L,
                    maxDurationMs = 600_000L,
                    lastError = SessionError.LinkLost()
                ),
                launchSource = ConnectionLaunchSource.USER_SELECTION
            )
            runCurrent()
            assertTrue(vm.uiState.value.isReconnecting)
            assertEquals(2, vm.uiState.value.reconnectAttempt)
            assertEquals(4, vm.uiState.value.reconnectCountdownSec)

            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(3, vm.uiState.value.reconnectCountdownSec)

            vm.onSessionAction(MirrorSessionAction.Disconnect)
            runCurrent()
            assertEquals(1, mirrorGateway.sessionGateway.disconnectCalls)
            assertEquals(MirrorViewerEvent.ReturnToDevices, vm.events.first())
        }

    @Test
    fun `hidden hud zeroes metric fields until hudEnabled becomes true`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            val secret = SessionSecrets.generate()
            val auth = HkdfAuthenticator(secret)
            val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)

            try {
                mirrorGateway.sessionGateway.mutableCoordinatorState.value =
                    CoordinatorState.Active(
                        device = device,
                        sessionState = SessionState.Streaming(
                            endpoint = endpoint,
                            negotiatedVersion = ProtocolV2.VERSION,
                            negotiatedFeatures = Features.SECURE_CHANNEL
                        ),
                        launchSource = ConnectionLaunchSource.USER_SELECTION
                    )
                val vm = MirrorViewerViewModel(device.id, store, mirrorGateway)
                runCurrent()

                mirrorGateway.mutableMetricsState.value =
                    SessionMetricsSnapshot(
                        latestRttUs = 12_000L,
                        fps = 60.0f,
                        throughputMbps = 8.4f
                    )
                runCurrent()
                assertFalse(vm.uiState.value.hudVisible)
                assertEquals(0, vm.uiState.value.hudLatencyMs)
                assertEquals(0f, vm.uiState.value.hudBitrateMbps, 0.001f)
                assertEquals(0, vm.uiState.value.hudFps)

                mirrorGateway.mutableHudEnabled.value = true
                runCurrent()
                assertTrue(vm.uiState.value.hudVisible)
                assertEquals(12, vm.uiState.value.hudLatencyMs)
                assertEquals(8.4f, vm.uiState.value.hudBitrateMbps, 0.001f)
                assertEquals(60, vm.uiState.value.hudFps)
            } finally {
                secret.fill(0)
                auth.close()
            }
        }

    @Test
    fun `disconnect still emits ReturnToDevices when gateway disconnect throws`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val delegate = FakeViewerMirrorGateway()
            val failingGateway = object : ViewerMirrorGateway by delegate {
                override suspend fun disconnect(): Unit =
                    throw java.io.IOException("teardown failed")
            }
            val vm = MirrorViewerViewModel(device.id, store, failingGateway)
            runCurrent()

            vm.onSessionAction(MirrorSessionAction.Disconnect)
            runCurrent()
            assertEquals(MirrorViewerEvent.ReturnToDevices, vm.events.first())
        }

    @Test
    fun `hud metrics refresh at most once per second and reflect item and unit prefs`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway().apply {
                mutableHudEnabled.value = true
                mutableHudShowFps.value = false
                mutableHudBitrateUnit.value = HudBitrateUnit.MB_PER_SEC
            }
            val secret = SessionSecrets.generate()
            val auth = HkdfAuthenticator(secret)
            val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)
            var now = 1_000L

            try {
                mirrorGateway.sessionGateway.mutableCoordinatorState.value =
                    CoordinatorState.Active(
                        device = device,
                        sessionState = SessionState.Streaming(
                            endpoint = endpoint,
                            negotiatedVersion = ProtocolV2.VERSION,
                            negotiatedFeatures = Features.SECURE_CHANNEL
                        ),
                        launchSource = ConnectionLaunchSource.USER_SELECTION
                    )
                mirrorGateway.mutableMetricsState.value = SessionMetricsSnapshot(
                    fps = 60f,
                    throughputMbps = 8.0f,
                    latestRttUs = 20_000L
                )

                val vm = MirrorViewerViewModel(device.id, store, mirrorGateway, nowMs = { now })
                runCurrent()
                assertEquals(60, vm.uiState.value.hudFps)
                assertEquals(8.0f, vm.uiState.value.hudBitrateMbps, 0.01f)
                assertEquals(20, vm.uiState.value.hudLatencyMs)
                assertFalse(vm.uiState.value.hudShowFps)
                assertEquals(HudBitrateUnit.MB_PER_SEC, vm.uiState.value.hudBitrateUnit)

                // Within 1,000 ms window, metrics stay steady.
                now = 1_500L
                mirrorGateway.mutableMetricsState.value = SessionMetricsSnapshot(
                    fps = 30f,
                    throughputMbps = 4.0f,
                    latestRttUs = 50_000L
                )
                runCurrent()
                assertEquals(60, vm.uiState.value.hudFps)
                assertEquals(8.0f, vm.uiState.value.hudBitrateMbps, 0.01f)
                assertEquals(20, vm.uiState.value.hudLatencyMs)

                // After 1,000 ms elapsed, metrics update.
                now = 2_000L
                mirrorGateway.mutableMetricsState.value = SessionMetricsSnapshot(
                    fps = 58f,
                    throughputMbps = 12.0f,
                    latestRttUs = 15_000L
                )
                runCurrent()
                assertEquals(58, vm.uiState.value.hudFps)
                assertEquals(12.0f, vm.uiState.value.hudBitrateMbps, 0.01f)
                assertEquals(15, vm.uiState.value.hudLatencyMs)
            } finally {
                secret.fill(0)
                auth.close()
            }
        }

    @Test
    fun `toolbox AudioMute toggles mute state and reflects streaming audio availability`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            val secret = SessionSecrets.generate()
            val auth = HkdfAuthenticator(secret)
            val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)

            try {
                mirrorGateway.sessionGateway.mutableCoordinatorState.value =
                    CoordinatorState.Active(
                        device = device,
                        sessionState = SessionState.Streaming(
                            endpoint = endpoint,
                            negotiatedVersion = ProtocolV2.VERSION,
                            negotiatedFeatures = Features.SECURE_CHANNEL or Features.AUDIO_OPUS,
                            audioStatus = AudioPlaybackStatus.Playing,
                            isAudioMuted = false
                        ),
                        launchSource = ConnectionLaunchSource.USER_SELECTION
                    )
                val vm = MirrorViewerViewModel(device.id, store, mirrorGateway)
                runCurrent()

                assertTrue(vm.uiState.value.isAudioAvailable)
                assertFalse(vm.uiState.value.isAudioMuted)

                vm.onToolboxAction(ToolboxAction.AudioMute)
                runCurrent()
                assertEquals(1, mirrorGateway.audioMuteToggleCount)
                assertTrue(vm.uiState.value.isAudioMuted)

                vm.onToolboxAction(ToolboxAction.AudioMute)
                runCurrent()
                assertEquals(2, mirrorGateway.audioMuteToggleCount)
                assertFalse(vm.uiState.value.isAudioMuted)
            } finally {
                secret.fill(0)
                auth.close()
            }
        }

    @Test
    fun `toolbox VolumeUp and VolumeDown send host key codes even when audio forwarding is off`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            val secret = SessionSecrets.generate()
            val auth = HkdfAuthenticator(secret)
            val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)

            try {
                mirrorGateway.sessionGateway.mutableCoordinatorState.value =
                    CoordinatorState.Active(
                        device = device,
                        sessionState = SessionState.Streaming(
                            endpoint = endpoint,
                            negotiatedVersion = ProtocolV2.VERSION,
                            negotiatedFeatures = Features.SECURE_CHANNEL,
                            audioStatus = AudioPlaybackStatus.Disabled
                        ),
                        launchSource = ConnectionLaunchSource.USER_SELECTION
                    )
                val vm = MirrorViewerViewModel(device.id, store, mirrorGateway)
                runCurrent()

                assertFalse(vm.uiState.value.isAudioAvailable)
                assertTrue(ToolboxAction.VolumeUp in vm.uiState.value.visibleToolboxActions)
                assertTrue(ToolboxAction.VolumeDown in vm.uiState.value.visibleToolboxActions)
                assertFalse(ToolboxAction.AudioMute in vm.uiState.value.visibleToolboxActions)

                vm.onToolboxAction(ToolboxAction.VolumeUp)
                vm.onToolboxAction(ToolboxAction.VolumeDown)
                assertEquals(
                    listOf(KeyCodes.VOLUME_UP, KeyCodes.VOLUME_DOWN),
                    mirrorGateway.sentKeyCodes
                )
            } finally {
                secret.fill(0)
                auth.close()
            }
        }

    @Test
    fun `toolbox reacts to customized enabled actions and gates AudioMute on audio availability`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            val secret = SessionSecrets.generate()
            val auth = HkdfAuthenticator(secret)
            val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)

            try {
                val vm = MirrorViewerViewModel(device.id, store, mirrorGateway)
                runCurrent()

                val customized = setOf(
                    ToolboxAction.Back,
                    ToolboxAction.Home,
                    ToolboxAction.VolumeUp,
                    ToolboxAction.VolumeDown,
                    ToolboxAction.AudioMute
                )
                mirrorGateway.mutableEnabledToolboxActions.value = customized
                runCurrent()

                assertEquals(customized, vm.uiState.value.enabledToolboxActions)
                assertEquals(
                    customized - ToolboxAction.AudioMute,
                    vm.uiState.value.visibleToolboxActions
                )

                mirrorGateway.sessionGateway.mutableCoordinatorState.value =
                    CoordinatorState.Active(
                        device = device,
                        sessionState = SessionState.Streaming(
                            endpoint = endpoint,
                            negotiatedVersion = ProtocolV2.VERSION,
                            negotiatedFeatures = Features.SECURE_CHANNEL or Features.AUDIO_OPUS,
                            audioStatus = AudioPlaybackStatus.Playing
                        ),
                        launchSource = ConnectionLaunchSource.USER_SELECTION
                    )
                runCurrent()
                assertEquals(customized, vm.uiState.value.visibleToolboxActions)

                mirrorGateway.mutableEnabledToolboxActions.value =
                    customized - ToolboxAction.AudioMute
                runCurrent()
                assertFalse(ToolboxAction.AudioMute in vm.uiState.value.visibleToolboxActions)
            } finally {
                secret.fill(0)
                auth.close()
            }
        }

    @Test
    fun `toolbox Record toggles recording and ticks live timer`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            val fakeMonoMs = 1_000L
            val vm = MirrorViewerViewModel(
                deviceId = device.id,
                deviceStore = store,
                mirrorGateway = mirrorGateway,
                monotonicNowMs = { fakeMonoMs }
            )
            runCurrent()

            assertFalse(vm.uiState.value.isRecordingActive)

            vm.onToolboxAction(ToolboxAction.Record)
            assertEquals(1, mirrorGateway.startRecordingCalls)
            assertFalse(vm.uiState.value.isToolboxExpanded)

            mirrorGateway.mutableRecordingState.value = RecordingState.Starting
            runCurrent()
            assertTrue(vm.uiState.value.isRecordingActive)
            assertEquals(0L, vm.uiState.value.recordingElapsedMs)

            mirrorGateway.mutableRecordingState.value = RecordingState.Recording(
                startedAtMs = fakeMonoMs,
                includesAudio = true
            )
            runCurrent()
            advanceTimeBy(3_000L)
            runCurrent()
            assertEquals(3_000L, vm.uiState.value.recordingElapsedMs)

            vm.onSessionAction(MirrorSessionAction.StopRecording)
            vm.onToolboxAction(ToolboxAction.Record)
            assertEquals(2, mirrorGateway.stopRecordingCalls)

            mirrorGateway.mutableRecordingState.value = RecordingState.Idle
            runCurrent()
            assertFalse(vm.uiState.value.isRecordingActive)
            assertEquals(0L, vm.uiState.value.recordingElapsedMs)
        }

    @Test
    fun `recording timer starts at 00_00 even when clock origins differ by hours`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            // Simulate elapsedRealtime vs nanoTime differing by 39h 46m 42s (143_202_000 ms).
            val recorderNanoOriginMs = 1_000L
            var viewModelClockMs = 143_203_000L
            val vm = MirrorViewerViewModel(
                deviceId = device.id,
                deviceStore = store,
                mirrorGateway = mirrorGateway,
                monotonicNowMs = { viewModelClockMs }
            )
            runCurrent()

            mirrorGateway.mutableRecordingState.value = RecordingState.Recording(
                startedAtMs = recorderNanoOriginMs,
                includesAudio = true
            )
            runCurrent()

            assertEquals(0L, vm.uiState.value.recordingElapsedMs)
            assertEquals("00:00", formatRecordingDuration(vm.uiState.value.recordingElapsedMs))

            viewModelClockMs += 1_000L
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(1_000L, vm.uiState.value.recordingElapsedMs)
            assertEquals("00:01", formatRecordingDuration(vm.uiState.value.recordingElapsedMs))

            viewModelClockMs += 1_000L
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(2_000L, vm.uiState.value.recordingElapsedMs)
            assertEquals("00:02", formatRecordingDuration(vm.uiState.value.recordingElapsedMs))

            mirrorGateway.mutableRecordingState.value = RecordingState.Idle
            runCurrent()
            assertEquals(0L, vm.uiState.value.recordingElapsedMs)
        }

    @Test
    fun `recording results and unavailable start emit saved and error events`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val mirrorGateway = FakeViewerMirrorGateway()
            val vm = MirrorViewerViewModel(device.id, store, mirrorGateway)
            runCurrent()

            mirrorGateway.mutableRecordingResults.tryEmit(
                RecordingResult.Saved(
                    displayName = "VeloCast_20261218_120000.mp4",
                    uriString = "content://media/external/video/media/99",
                    durationMs = 3_000L,
                    includesAudio = true
                )
            )
            runCurrent()
            assertEquals(
                MirrorViewerEvent.ShowRecordingSaved(
                    displayName = "VeloCast_20261218_120000.mp4",
                    uriString = "content://media/external/video/media/99"
                ),
                vm.events.first()
            )

            mirrorGateway.mutableRecordingResults.tryEmit(RecordingResult.Failed("Storage full"))
            runCurrent()
            assertEquals(
                MirrorViewerEvent.ShowMessage(R.string.viewer_recording_failed, "Storage full"),
                vm.events.first()
            )

            mirrorGateway.startRecordingReturnValue = false
            vm.onToolboxAction(ToolboxAction.Record)
            assertEquals(
                MirrorViewerEvent.ShowMessage(R.string.viewer_recording_unavailable),
                vm.events.first()
            )
        }
}
