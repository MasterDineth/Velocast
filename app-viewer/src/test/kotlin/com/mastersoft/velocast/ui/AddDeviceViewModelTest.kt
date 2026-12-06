@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.DiagnosticsExporter
import com.mastersoft.velocast.R
import com.mastersoft.velocast.ViewerDiagnosticsTracker
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.AdbUsbAuthStage
import com.mastersoft.velocast.launcher.adb.AdbUsbDeviceDescriptor
import com.mastersoft.velocast.launcher.adb.AdbUsbState
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.AddDeviceEvent
import com.mastersoft.velocast.ui.viewmodel.AddDeviceViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddDeviceViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun codePairingValidatesHostPortAndSixDigitCodeBeforePairing() = runTest {
        val gateway = FakeViewerPairingGateway()
        val vm = AddDeviceViewModel(gateway, initialOption = PairingOption.CODE)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }

        vm.onHostChanged("")
        vm.onPortChanged("99999")
        vm.onCodeChanged("123")
        vm.pairWithCode()

        assertEquals(R.string.add_device_error_host_required, vm.uiState.value.hostErrorRes)
        assertEquals(R.string.add_device_error_port_invalid, vm.uiState.value.portErrorRes)
        assertEquals(R.string.add_device_error_code_invalid, vm.uiState.value.codeErrorRes)

        vm.onHostChanged("192.168.1.42")
        vm.onPortChanged("37123")
        vm.onCodeChanged("482910")
        vm.pairWithCode()

        assertEquals(AddDeviceEvent.NavigateToPrepareCheck("code-dev-1"), vm.events.first())
    }

    @Test
    fun qrPairingPublishesPayloadAndMapsWrongCodeErrors() = runTest {
        val gateway = FakeViewerPairingGateway()
        val vm = AddDeviceViewModel(gateway, initialOption = PairingOption.QR)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }

        vm.startQrPairing()
        assertEquals(AddDeviceEvent.NavigateToPrepareCheck("qr-dev-1"), vm.events.first())
        assertTrue(vm.uiState.value.qrPayloadText?.startsWith("WIFI:T:ADB;") == true)

        gateway.codeHandler = { _, _, _ ->
            throw AdbClientException(AdbFailure.WrongPairingCode("mismatch"))
        }
        vm.selectOption(PairingOption.CODE)
        vm.onHostChanged("192.168.1.42")
        vm.onPortChanged("37123")
        vm.onCodeChanged("000000")
        vm.pairWithCode()

        assertNotNull(vm.uiState.value.error)
        assertEquals(
            R.string.error_cause_wrong_pairing_code,
            vm.uiState.value.error?.causeMessageRes
        )
        assertNull(vm.uiState.value.hostErrorRes)
    }

    @Test
    fun usbStatePropagatesAndUsbConnectNavigatesToPrepareCheck() = runTest {
        val gateway = FakeViewerPairingGateway()
        val vm = AddDeviceViewModel(gateway, initialOption = PairingOption.USB)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }

        val descriptor = AdbUsbDeviceDescriptor(
            deviceName = "/dev/bus/usb/001/002",
            deviceId = 2,
            vendorId = 0x18D1,
            productId = 0x4EE7,
            productName = "Pixel 4a"
        )
        gateway.mutableUsbState.value = AdbUsbState.Authorising(
            device = descriptor,
            stage = AdbUsbAuthStage.DEVICE_ADB_APPROVAL
        )
        val authorising = vm.uiState.first { it.usbState is AdbUsbState.Authorising }
        assertEquals(
            AdbUsbAuthStage.DEVICE_ADB_APPROVAL,
            (authorising.usbState as AdbUsbState.Authorising).stage
        )

        vm.requestUsbPermission()
        assertEquals(1, gateway.permissionRequestedCount)

        vm.connectUsb()
        assertEquals(AddDeviceEvent.NavigateToPrepareCheck("usb-dev-1"), vm.events.first())
    }

    @Test
    fun pairingFailuresAreRecordedInDiagnosticsTrackerAndFormattedReport() = runTest {
        val gateway = FakeViewerPairingGateway()
        val tracker = ViewerDiagnosticsTracker(
            scope = backgroundScope,
            activeSessionProvider = { null },
            nowWallMs = { 1_700_000_000_000L }
        )
        val vm = AddDeviceViewModel(
            pairingGateway = gateway,
            initialOption = PairingOption.CODE,
            recordDiagnosticEvent = tracker::recordEvent
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }

        gateway.qrHandler = { onQr ->
            onQr(com.mastersoft.velocast.launcher.adb.AdbQrPayload("studio-test123456", "QrPass99"))
            throw AdbClientException(AdbFailure.WrongPairingCode("QR pairing failed"))
        }
        vm.startQrPairing()

        gateway.codeHandler = { _, _, _ ->
            throw AdbClientException(
                AdbFailure.WrongPairingCode(
                    "PeerInfo decrypt failed for 192.168.1.42 pairing_secret=topsecret99"
                )
            )
        }
        vm.selectOption(PairingOption.CODE)
        vm.onHostChanged("192.168.1.42")
        vm.onPortChanged("37123")
        vm.onCodeChanged("482910")
        vm.pairWithCode()

        gateway.usbHandler = {
            throw AdbClientException(
                AdbFailure.TransportError("USB ADB handshake failed on /dev/bus/usb/001/002")
            )
        }
        vm.selectOption(PairingOption.USB)
        vm.connectUsb()

        val snapshot = tracker.snapshot.value
        val report = DiagnosticsExporter.formatReport(
            snapshot = snapshot,
            entries = snapshot.timeline,
            redactIpAddresses = true
        )

        assertNotNull(snapshot.lastError)
        assertTrue(snapshot.timeline.size >= 7)
        assertFalse(report.contains("Last error: None"))
        assertFalse(report.contains("Timeline (0 entries)"))
        assertTrue(report.contains("[PAIRING]"))
        assertTrue(report.contains("QR pairing failed"))
        assertTrue(report.contains("6-digit code pairing"))
        assertTrue(report.contains("USB OTG ADB connection failed"))
        assertFalse(report.contains("QrPass99"))
        assertFalse(report.contains("482910"))
        assertFalse(report.contains("topsecret99"))
        assertFalse(report.contains("192.168.1.42"))
    }
}
