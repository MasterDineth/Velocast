package com.mastersoft.velocast.ui.viewmodel

import com.mastersoft.velocast.MirrorPreferences
import com.mastersoft.velocast.client.ConnectionCoordinator
import com.mastersoft.velocast.client.ConnectionLaunchSource
import com.mastersoft.velocast.client.ControlCommand
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.launcher.adb.AdbClient
import com.mastersoft.velocast.launcher.adb.AdbConnectedDevice
import com.mastersoft.velocast.launcher.adb.AdbQrPayload
import com.mastersoft.velocast.launcher.adb.AdbUsbState
import com.mastersoft.velocast.launcher.adb.PrepareReport
import com.mastersoft.velocast.launcher.adb.PrepareRunner
import com.mastersoft.velocast.launcher.adb.PrepareStepResult
import com.mastersoft.velocast.protocol.DeviceAction
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Narrow onboarding persistence/permission dependency for [OnboardingViewModel]. */
interface OnboardingGateway {
    fun markOnboardingCompleted()
    fun requestNotificationPermission()
}

/** Narrow connection & preferences gateway for [DevicesViewModel] and [DeviceDetailsViewModel]. */
interface ViewerSessionGateway {
    val coordinatorState: StateFlow<CoordinatorState>
    val autoConnectEnabled: StateFlow<Boolean>
    fun connectDevice(deviceId: String)
    fun retryNow()
    suspend fun disconnect()
    suspend fun wakeDevice(deviceId: String)
    fun setAutoConnectEnabled(enabled: Boolean)
    fun copyDiagnostics(): String
}

/** Narrow pairing gateway for [AddDeviceViewModel]. */
interface ViewerPairingGateway {
    val usbState: StateFlow<AdbUsbState>
    suspend fun pairWithQr(onQrPayload: (AdbQrPayload) -> Unit): Device
    suspend fun pairWithCode(host: String, port: Int, code: String): Device
    suspend fun requestUsbPermission()
    suspend fun connectUsb(): Device
}

/** Narrow prepare automation gateway for [PrepareCheckViewModel]. */
interface ViewerPrepareGateway {
    suspend fun runPrepareChecks(
        deviceId: String,
        onStepComplete: (PrepareStepResult) -> Unit
    ): PrepareReport
}

/** Production implementation of [OnboardingGateway]. */
class PreferencesOnboardingGateway(
    private val prefs: MirrorPreferences,
    private val notificationRequester: () -> Unit = {}
) : OnboardingGateway {
    override fun markOnboardingCompleted() {
        prefs.onboardingCompleted = true
    }

    override fun requestNotificationPermission() {
        notificationRequester()
    }
}

/** Production implementation of [ViewerSessionGateway] backed by [ConnectionCoordinator]. */
class CoordinatorViewerSessionGateway(
    private val coordinator: ConnectionCoordinator,
    private val prefs: MirrorPreferences,
    private val diagnosticsCopier: () -> String = { "" }
) : ViewerSessionGateway {
    private val autoConnectFlow = MutableStateFlow(prefs.autoConnectEnabled)

    override val coordinatorState: StateFlow<CoordinatorState>
        get() = coordinator.state

    override val autoConnectEnabled: StateFlow<Boolean> = autoConnectFlow.asStateFlow()

    override fun connectDevice(deviceId: String) {
        coordinator.connectDevice(deviceId, ConnectionLaunchSource.USER_SELECTION)
    }

    override fun retryNow() {
        coordinator.retryNow()
    }

    override suspend fun disconnect() {
        coordinator.disconnect()
    }

    override suspend fun wakeDevice(deviceId: String) {
        val active = coordinator.state.value as? CoordinatorState.Active
        if (active != null && active.device.id == deviceId &&
            active.sessionState is SessionState.Streaming
        ) {
            coordinator.activeEngine?.let { engine ->
                engine.sendControl(ControlCommand.Action(DeviceAction.WAKE))
            }
        } else {
            coordinator.connectDevice(deviceId, ConnectionLaunchSource.USER_SELECTION)
        }
    }

    override fun setAutoConnectEnabled(enabled: Boolean) {
        prefs.autoConnectEnabled = enabled
        autoConnectFlow.value = enabled
    }

    override fun copyDiagnostics(): String = diagnosticsCopier()
}

/** Production implementation of [ViewerPairingGateway] backed by [AdbClient] and [DeviceStore]. */
class AdbViewerPairingGateway(
    private val adbClient: AdbClient,
    private val deviceStore: DeviceStore,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) : ViewerPairingGateway {
    override val usbState: StateFlow<AdbUsbState>
        get() = adbClient.usbState

    override suspend fun pairWithQr(onQrPayload: (AdbQrPayload) -> Unit): Device {
        val paired = adbClient.pairWithQr(onQrPayload = onQrPayload)
        adbClient.recordKnownPairedHost(paired.host)
        val connected = runCatching { adbClient.connect(host = paired.host) }.getOrNull()
        return savePairedDevice(
            fallbackId = paired.peerGuid ?: "wifi_${paired.host}",
            host = connected?.host ?: paired.host,
            port = connected?.port ?: paired.port,
            connected = connected,
            method = LaunchMethod.ADB_WIFI
        )
    }

    override suspend fun pairWithCode(host: String, port: Int, code: String): Device {
        val paired = adbClient.pair(host = host, port = port, code = code)
        adbClient.recordKnownPairedHost(paired.host)
        val connected = runCatching { adbClient.connect(host = paired.host) }.getOrNull()
        return savePairedDevice(
            fallbackId = paired.peerGuid ?: "wifi_${paired.host}",
            host = connected?.host ?: paired.host,
            port = connected?.port ?: paired.port,
            connected = connected,
            method = LaunchMethod.ADB_WIFI
        )
    }

    override suspend fun requestUsbPermission() {
        adbClient.usb.requestPermission()
    }

    override suspend fun connectUsb(): Device {
        val connected = adbClient.usb.connect()
        return savePairedDevice(
            fallbackId = connected.usbSerialNumber ?: "usb_${UUID.randomUUID()}",
            host = connected.host,
            port = connected.port,
            connected = connected,
            method = LaunchMethod.ADB_USB
        )
    }

    private fun savePairedDevice(
        fallbackId: String,
        host: String,
        port: Int,
        connected: AdbConnectedDevice?,
        method: LaunchMethod
    ): Device {
        val address = if (method ==
            LaunchMethod.ADB_WIFI
        ) {
            "$host:$port"
        } else {
            connected?.usbSerialNumber
        }
        val existing = address?.let { deviceStore.findByAddress(it) } ?: deviceStore.get(fallbackId)
        val modelLabel = connected?.model?.takeIf(String::isNotBlank)
            ?: connected?.productName?.takeIf(String::isNotBlank)
        val device = Device(
            id = existing?.id ?: fallbackId,
            displayName = existing?.displayName ?: modelLabel ?: "Old phone",
            model = modelLabel ?: existing?.model,
            androidApi = existing?.androidApi,
            lastAddress = address ?: existing?.lastAddress,
            adbKeyAlias = existing?.adbKeyAlias,
            secretRef = existing?.secretRef,
            method = method,
            lastSeen = nowMs(),
            preparedItems = existing?.preparedItems ?: emptySet(),
            hostAppVersion = existing?.hostAppVersion
        )
        deviceStore.upsert(device)
        return device
    }
}

/** Production implementation of [ViewerPrepareGateway] running [PrepareRunner] over [AdbClient]. */
class AdbViewerPrepareGateway(
    private val adbClient: AdbClient,
    private val deviceStore: DeviceStore
) : ViewerPrepareGateway {
    override suspend fun runPrepareChecks(
        deviceId: String,
        onStepComplete: (PrepareStepResult) -> Unit
    ): PrepareReport {
        val device = deviceStore.get(deviceId)
        if (adbClient.connectedDevice == null && device != null) {
            when (device.method) {
                LaunchMethod.ADB_USB -> adbClient.usb.connect(device.lastAddress)

                LaunchMethod.ADB_WIFI -> {
                    val host = device.lastAddress?.substringBefore(':')?.takeIf(String::isNotBlank)
                    adbClient.connect(host = host)
                }

                else -> Unit
            }
        }
        val report = PrepareRunner(adbClient).runAll(onStepComplete)
        deviceStore.updatePreparedItems(deviceId, report.preparedItemKeys)
        return report
    }
}
