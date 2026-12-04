@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.launcher.adb.AdbQrPayload
import com.mastersoft.velocast.launcher.adb.AdbUsbState
import com.mastersoft.velocast.launcher.adb.PrepareReport
import com.mastersoft.velocast.launcher.adb.PrepareStepId
import com.mastersoft.velocast.launcher.adb.PrepareStepResult
import com.mastersoft.velocast.launcher.adb.PrepareStepStatus
import com.mastersoft.velocast.ui.viewmodel.OnboardingGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerPairingGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerPrepareGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerSessionGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
