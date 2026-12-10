@file:Suppress("MagicNumber", "TooManyFunctions")

package com.mastersoft.velocast.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.mastersoft.velocast.MirrorPreferences
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.launcher.adb.AdbByteStream
import com.mastersoft.velocast.launcher.adb.AdbClient
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbConnectedDevice
import com.mastersoft.velocast.launcher.adb.AdbDirectoryUsage
import com.mastersoft.velocast.launcher.adb.AdbDiscovery
import com.mastersoft.velocast.launcher.adb.AdbDiscoveryState
import com.mastersoft.velocast.launcher.adb.AdbEndpoint
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.AdbKeyIdentity
import com.mastersoft.velocast.launcher.adb.AdbPairingResult
import com.mastersoft.velocast.launcher.adb.AdbQrPayload
import com.mastersoft.velocast.launcher.adb.AdbServiceType
import com.mastersoft.velocast.launcher.adb.AdbShellResult
import com.mastersoft.velocast.launcher.adb.AdbSyncClient
import com.mastersoft.velocast.launcher.adb.AdbSyncEntry
import com.mastersoft.velocast.launcher.adb.AdbSyncOutputSink
import com.mastersoft.velocast.launcher.adb.AdbSyncPullResult
import com.mastersoft.velocast.launcher.adb.AdbSyncVerificationStatus
import com.mastersoft.velocast.launcher.adb.AdbTransportKind
import com.mastersoft.velocast.launcher.adb.DiscoveredAdbService
import com.mastersoft.velocast.ui.viewmodel.AdbFileRecoveryGateway
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AdbFileRecoveryGatewayTest {
    @Test
    fun `stale wifi socket retries once after disconnect and reconnect across browsing ops`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val context = ApplicationProvider.getApplicationContext<Context>()
            val store = InMemoryDeviceStore().apply { upsert(wifiDevice()) }
            val fakeSync = StaleSocketFakeSyncClient(validPngBytes())
            val fakeClient = StaleSocketFakeAdbClient(fakeSync).apply {
                connectedDevice = wifiConnectedDevice()
            }
            val gateway = AdbFileRecoveryGateway(
                context = context,
                deviceStore = store,
                prefs = MirrorPreferences(context),
                adbClientProvider = { fakeClient },
                ioDispatcher = dispatcher
            )

            // 1. scanMediaFolders recovers from SocketTimeoutException
            fakeSync.failNextListRecursive = SocketTimeoutException("read timed out")
            val folders = gateway.scanMediaFolders("dev-wifi")
            assertEquals(1, folders.size)
            assertEquals(1, fakeClient.disconnectCount)
            assertEquals(1, fakeClient.connectCount)

            // 2. listDirectory recovers from IOException
            fakeSync.failNextList = IOException("Broken pipe")
            val entries = gateway.listDirectory("dev-wifi", "/sdcard")
            assertEquals(1, entries.size)
            assertEquals(2, fakeClient.disconnectCount)
            assertEquals(2, fakeClient.connectCount)

            // 3. measureDirectory recovers from AdbClientException
            fakeSync.failNextMeasure = AdbClientException(AdbFailure.TransportError("EOF"))
            val usage = gateway.measureDirectory("dev-wifi", "/sdcard/DCIM")
            assertEquals(4_096L, usage.sizeBytes)
            assertEquals(3, fakeClient.disconnectCount)
            assertEquals(3, fakeClient.connectCount)

            // 4. listFolderFilesRecursive recovers from SocketTimeoutException
            fakeSync.failNextListRecursive = SocketTimeoutException("timeout")
            val recursive = gateway.listFolderFilesRecursive("dev-wifi", "/sdcard/DCIM")
            assertEquals(1, recursive.size)
            assertEquals(4, fakeClient.disconnectCount)
            assertEquals(4, fakeClient.connectCount)

            // 5. fetchFullPreview recovers from SocketTimeoutException
            fakeSync.failNextPull = SocketTimeoutException("stalled preview")
            val previewItem = RecoverableFileItem(
                remotePath = "/sdcard/DCIM/Camera/IMG_1.png",
                name = "IMG_1.png",
                parentFolder = "Camera",
                relativePath = "DCIM/Camera/IMG_1.png",
                sizeBytes = 1_024L,
                modifiedEpochSeconds = 1_700_000_000L,
                mediaKind = RecoverableMediaKind.IMAGE
            )
            val previewBytes = gateway.fetchFullPreview("dev-wifi", previewItem)
            assertNotNull(previewBytes)
            assertTrue(previewBytes!!.isNotEmpty())
            assertEquals(5, fakeClient.disconnectCount)
            assertEquals(5, fakeClient.connectCount)
        }

    @Test
    fun `sendKeepAlivePing runs true shell only when already connected over wifi`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = InMemoryDeviceStore().apply { upsert(wifiDevice()) }
        val fakeClient = StaleSocketFakeAdbClient(StaleSocketFakeSyncClient(validPngBytes()))
        val gateway = AdbFileRecoveryGateway(
            context = context,
            deviceStore = store,
            prefs = MirrorPreferences(context),
            adbClientProvider = { fakeClient },
            ioDispatcher = dispatcher
        )

        // Disconnected: does not connect or run shell
        assertFalse(gateway.sendKeepAlivePing("dev-wifi"))
        assertEquals(0, fakeClient.connectCount)
        assertTrue(fakeClient.shellCommands.isEmpty())

        // Connected over Wi-Fi: sends lightweight `true` shell ping
        fakeClient.connectedDevice = wifiConnectedDevice()
        assertTrue(gateway.sendKeepAlivePing("dev-wifi"))
        assertEquals(listOf("true"), fakeClient.shellCommands)
        assertEquals(0, fakeClient.connectCount)

        // Connected over USB: does not send Wi-Fi keep-alive ping
        fakeClient.connectedDevice = wifiConnectedDevice().copy(
            transportKind = AdbTransportKind.USB
        )
        assertFalse(gateway.sendKeepAlivePing("dev-wifi"))
        assertEquals(listOf("true"), fakeClient.shellCommands)
    }

    private fun wifiDevice(): Device = Device(
        id = "dev-wifi",
        displayName = "Old Pixel",
        lastAddress = "192.168.1.50:37123",
        method = LaunchMethod.ADB_WIFI
    )

    private fun wifiConnectedDevice(): AdbConnectedDevice = AdbConnectedDevice(
        host = "192.168.1.50",
        port = 37123,
        banner = "device::",
        transportKind = AdbTransportKind.WIFI
    )

    private fun validPngBytes(): ByteArray = ByteArrayOutputStream().use { out ->
        Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            .compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }
}

private class StaleSocketFakeSyncClient(private val samplePng: ByteArray) : AdbSyncClient {
    var failNextList: Throwable? = null
    var failNextListRecursive: Throwable? = null
    var failNextMeasure: Throwable? = null
    var failNextPull: Throwable? = null

    private val regEntry = AdbSyncEntry(
        name = "IMG_1.png",
        remotePath = "/sdcard/DCIM/Camera/IMG_1.png",
        mode = AdbSyncEntry.S_IFREG or 0x1A4,
        sizeBytes = samplePng.size.toLong(),
        modifiedEpochSeconds = 1_700_000_000L
    )

    override suspend fun stat(remotePath: String): AdbSyncEntry = regEntry

    override suspend fun list(remoteDirPath: String): List<AdbSyncEntry> {
        failNextList?.let { err ->
            failNextList = null
            throw err
        }
        return listOf(regEntry)
    }

    override suspend fun listRecursive(
        rootDirs: List<String>,
        maxDepth: Int,
        maxEntries: Int,
        skipHiddenDirs: Boolean
    ): List<AdbSyncEntry> {
        failNextListRecursive?.let { err ->
            failNextListRecursive = null
            throw err
        }
        return listOf(regEntry)
    }

    override suspend fun pull(
        remotePath: String,
        sink: AdbSyncOutputSink,
        expectedSizeBytes: Long?,
        expectedModifiedEpochSeconds: Long?,
        verifySha256: Boolean,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult {
        failNextPull?.let { err ->
            failNextPull = null
            throw err
        }
        sink.openOutputStream(0L).use { it.write(samplePng) }
        return AdbSyncPullResult(
            remotePath = remotePath,
            bytesTransferred = samplePng.size.toLong(),
            totalBytes = samplePng.size.toLong(),
            resumedFromByte = 0L,
            localSha256Hex = "0".repeat(64),
            remoteSha256Hex = null,
            verificationStatus = AdbSyncVerificationStatus.SKIPPED
        )
    }

    override suspend fun pullBytes(remotePath: String, maxBytes: Int): ByteArray = samplePng

    override suspend fun sha256(remotePath: String): String? = null

    override suspend fun measureDirectory(remoteDirPath: String): AdbDirectoryUsage {
        failNextMeasure?.let { err ->
            failNextMeasure = null
            throw err
        }
        return AdbDirectoryUsage(sizeBytes = 4_096L, itemCount = 3)
    }
}

private class StaleSocketFakeAdbClient(override val sync: AdbSyncClient) : AdbClient {
    override var connectedDevice: AdbConnectedDevice? = null
    override val discovery: AdbDiscovery = object : AdbDiscovery {
        override val state: StateFlow<AdbDiscoveryState> =
            MutableStateFlow(AdbDiscoveryState.Idle)

        override fun startDiscovery(serviceType: AdbServiceType, timeoutMs: Long) = Unit

        override fun stopDiscovery() = Unit

        override fun useManualEndpoint(hostPort: String, serviceType: AdbServiceType): AdbEndpoint =
            throw UnsupportedOperationException()

        override suspend fun awaitService(
            serviceType: AdbServiceType,
            timeoutMs: Long,
            onDiscoveryStarted: () -> Unit,
            predicate: (DiscoveredAdbService) -> Boolean
        ): DiscoveredAdbService = throw UnsupportedOperationException()

        override fun close() = Unit
    }

    var connectCount: Int = 0
    var disconnectCount: Int = 0
    val shellCommands = ArrayList<String>()

    override fun ensureKeyIdentity(alias: String): AdbKeyIdentity =
        throw UnsupportedOperationException()

    override fun recordKnownPairedHost(host: String) = Unit

    override suspend fun pair(
        host: String,
        port: Int,
        code: String,
        keyAlias: String
    ): AdbPairingResult = throw UnsupportedOperationException()

    override suspend fun pairWithQr(
        keyAlias: String,
        timeoutMs: Long,
        onQrPayload: (AdbQrPayload) -> Unit
    ): AdbPairingResult = throw UnsupportedOperationException()

    override suspend fun connect(host: String?, port: Int?, keyAlias: String): AdbConnectedDevice {
        connectCount += 1
        val connected = AdbConnectedDevice(
            host = host ?: "192.168.1.50",
            port = port ?: 37123,
            banner = "device::",
            transportKind = AdbTransportKind.WIFI
        )
        connectedDevice = connected
        return connected
    }

    override suspend fun shell(command: String): AdbShellResult {
        shellCommands += command
        return AdbShellResult(exitCode = 0, stdout = "")
    }

    override suspend fun push(file: File, remotePath: String, mode: Int) = Unit

    override suspend fun openStream(service: String): AdbByteStream =
        throw UnsupportedOperationException()

    override suspend fun disconnect() {
        disconnectCount += 1
        connectedDevice = null
    }

    override fun close() = Unit
}
