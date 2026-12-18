@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.ConnectionLaunchSource
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.ServerEndpoint
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.designsystem.components.StepState
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.viewmodel.ConnectingEvent
import com.mastersoft.velocast.ui.viewmodel.ConnectingViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectingViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    @Test
    fun `progress steps advance with session state and emit viewer navigation when streaming`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1", displayName = "Pixel 4a")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val sessionGateway = FakeViewerSessionGateway()
            val secret = SessionSecrets.generate()
            val auth = HkdfAuthenticator(secret)
            val endpoint = ServerEndpoint("192.168.1.42", ProtocolV2.DEFAULT_PORT, auth)

            try {
                val vm = ConnectingViewModel(device.id, store, sessionGateway)
                runCurrent()
                assertEquals(StepState.Current, vm.uiState.value.steps[0].state)

                sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                    device = device,
                    sessionState = SessionState.Handshaking(endpoint, attempt = 1),
                    launchSource = ConnectionLaunchSource.USER_SELECTION
                )
                runCurrent()
                assertEquals(StepState.Done, vm.uiState.value.steps[0].state)
                assertEquals(StepState.Current, vm.uiState.value.steps[1].state)

                sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                    device = device,
                    sessionState = SessionState.StartingServer(device.id),
                    launchSource = ConnectionLaunchSource.USER_SELECTION
                )
                runCurrent()
                assertEquals(StepState.Done, vm.uiState.value.steps[1].state)
                assertEquals(StepState.Current, vm.uiState.value.steps[2].state)

                sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                    device = device,
                    sessionState = SessionState.Streaming(
                        endpoint = endpoint,
                        negotiatedVersion = ProtocolV2.VERSION,
                        negotiatedFeatures = Features.SECURE_CHANNEL,
                        isScreenOff = false
                    ),
                    launchSource = ConnectionLaunchSource.USER_SELECTION
                )
                runCurrent()

                assertTrue(vm.uiState.value.steps.all { it.state == StepState.Done })
                assertEquals(ConnectingEvent.NavigateToViewer("dev-1"), vm.events.first())
            } finally {
                secret.fill(0)
                auth.close()
            }
        }

    @Test
    fun `20 second timeout surfaces specific ErrorPanel matching stalled stage`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(
                id = "dev-usb",
                displayName = "USB Phone",
                method = LaunchMethod.ADB_USB
            )
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val sessionGateway = FakeViewerSessionGateway()
            val vm = ConnectingViewModel(device.id, store, sessionGateway)
            runCurrent()
            assertNull(vm.uiState.value.activeError)

            advanceTimeBy(ConnectingViewModel.DEFAULT_TIMEOUT_MS)
            runCurrent()

            assertTrue(vm.uiState.value.isTimedOut)
            val error = vm.uiState.value.activeError
            assertNotNull(error)
            assertEquals(R.string.error_cause_debugging_off, error?.causeMessageRes)
        }

    @Test
    fun `retry action on DebuggingOff failure clears error and triggers immediate reconnect`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1", displayName = "Pixel 4a")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val sessionGateway = FakeViewerSessionGateway()
            val vm = ConnectingViewModel(device.id, store, sessionGateway)
            runCurrent()

            sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Failed(SessionError.DebuggingOff("port rotated")),
                launchSource = ConnectionLaunchSource.USER_SELECTION
            )
            runCurrent()
            assertEquals(ErrorFixAction.Retry, vm.uiState.value.activeError?.companionAction)

            vm.onErrorFix(ErrorFixAction.Retry)
            runCurrent()

            assertNull(vm.uiState.value.activeError)
            assertEquals(listOf("dev-1"), sessionGateway.connectedDeviceIds)
        }

    @Test
    fun `cancel disconnects active session and returns to devices`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-1")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val sessionGateway = FakeViewerSessionGateway()
            val vm = ConnectingViewModel(device.id, store, sessionGateway)
            runCurrent()

            vm.onCancel()
            runCurrent()

            assertEquals(1, sessionGateway.disconnectCalls)
            assertEquals(ConnectingEvent.ReturnToDevices, vm.events.first())
        }

    @Test
    fun `access revoked shows repair and remove without auto-delete and remove deletes device`() =
        runTest(mainDispatcherRule.dispatcher) {
            val device = sampleDevice(id = "dev-revoked", displayName = "Pixel 4a")
            val store = InMemoryDeviceStore().apply { upsert(device) }
            val sessionGateway = FakeViewerSessionGateway()
            val vm = ConnectingViewModel(device.id, store, sessionGateway)
            runCurrent()

            sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Failed(SessionError.AccessRevoked("revoked")),
                launchSource = ConnectionLaunchSource.USER_SELECTION
            )
            runCurrent()

            val error = vm.uiState.value.activeError
            assertNotNull(error)
            assertEquals(R.string.error_cause_access_revoked, error?.causeMessageRes)
            assertEquals(ErrorFixAction.OpenAddDevice, error?.fixAction)
            assertEquals(ErrorFixAction.RemoveDevice, error?.companionAction)
            assertNotNull(
                "Device must never be auto-deleted on revocation",
                store.get("dev-revoked")
            )

            vm.onErrorFix(ErrorFixAction.RemoveDevice)
            runCurrent()

            assertEquals(1, sessionGateway.disconnectCalls)
            assertNull(store.get("dev-revoked"))
            assertEquals(ConnectingEvent.DeviceRemoved, vm.events.first())
        }
}
