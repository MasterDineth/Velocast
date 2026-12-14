package com.mastersoft.velocast.ui.viewmodel

import android.os.Build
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
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbConnectedDevice
import com.mastersoft.velocast.launcher.adb.AdbQrPayload
import com.mastersoft.velocast.launcher.adb.AdbSecretScrubber
import com.mastersoft.velocast.launcher.adb.AdbUsbState
import com.mastersoft.velocast.launcher.adb.PrepareReport
import com.mastersoft.velocast.launcher.adb.PrepareRunner
import com.mastersoft.velocast.launcher.adb.PrepareStepResult
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.delay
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
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val secretGenerator: () -> ByteArray = { SessionSecrets.generate() },
    private val viewerNameProvider: () -> String = HostPairingNotifier::defaultViewerName,
    private val postPairConnectRetryDelayMs: Long = DEFAULT_POST_PAIR_CONNECT_RETRY_DELAY_MS,
    private val scrubber: AdbSecretScrubber = AdbSecretScrubber.defaultInstance
) : ViewerPairingGateway {
    override val usbState: StateFlow<AdbUsbState>
        get() = adbClient.usbState

    override suspend fun pairWithQr(onQrPayload: (AdbQrPayload) -> Unit): Device {
        val paired = adbClient.pairWithQr(onQrPayload = onQrPayload)
        adbClient.recordKnownPairedHost(paired.host)
        val connected = connectAfterWifiPairing(paired.host)
        val saved = savePairedDevice(
            fallbackId = paired.peerGuid ?: "wifi_${paired.host}",
            host = connected?.host ?: paired.host,
            port = connected?.port,
            connected = connected,
            method = LaunchMethod.ADB_WIFI
        )
        if (connected != null) {
            HostPairingNotifier.notifyBestEffort(
                adbClient = adbClient,
                deviceStore = deviceStore,
                deviceId = saved.id,
                secretGenerator = secretGenerator,
                viewerNameProvider = viewerNameProvider,
                scrubber = scrubber
            )
        }
        return deviceStore.get(saved.id) ?: saved
    }

    override suspend fun pairWithCode(host: String, port: Int, code: String): Device {
        val paired = adbClient.pair(host = host, port = port, code = code)
        adbClient.recordKnownPairedHost(paired.host)
        val connected = connectAfterWifiPairing(paired.host)
        val saved = savePairedDevice(
            fallbackId = paired.peerGuid ?: "wifi_${paired.host}",
            host = connected?.host ?: paired.host,
            port = connected?.port,
            connected = connected,
            method = LaunchMethod.ADB_WIFI
        )
        if (connected != null) {
            HostPairingNotifier.notifyBestEffort(
                adbClient = adbClient,
                deviceStore = deviceStore,
                deviceId = saved.id,
                secretGenerator = secretGenerator,
                viewerNameProvider = viewerNameProvider,
                scrubber = scrubber
            )
        }
        return deviceStore.get(saved.id) ?: saved
    }

    override suspend fun requestUsbPermission() {
        adbClient.usb.requestPermission()
    }

    override suspend fun connectUsb(): Device {
        val connected = adbClient.usb.connect()
        val saved = savePairedDevice(
            fallbackId = connected.usbSerialNumber ?: "usb_${UUID.randomUUID()}",
            host = connected.host,
            port = connected.port,
            connected = connected,
            method = LaunchMethod.ADB_USB
        )
        HostPairingNotifier.notifyBestEffort(
            adbClient = adbClient,
            deviceStore = deviceStore,
            deviceId = saved.id,
            secretGenerator = secretGenerator,
            viewerNameProvider = viewerNameProvider,
            scrubber = scrubber
        )
        return deviceStore.get(saved.id) ?: saved
    }

    private suspend fun connectAfterWifiPairing(host: String): AdbConnectedDevice? {
        val first = tryWifiConnect(host)
        return if (first != null) {
            first
        } else {
            if (postPairConnectRetryDelayMs > 0L) {
                delay(postPairConnectRetryDelayMs)
            }
            tryWifiConnect(host)
        }
    }

    private suspend fun tryWifiConnect(host: String): AdbConnectedDevice? = try {
        adbClient.connect(host = host)
    } catch (_: AdbClientException) {
        null
    } catch (_: IOException) {
        null
    }

    private fun savePairedDevice(
        fallbackId: String,
        host: String,
        port: Int?,
        connected: AdbConnectedDevice?,
        method: LaunchMethod
    ): Device {
        val address = if (method == LaunchMethod.ADB_WIFI) {
            if (port != null) "$host:$port" else host
        } else {
            connected?.usbSerialNumber
        }
        val existing = address?.let { deviceStore.findByAddress(it) } ?: deviceStore.get(fallbackId)
        val modelLabel = connected?.model?.takeIf(String::isNotBlank)
            ?: connected?.productName?.takeIf(String::isNotBlank)
        val device = Device(
            id = existing?.id ?: fallbackId,
            displayName = existing?.displayName ?: modelLabel ?: "Android device",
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

    companion object {
        const val DEFAULT_POST_PAIR_CONNECT_RETRY_DELAY_MS = 750L
    }
}

internal object HostPairingNotifier {
    const val HOST_PAIRING_URI = "content://com.mastersoft.velocast.host.pairing"
    const val HOST_PAIRING_METHOD = "setPairing"
    private const val MAX_VIEWER_NAME_LENGTH = 64
    private const val FALLBACK_VIEWER_NAME = "VeloCast Viewer"
    private val DISALLOWED_CHARS = Regex("[^A-Za-z0-9 ._+-]")
    private val MULTI_SPACE = Regex("\\s+")

    suspend fun notifyBestEffort(
        adbClient: AdbClient,
        deviceStore: DeviceStore,
        deviceId: String,
        secretGenerator: () -> ByteArray,
        viewerNameProvider: () -> String,
        scrubber: AdbSecretScrubber
    ) {
        val secret = loadOrGeneratePairingSecret(deviceStore, deviceId, secretGenerator)
        val secretBase64 = Base64.getEncoder().encodeToString(secret)
        try {
            scrubber.registerLiteral(secretBase64)
            val viewerName = sanitizeViewerName(viewerNameProvider())
            val command = buildCommand(secretBase64, viewerName)
            try {
                adbClient.shell(command)
            } catch (_: AdbClientException) {
                // Best-effort: host companion app may not be installed on ADB-only target devices.
            } catch (_: IOException) {
                // Best-effort: shell I/O failures must never break ADB pairing.
            }
        } finally {
            secret.fill(0)
        }
    }

    fun buildCommand(secretBase64: String, viewerName: String): String {
        val viewerArg = if (' ' in viewerName) "'$viewerName'" else viewerName
        return "content call --uri $HOST_PAIRING_URI --method $HOST_PAIRING_METHOD " +
            "--extra secret:s:$secretBase64 --extra viewer_name:s:$viewerArg"
    }

    fun sanitizeViewerName(raw: String?): String = raw
        ?.replace(DISALLOWED_CHARS, " ")
        ?.replace(MULTI_SPACE, " ")
        ?.trim()
        ?.take(MAX_VIEWER_NAME_LENGTH)
        ?.trimEnd()
        ?.takeIf { it.isNotEmpty() }
        ?: FALLBACK_VIEWER_NAME

    fun defaultViewerName(): String {
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        val combined = when {
            model.isEmpty() -> manufacturer
            manufacturer.isEmpty() || model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
        return sanitizeViewerName(combined)
    }

    private fun loadOrGeneratePairingSecret(
        deviceStore: DeviceStore,
        deviceId: String,
        secretGenerator: () -> ByteArray
    ): ByteArray {
        val existing = try {
            deviceStore.getDeviceSecret(deviceId)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
        if (existing != null && existing.size == ProtocolV2.SECRET_SIZE) {
            return existing
        }
        existing?.fill(0)
        val fresh = secretGenerator()
        try {
            deviceStore.putDeviceSecret(deviceId, fresh)
        } catch (_: GeneralSecurityException) {
            // Non-fatal if keystore is unavailable.
        } catch (_: IOException) {
            // Non-fatal.
        } catch (_: IllegalStateException) {
            // Non-fatal.
        }
        return fresh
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
