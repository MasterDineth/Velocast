package com.mastersoft.velocast.host.ui

import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.BatterySnapshot
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.SettingReadResult
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeEvent
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StatusHomeViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `maps ready state plain language method battery and copy address event`() = runTest {
        val statusGateway = FakeHostStatusGateway(clock = { 999_000L })
        statusGateway.reader.configureAllReady()
        statusGateway.reader.batteryState = BatterySnapshot(levelPercent = 88, isCharging = true)
        statusGateway.serverStatusClient.nextState = ServerProcessState.Running(
            port = 27183,
            method = HostLaunchMethod.SHIZUKU,
            activeSession = true
        )
        statusGateway.repository.recordSessionConnected(999_000L)
        statusGateway.repository.recordPairingUpdated(
            hasPairedViewer = true,
            viewerName = "Google Pixel 9",
            pairedAtEpochMs = 888_000L
        )

        val vm = StatusHomeViewModel(statusGateway)

        val state = vm.uiState.value
        assertEquals(HostReadiness.READY, state.readiness)
        assertTrue(state.isStreaming)
        assertTrue(state.hasPairedViewer)
        assertEquals("Google Pixel 9", state.pairedViewerName)
        assertEquals(888_000L, state.pairedAtEpochMs)
        assertEquals("192.168.1.42", state.address)
        assertEquals(27183, state.port)
        assertEquals(R.string.status_method_background, state.methodLabelRes)
        assertEquals(88, state.batteryPercent)
        assertTrue(state.isCharging)
        assertEquals(999_000L, state.lastSessionEpochMs)
        assertTrue(state.startAfterRebootEnabled)
        assertTrue(state.keepAwakeWhileChargingEnabled)

        vm.copyAddress()
        assertEquals(StatusHomeEvent.CopyAddress("192.168.1.42"), vm.events.first())
    }

    @Test
    fun `needs attention lists regressed item and toggles update host status`() = runTest {
        val statusGateway = FakeHostStatusGateway()
        statusGateway.reader.configureAllReady()
        val vm = StatusHomeViewModel(statusGateway)
        assertEquals(HostReadiness.READY, vm.uiState.value.readiness)

        // Regress Wireless debugging
        statusGateway.reader.globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] =
            SettingReadResult.Found(0)
        vm.refresh()
        assertEquals(HostReadiness.NEEDS_ATTENTION, vm.uiState.value.readiness)
        assertEquals(
            listOf(ChecklistItemId.WIRELESS_DEBUGGING),
            vm.uiState.value.attentionItems.map { it.id }
        )

        // Fix regressed item directly via WRITE_SECURE_SETTINGS
        vm.fixAttentionItem(ChecklistItemId.WIRELESS_DEBUGGING)
        assertEquals(HostReadiness.READY, vm.uiState.value.readiness)
        assertTrue(vm.uiState.value.attentionItems.isEmpty())

        // Toggle Start after reboot & Keep awake while charging off
        vm.toggleStartAfterReboot(false)
        assertFalse(vm.uiState.value.startAfterRebootEnabled)

        vm.toggleKeepAwakeWhileCharging(false)
        assertFalse(vm.uiState.value.keepAwakeWhileChargingEnabled)
    }
}
