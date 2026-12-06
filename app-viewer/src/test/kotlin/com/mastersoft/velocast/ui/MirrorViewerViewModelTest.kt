@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.ui.unit.IntOffset
import com.mastersoft.velocast.client.ConnectionLaunchSource
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.client.ServerEndpoint
import com.mastersoft.velocast.client.SessionError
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
import com.mastersoft.velocast.ui.viewmodel.MirrorKeyboardAction
import com.mastersoft.velocast.ui.viewmodel.MirrorSessionAction
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerEvent
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerViewModel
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
                    com.mastersoft.velocast.client.SessionMetricsSnapshot(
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
}
