@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.viewmodel.DevicesEvent
import com.mastersoft.velocast.ui.viewmodel.DevicesViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class DevicesViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun mapsDeviceStatusesAndActiveErrorsFromStoreAndSessionState() = runTest {
        val store = InMemoryDeviceStore()
        val gateway = FakeViewerSessionGateway()
        val ready = sampleDevice(id = "dev-ready", displayName = "Pixel 4a")
        val needsPrepare = sampleDevice(
            id = "dev-prep",
            displayName = "Moto G",
            preparedItems = setOf("stay_on_while_plugged_in")
        )
        val offline = sampleDevice(
            id = "dev-off",
            displayName = "Galaxy S9",
            lastAddress = null,
            method = LaunchMethod.ADB_WIFI
        )
        store.upsert(ready)
        store.upsert(needsPrepare)
        store.upsert(offline)

        val vm = DevicesViewModel(store, gateway)
        val collectJob = launch { vm.uiState.collect {} }

        val initial = vm.uiState.first { !it.isLoading }
        assertEquals(DeviceStatus.Ready, initial.devices.first { it.id == "dev-ready" }.status)
        assertEquals(
            DeviceStatus.NeedsAttention,
            initial.devices.first { it.id == "dev-prep" }.status
        )
        assertEquals(DeviceStatus.Offline, initial.devices.first { it.id == "dev-off" }.status)

        gateway.mutableCoordinatorState.value = CoordinatorState.Active(
            device = ready,
            sessionState = SessionState.Failed(SessionError.WirelessOffAfterReboot()),
            launchSource = com.mastersoft.velocast.client.ConnectionLaunchSource.USER_SELECTION
        )
        val failed = vm.uiState.first { it.activeError != null }
        assertEquals(
            R.string.error_cause_wireless_off_after_reboot,
            failed.activeError?.causeMessageRes
        )
        assertEquals(DeviceStatus.Offline, failed.devices.first { it.id == "dev-ready" }.status)
        collectJob.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun renameForgetConnectAndErrorFixUpdateStoreAndEmitEvents() = runTest {
        val store = InMemoryDeviceStore()
        val gateway = FakeViewerSessionGateway()
        val device = sampleDevice(id = "dev-1", displayName = "Old Name")
        store.upsert(device)

        val vm = DevicesViewModel(store, gateway)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }

        vm.setRenameDevice("dev-1")
        assertNotNull(vm.uiState.value.renameDialogDevice)
        vm.onConfirmRename("dev-1", "Backup Pixel")
        assertEquals("Backup Pixel", store.get("dev-1")?.displayName)
        assertNull(vm.uiState.value.renameDialogDevice)

        vm.onConnect("dev-1")
        assertEquals(listOf("dev-1"), gateway.connectedDeviceIds)
        assertEquals(DevicesEvent.NavigateToConnecting("dev-1"), vm.events.first())

        vm.onErrorFix(ErrorFixAction.ConnectUsb)
        assertEquals(DevicesEvent.NavigateToUsbPairing, vm.events.first())

        vm.setForgetDevice("dev-1")
        assertNotNull(vm.uiState.value.forgetDialogDevice)
        vm.onConfirmForget("dev-1")
        assertNull(store.get("dev-1"))
    }
}
