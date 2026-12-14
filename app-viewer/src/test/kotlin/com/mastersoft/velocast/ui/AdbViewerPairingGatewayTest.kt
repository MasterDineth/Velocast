@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.launcher.adb.AdbByteStream
import com.mastersoft.velocast.launcher.adb.AdbClient
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbConnectedDevice
import com.mastersoft.velocast.launcher.adb.AdbDiscovery
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.AdbKeyIdentity
import com.mastersoft.velocast.launcher.adb.AdbPairingResult
import com.mastersoft.velocast.launcher.adb.AdbQrPayload
import com.mastersoft.velocast.launcher.adb.AdbSecretScrubber
import com.mastersoft.velocast.launcher.adb.AdbShellResult
import com.mastersoft.velocast.launcher.adb.AdbTransportKind
import com.mastersoft.velocast.launcher.adb.AdbUsbClient
import com.mastersoft.velocast.launcher.adb.AdbUsbState
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SecretRedactor
import com.mastersoft.velocast.ui.viewmodel.AdbViewerPairingGateway
import com.mastersoft.velocast.ui.viewmodel.HostPairingNotifier
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbViewerPairingGatewayTest {

    @Test
    fun `pairWithQr retries connect and notifies host PairingProvider`() = runTest {
        val fixedSecret = ByteArray(ProtocolV2.SECRET_SIZE) { (0x30 + it).toByte() }
        val expectedBase64 = Base64.getEncoder().encodeToString(fixedSecret)
        val scrubber = AdbSecretScrubber()
        val fakeAdb = FakePairingAdbClient(failFirstWifiConnect = true)
        val store = InMemoryDeviceStore()
        val gateway = AdbViewerPairingGateway(
            adbClient = fakeAdb,
            deviceStore = store,
            nowMs = { 42_000L },
            secretGenerator = { fixedSecret.copyOf() },
            viewerNameProvider = { "Google Pixel 8 Pro\n;rm -rf /" },
            postPairConnectRetryDelayMs = 1L,
            scrubber = scrubber
        )

        val saved = gateway.pairWithQr { }

        assertEquals("192.168.1.50:43210", saved.lastAddress)
        assertEquals(LaunchMethod.ADB_WIFI, saved.method)
        assertEquals(2, fakeAdb.wifiConnectAttempts)
        assertArrayEquals(fixedSecret, store.getDeviceSecret(saved.id))

        val shellCommand = fakeAdb.shellCommands.single()
        assertTrue(
            shellCommand.startsWith(
                "content call --uri ${HostPairingNotifier.HOST_PAIRING_URI}"
            )
        )
        assertTrue(shellCommand.contains("--method setPairing"))
        assertTrue(shellCommand.contains("--extra secret:s:$expectedBase64"))
        assertTrue(shellCommand.contains("--extra viewer_name:s:'Google Pixel 8 Pro rm -rf'"))
        assertFalse(shellCommand.contains(';'))
        assertFalse(shellCommand.contains('\n'))

        val scrubbedByAdb = scrubber.redact(shellCommand)
        val scrubbedByProtocol = SecretRedactor.redact(shellCommand)
        assertFalse(scrubbedByAdb.contains(expectedBase64))
        assertFalse(scrubbedByProtocol.contains(expectedBase64))
    }

    @Test
    fun `pairWithCode treats missing host PairingProvider shell failure as non-fatal`() = runTest {
        val fakeAdb = FakePairingAdbClient(
            shellHandler = {
                throw AdbClientException(
                    AdbFailure.TransportError("Error while accessing provider")
                )
            }
        )
        val store = InMemoryDeviceStore()
        val gateway = AdbViewerPairingGateway(
            adbClient = fakeAdb,
            deviceStore = store,
            nowMs = { 99_000L },
            viewerNameProvider = { "Pixel9" },
            postPairConnectRetryDelayMs = 0L
        )

        val saved = gateway.pairWithCode(host = "192.168.1.50", port = 37111, code = "123456")

        assertEquals("192.168.1.50:43210", saved.lastAddress)
        assertEquals(1, fakeAdb.shellCommands.size)
        assertTrue(fakeAdb.shellCommands.single().contains("--extra viewer_name:s:Pixel9"))
        assertNotNull(store.get(saved.id))
    }

    @Test
    fun `connectUsb notifies host PairingProvider and truncates long viewer names`() = runTest {
        val fakeAdb = FakePairingAdbClient()
        val store = InMemoryDeviceStore()
        val longName = "Galaxy_" + "A".repeat(100)
        val gateway = AdbViewerPairingGateway(
            adbClient = fakeAdb,
            deviceStore = store,
            nowMs = { 12_000L },
            viewerNameProvider = { longName },
            postPairConnectRetryDelayMs = 0L
        )

        val saved = gateway.connectUsb()

        assertEquals(LaunchMethod.ADB_USB, saved.method)
        val command = fakeAdb.shellCommands.single()
        val expectedSanitized = HostPairingNotifier.sanitizeViewerName(longName)
        assertEquals(64, expectedSanitized.length)
        assertTrue(command.contains("--extra viewer_name:s:$expectedSanitized"))
    }
}

private class FakePairingAdbClient(
    private val failFirstWifiConnect: Boolean = false,
    private val shellHandler: suspend (
        String
    ) -> AdbShellResult = { AdbShellResult("Result: Bundle[{ok=true}]") }
) : AdbClient {
    var wifiConnectAttempts = 0
        private set
    val shellCommands = CopyOnWriteArrayList<String>()

    override var connectedDevice: AdbConnectedDevice? = null
        private set

    override val discovery: AdbDiscovery
        get() = throw UnsupportedOperationException()

    override val usb: AdbUsbClient = object : AdbUsbClient {
        override val state: StateFlow<AdbUsbState> = MutableStateFlow(AdbUsbState.Disconnected())

        override suspend fun connect(
            serialOrDeviceName: String?,
            keyAlias: String,
            allowInteractiveAuth: Boolean
        ): AdbConnectedDevice = AdbConnectedDevice(
            host = "usb:SER123",
            port = 0,
            banner = "device::ro.product.model=Pixel 6a",
            transportKind = AdbTransportKind.USB,
            usbSerialNumber = "SER123"
        ).also { connectedDevice = it }
    }

    override fun ensureKeyIdentity(alias: String): AdbKeyIdentity =
        throw UnsupportedOperationException()

    override fun recordKnownPairedHost(host: String) = Unit

    override suspend fun pair(
        host: String,
        port: Int,
        code: String,
        keyAlias: String
    ): AdbPairingResult = AdbPairingResult(host = host, port = port, peerGuid = "guid-code")

    override suspend fun pairWithQr(
        keyAlias: String,
        timeoutMs: Long,
        onQrPayload: (AdbQrPayload) -> Unit
    ): AdbPairingResult =
        AdbPairingResult(host = "192.168.1.50", port = 37001, peerGuid = "guid-qr")

    override suspend fun connect(host: String?, port: Int?, keyAlias: String): AdbConnectedDevice {
        wifiConnectAttempts += 1
        if (failFirstWifiConnect && wifiConnectAttempts == 1) {
            throw AdbClientException(AdbFailure.DebuggingOff("mDNS not advertised yet"))
        }
        return AdbConnectedDevice(
            host = host ?: "192.168.1.50",
            port = port ?: 43210,
            banner = "device::ro.product.model=Pixel 6a"
        ).also { connectedDevice = it }
    }

    override suspend fun shell(command: String): AdbShellResult {
        shellCommands += command
        return shellHandler(command)
    }

    override suspend fun push(file: File, remotePath: String, mode: Int) = Unit

    override suspend fun openStream(service: String): AdbByteStream =
        throw UnsupportedOperationException()

    override suspend fun disconnect() {
        connectedDevice = null
    }

    override fun close() {
        connectedDevice = null
    }
}
