@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.ui.viewmodel.DeviceDetailsEvent
import com.mastersoft.velocast.ui.viewmodel.DeviceDetailsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DeviceDetailsViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun exposesMetadataActionsAndForgetNavigation() = runTest {
        val store = InMemoryDeviceStore()
        val gateway = FakeViewerSessionGateway()
        val threeDaysAgo = 1_000_000_000L
        val now = threeDaysAgo + 3 * 86_400_000L
        store.upsert(
            sampleDevice(
                id = "dev-1",
                displayName = "Pixel 4a",
                lastSeen = threeDaysAgo,
                preparedItems = setOf("stay_on_while_plugged_in")
            ).copy(hostAppVersion = "2.0.0")
        )

        val vm = DeviceDetailsViewModel(
            deviceId = "dev-1",
            deviceStore = store,
            sessionGateway = gateway,
            nowMs = { now }
        )
        val collectJob = launch { vm.uiState.collect {} }

        val state = vm.uiState.first { !it.isLoading }
        assertTrue(state.deviceFound)
        assertEquals(3, state.authAgeDays)
        assertEquals("2.0.0", state.hostAppVersion)
        assertEquals(4, state.unresolvedPrepareCount)
        assertEquals(DeviceStatus.NeedsAttention, state.status)

        vm.onWake()
        assertEquals(listOf("dev-1"), gateway.wokenDeviceIds)

        vm.onConnect()
        assertEquals(listOf("dev-1"), gateway.connectedDeviceIds)
        assertEquals(DeviceDetailsEvent.NavigateToConnecting("dev-1"), vm.events.first())

        vm.onOpenPrepareCheck()
        assertEquals(DeviceDetailsEvent.NavigateToPrepareCheck("dev-1"), vm.events.first())

        vm.onStartForget()
        assertTrue(vm.uiState.value.showForgetDialog)
        vm.onConfirmForget()
        assertNull(store.get("dev-1"))
        assertEquals(DeviceDetailsEvent.NavigateBackToDevices, vm.events.first())

        val missing = vm.uiState.first { !it.deviceFound }
        assertFalse(missing.deviceFound)
        collectJob.cancel()
    }
}
