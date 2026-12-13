package com.mastersoft.velocast.host.ui

import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperEvent
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperViewModel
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
class PairingHelperViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `opens pairing window and advances reactively when pairing completes`() = runTest {
        val statusGateway = FakeHostStatusGateway()
        statusGateway.reader.configureAllReady()
        statusGateway.refresh()
        val pairingGateway = FakeHostPairingGateway()
        val prefsGateway = FakeHostPrefsGateway()

        val vm = PairingHelperViewModel(
            pairingGateway = pairingGateway,
            statusGateway = statusGateway,
            prefsGateway = prefsGateway,
            clock = { 123_456L }
        )

        assertEquals(1, pairingGateway.openCalls)
        assertTrue(vm.uiState.value.isWindowOpen)
        assertEquals(1, vm.uiState.value.currentStep)
        assertFalse(vm.uiState.value.isPaired)

        vm.openWirelessDebugging()
        assertEquals(2, vm.uiState.value.currentStep)
        assertTrue(vm.events.first() is PairingHelperEvent.LaunchWirelessDebuggingIntent)

        prefsGateway.pairedViewerName = "Pixel 8 Pro"
        statusGateway.repository.recordPairingUpdated(
            hasPairedViewer = true,
            viewerName = "Pixel 8 Pro",
            pairedAtEpochMs = 123_456L
        )
        pairingGateway.simulatePairingComplete()

        assertTrue(vm.uiState.value.isPaired)
        assertFalse(vm.uiState.value.isWindowOpen)
        assertEquals(3, vm.uiState.value.currentStep)
        assertEquals("Pixel 8 Pro", vm.uiState.value.pairedViewerName)
        assertEquals(123_456L, prefsGateway.pairedAtEpochMs)
        assertEquals(PairingHelperEvent.PairingCompleted, vm.events.first())
    }

    @Test
    fun `wifi disconnected shows warning and missing intent emits SettingsUnavailable`() = runTest {
        val statusGateway = FakeHostStatusGateway()
        statusGateway.reader.wifiConnected = false
        statusGateway.refresh()
        val pairingGateway = FakeHostPairingGateway(wirelessIntent = null)
        val vm = PairingHelperViewModel(
            pairingGateway = pairingGateway,
            statusGateway = statusGateway,
            prefsGateway = FakeHostPrefsGateway()
        )

        assertFalse(vm.uiState.value.hasWifi)
        assertEquals(
            ItemState.NeedsAction,
            statusGateway.status.value.checklistStates[ChecklistItemId.WIFI_CONNECTED]
        )

        vm.openWirelessDebugging()
        assertEquals(PairingHelperEvent.SettingsUnavailable, vm.events.first())
    }
}
