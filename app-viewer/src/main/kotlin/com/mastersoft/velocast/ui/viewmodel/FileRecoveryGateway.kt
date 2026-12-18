package com.mastersoft.velocast.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.runtime.Immutable
import com.mastersoft.velocast.MirrorPreferences
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.launcher.adb.AdbClient
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbConnectedDevice
import com.mastersoft.velocast.launcher.adb.AdbDirectoryUsage
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.AdbSyncEntry
import com.mastersoft.velocast.launcher.adb.AdbSyncPullResult
import com.mastersoft.velocast.launcher.adb.AdbTransportKind
import com.mastersoft.velocast.launcher.adb.HostPairingBridge
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Legacy preset identifier kept for deep-link compatibility (`S18A`).
 */
enum class RescuePreset(val remoteRoots: List<String>) {
    PHOTOS_AND_VIDEOS(MEDIA_DISCOVERY_ROOTS),
    DOWNLOADS_AND_DOCUMENTS(listOf("/sdcard/Download", "/sdcard/Documents")),
    MESSAGING_MEDIA(
        listOf(
            "/sdcard/Android/media/com.whatsapp/WhatsApp/Media",
            "/sdcard/WhatsApp/Media",
            "/sdcard/Pictures/Telegram"
        )
    )
}

/** Media category used for grid/list icons and lazy thumbnail decoding. */
enum class RecoverableMediaKind {
    IMAGE,
    VIDEO,
    DOCUMENT,
    OTHER
}

/** Immutable item metadata discovered on the old phone via ADB `sync:` (`S18A`). */
@Immutable
data class RecoverableFileItem(
    val remotePath: String,
    val name: String,
    val parentFolder: String,
    val relativePath: String,
    val sizeBytes: Long,
    val modifiedEpochSeconds: Long,
    val mediaKind: RecoverableMediaKind,
    val durationSeconds: Long? = null
) {
    fun relativeFolderSegments(): List<String> {
        val dir = relativePath.substringBeforeLast('/', "")
        return if (dir.isEmpty()) emptyList() else dir.split('/').filter(String::isNotBlank)
    }
}

/** Aggregated media folder discovered across standard Android photo/video roots (`S18A`). */
@Immutable
data class MediaFolderSummary(
    val name: String,
    val remotePath: String,
    val itemCount: Int,
    val totalBytes: Long,
    val latestModifiedEpochSeconds: Long,
    val coverItem: RecoverableFileItem,
    val items: List<RecoverableFileItem> = emptyList()
)

/** Directory or regular file entry returned by the Advanced `/sdcard` explorer (`S18A`). */
@Immutable
data class ExplorerEntry(
    val name: String,
    val remotePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedEpochSeconds: Long
)

/** Device data export categories supported in Advanced mode (`S18A`). */
enum class DeviceDataBackupKind {
    CONTACTS,
    SMS_AND_CALLS
}

/** Summary of a completed Contacts or SMS & Call Logs export written to SAF (`S18A`). */
@Immutable
data class DeviceDataBackupResult(
    val kind: DeviceDataBackupKind,
    val primaryCount: Int,
    val secondaryCount: Int = 0,
    val outputRelativePaths: List<String> = emptyList(),
    val partialRestricted: Boolean = false
)

/** Raised when an OEM firmware restricts ADB shell `content query` access (`S18A`). */
class DeviceDataBackupRestrictedException(
    val kind: DeviceDataBackupKind,
    message: String = "Device restricts shell backup access"
) : IOException(message)

/** Gateway backing `FileRecoveryViewModel` (`S18A`). */
@Suppress("TooManyFunctions")
interface FileRecoveryGateway {
    suspend fun scanMediaFolders(deviceId: String): List<MediaFolderSummary>

    suspend fun listDirectory(deviceId: String, remoteDir: String): List<ExplorerEntry>

    suspend fun measureDirectory(deviceId: String, remoteDir: String): AdbDirectoryUsage

    suspend fun listFolderFilesRecursive(
        deviceId: String,
        remoteDir: String
    ): List<RecoverableFileItem>

    suspend fun fetchThumbnail(deviceId: String, item: RecoverableFileItem): ByteArray?

    suspend fun fetchFullPreview(deviceId: String, item: RecoverableFileItem): ByteArray?

    suspend fun pullFile(
        deviceId: String,
        item: RecoverableFileItem,
        destinationTreeUri: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult

    suspend fun exportDeviceBackup(
        deviceId: String,
        kind: DeviceDataBackupKind,
        destinationTreeUri: String
    ): DeviceDataBackupResult

    suspend fun deletePartialFile(item: RecoverableFileItem, destinationTreeUri: String) = Unit

    suspend fun sendKeepAlivePing(deviceId: String): Boolean = false

    fun readSavedDestination(): Pair<String, String>?

    fun saveDestination(treeUri: String, displayName: String)

    fun loadSavedSortPreference(): Pair<RecoverySortField, Boolean>? = null

    fun saveSortPreference(field: RecoverySortField, ascending: Boolean) = Unit

    fun loadSavedExplorerViewMode(): RecoveryViewMode? = null

    fun saveExplorerViewMode(mode: RecoveryViewMode) = Unit
}

/** Production [FileRecoveryGateway] backed by [AdbClient.sync] and SAF [RecoveryDestinationFactory]. */
@Suppress("TooManyFunctions")
class AdbFileRecoveryGateway(
    private val context: Context,
    private val deviceStore: DeviceStore,
    private val prefs: MirrorPreferences,
    private val adbClientProvider: () -> AdbClient,
    private val destinationFactory: RecoveryDestinationFactory =
        AndroidSafRecoveryDestinationFactory(context),
    private val backupWriter: BackupDestinationWriter? =
        destinationFactory as? BackupDestinationWriter,
    private val partialCleaner: PartialRecoveryCleaner? =
        destinationFactory as? PartialRecoveryCleaner,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis
) : FileRecoveryGateway {
    private val connectMutex = Mutex()

    override suspend fun scanMediaFolders(deviceId: String): List<MediaFolderSummary> =
        withContext(ioDispatcher) {
            withStaleWifiRetry(deviceId) { client ->
                val entries = client.sync.listRecursive(
                    rootDirs = MEDIA_DISCOVERY_ROOTS,
                    maxDepth = MEDIA_SCAN_MAX_DEPTH,
                    maxEntries = MEDIA_SCAN_MAX_ENTRIES,
                    skipHiddenDirs = true
                )
                groupMediaFolders(entries, MEDIA_DISCOVERY_ROOTS)
            }
        }

    override suspend fun listDirectory(deviceId: String, remoteDir: String): List<ExplorerEntry> =
        withContext(ioDispatcher) {
            withStaleWifiRetry(deviceId) { client ->
                client.sync.list(remoteDir)
                    .filter { it.isDirectory || it.isRegularFile }
                    .map { entry ->
                        ExplorerEntry(
                            name = entry.name,
                            remotePath = entry.remotePath,
                            isDirectory = entry.isDirectory,
                            sizeBytes = entry.sizeBytes,
                            modifiedEpochSeconds = entry.modifiedEpochSeconds
                        )
                    }
            }
        }

    override suspend fun measureDirectory(deviceId: String, remoteDir: String): AdbDirectoryUsage =
        withContext(ioDispatcher) {
            withStaleWifiRetry(deviceId) { client ->
                client.sync.measureDirectory(remoteDir)
            }
        }

    override suspend fun listFolderFilesRecursive(
        deviceId: String,
        remoteDir: String
    ): List<RecoverableFileItem> = withContext(ioDispatcher) {
        withStaleWifiRetry(deviceId) { client ->
            val entries = client.sync.listRecursive(
                rootDirs = listOf(remoteDir),
                maxDepth = RECURSIVE_COPY_MAX_DEPTH,
                maxEntries = RECURSIVE_COPY_MAX_ENTRIES,
                skipHiddenDirs = true
            )
            val roots = listOf(remoteDir)
            entries.filter { it.isRegularFile }.map { it.toRecoverableItem(roots) }
        }
    }

    override suspend fun fetchThumbnail(deviceId: String, item: RecoverableFileItem): ByteArray? =
        withContext(ioDispatcher) {
            val client = AdbDeviceConnector.ensureConnected(
                mutex = connectMutex,
                deviceStore = deviceStore,
                adbClientProvider = adbClientProvider,
                deviceId = deviceId,
                verifyAccessIfAlreadyConnected = false
            )
            RecoveryThumbnailCodec.fetchPreviewBytes(
                cacheDir = context.cacheDir,
                client = client,
                item = item,
                maxSourceBytes = MAX_THUMB_SOURCE_BYTES,
                targetPx = THUMB_TARGET_PX,
                quality = THUMB_JPEG_QUALITY
            )
        }

    override suspend fun fetchFullPreview(deviceId: String, item: RecoverableFileItem): ByteArray? =
        withContext(ioDispatcher) {
            withStaleWifiRetry(deviceId) { client ->
                RecoveryThumbnailCodec.fetchPreviewBytes(
                    cacheDir = context.cacheDir,
                    client = client,
                    item = item,
                    maxSourceBytes = MAX_PREVIEW_SOURCE_BYTES,
                    targetPx = PREVIEW_TARGET_PX,
                    quality = PREVIEW_JPEG_QUALITY,
                    rethrowTransportErrors = true
                )
            }
        }

    override suspend fun pullFile(
        deviceId: String,
        item: RecoverableFileItem,
        destinationTreeUri: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult = withContext(ioDispatcher) {
        val client = AdbDeviceConnector.ensureConnected(
            connectMutex,
            deviceStore,
            adbClientProvider,
            deviceId
        )
        val sink = destinationFactory.openSink(destinationTreeUri, item)
        val result = client.sync.pull(
            remotePath = item.remotePath,
            sink = sink,
            expectedSizeBytes = item.sizeBytes,
            expectedModifiedEpochSeconds = item.modifiedEpochSeconds,
            verifySha256 = true,
            onProgress = onProgress
        )
        sink.commitFinal(
            finalFileName = item.name,
            mimeType = AndroidSafRecoveryDestinationFactory.mimeTypeForItem(item)
        )
        result
    }

    override suspend fun exportDeviceBackup(
        deviceId: String,
        kind: DeviceDataBackupKind,
        destinationTreeUri: String
    ): DeviceDataBackupResult = withContext(ioDispatcher) {
        val writer = backupWriter ?: throw IOException("Backup writer unavailable")
        val client = AdbDeviceConnector.ensureConnected(
            connectMutex,
            deviceStore,
            adbClientProvider,
            deviceId
        )
        AdbDeviceDataBackupRunner.export(
            client = client,
            writer = writer,
            kind = kind,
            destinationTreeUri = destinationTreeUri,
            nowMs = nowMs()
        )
    }

    override suspend fun deletePartialFile(item: RecoverableFileItem, destinationTreeUri: String) {
        withContext(ioDispatcher) {
            partialCleaner?.deletePartial(destinationTreeUri, item)
        }
    }

    override suspend fun sendKeepAlivePing(deviceId: String): Boolean = withContext(ioDispatcher) {
        val client = adbClientProvider()
        val current = client.connectedDevice
        val device = deviceStore.get(deviceId)
        val isConnectedWifi = current != null &&
            current.transportKind == AdbTransportKind.WIFI &&
            device != null &&
            AdbDeviceConnector.matchesDevice(current, device)
        if (!isConnectedWifi) {
            false
        } else {
            try {
                client.shell(KEEP_ALIVE_SHELL_CMD).exitCode == 0
            } catch (_: AdbClientException) {
                false
            } catch (_: IOException) {
                false
            }
        }
    }

    private suspend fun <T> withStaleWifiRetry(
        deviceId: String,
        block: suspend (AdbClient) -> T
    ): T {
        val (client, wasAlreadyConnectedWifi) = AdbDeviceConnector.ensureConnectedWithInfo(
            connectMutex,
            deviceStore,
            adbClientProvider,
            deviceId
        )
        return try {
            block(client)
        } catch (e: IOException) {
            if (!wasAlreadyConnectedWifi) throw e
            retryAfterWifiReconnect(deviceId, block)
        } catch (e: AdbClientException) {
            if (!wasAlreadyConnectedWifi) throw e
            retryAfterWifiReconnect(deviceId, block)
        }
    }

    private suspend fun <T> retryAfterWifiReconnect(
        deviceId: String,
        block: suspend (AdbClient) -> T
    ): T {
        val freshClient = AdbDeviceConnector.forceReconnectWifi(
            connectMutex,
            deviceStore,
            adbClientProvider,
            deviceId
        )
        return block(freshClient)
    }

    override fun readSavedDestination(): Pair<String, String>? {
        val uri = prefs.recoveryDestinationTreeUri?.takeIf(String::isNotBlank) ?: return null
        val label = prefs.recoveryDestinationLabel?.takeIf(String::isNotBlank) ?: "Selected folder"
        return uri to label
    }

    override fun saveDestination(treeUri: String, displayName: String) {
        prefs.recoveryDestinationTreeUri = treeUri
        prefs.recoveryDestinationLabel = displayName
    }

    override fun loadSavedSortPreference(): Pair<RecoverySortField, Boolean>? =
        prefs.readRecoverySortPreference()?.let { (rawField, ascending) ->
            RecoverySortField.entries.firstOrNull { it.name == rawField }?.to(ascending)
        }

    override fun saveSortPreference(field: RecoverySortField, ascending: Boolean) {
        prefs.saveRecoverySortPreference(field.name, ascending)
    }

    override fun loadSavedExplorerViewMode(): RecoveryViewMode? {
        val raw = prefs.recoveryExplorerViewMode ?: return null
        return RecoveryViewMode.entries.firstOrNull { it.name == raw }
    }

    override fun saveExplorerViewMode(mode: RecoveryViewMode) {
        prefs.recoveryExplorerViewMode = mode.name
    }

    private companion object {
        const val MEDIA_SCAN_MAX_DEPTH = 6
        const val MEDIA_SCAN_MAX_ENTRIES = 25_000
        const val RECURSIVE_COPY_MAX_DEPTH = 16
        const val RECURSIVE_COPY_MAX_ENTRIES = 20_000
        const val MAX_THUMB_SOURCE_BYTES = 12L * 1024L * 1024L
        const val MAX_PREVIEW_SOURCE_BYTES = 64L * 1024L * 1024L
        const val THUMB_TARGET_PX = 240
        const val PREVIEW_TARGET_PX = 1280
        const val THUMB_JPEG_QUALITY = 80
        const val PREVIEW_JPEG_QUALITY = 88
        const val KEEP_ALIVE_SHELL_CMD = "true"
    }
}

internal object AdbDeviceDataBackupRunner {
    private const val QUERY_CONTACTS =
        "content query --uri content://com.android.contacts/data " +
            "--projection contact_id:display_name:mimetype:data1:data2:data3:data4"
    private const val QUERY_SMS =
        "content query --uri content://sms --projection _id:address:date:type:body"
    private const val QUERY_CALLS =
        "content query --uri content://call_log/calls " +
            "--projection _id:number:name:date:duration:type"
    private val TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    suspend fun export(
        client: AdbClient,
        writer: BackupDestinationWriter,
        kind: DeviceDataBackupKind,
        destinationTreeUri: String,
        nowMs: Long
    ): DeviceDataBackupResult {
        val stamp = TIMESTAMP_FORMATTER.format(
            Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault())
        )
        return when (kind) {
            DeviceDataBackupKind.CONTACTS -> exportContacts(
                client,
                writer,
                destinationTreeUri,
                stamp
            )

            DeviceDataBackupKind.SMS_AND_CALLS ->
                exportSmsAndCalls(client, writer, destinationTreeUri, stamp)
        }
    }

    private suspend fun exportContacts(
        client: AdbClient,
        writer: BackupDestinationWriter,
        treeUri: String,
        stamp: String
    ): DeviceDataBackupResult {
        val shellRes = client.shell(QUERY_CONTACTS)
        if (ContentQueryParser.isPermissionRestricted(shellRes)) {
            throw DeviceDataBackupRestrictedException(DeviceDataBackupKind.CONTACTS)
        }
        val rows = ContentQueryParser.parseRows(shellRes.stdout)
        val (vcfContent, contactCount) = VCardExporter.buildVCard30(rows)
        val outputPath = writer.writeTextDocument(
            treeUriString = treeUri,
            fileName = "contacts_$stamp.vcf",
            mimeType = "text/x-vcard",
            content = vcfContent
        )
        return DeviceDataBackupResult(
            kind = DeviceDataBackupKind.CONTACTS,
            primaryCount = contactCount,
            outputRelativePaths = listOf(outputPath)
        )
    }

    private suspend fun exportSmsAndCalls(
        client: AdbClient,
        writer: BackupDestinationWriter,
        treeUri: String,
        stamp: String
    ): DeviceDataBackupResult {
        val smsRes = client.shell(QUERY_SMS)
        val callsRes = client.shell(QUERY_CALLS)
        val smsRestricted = ContentQueryParser.isPermissionRestricted(smsRes)
        val callsRestricted = ContentQueryParser.isPermissionRestricted(callsRes)
        if (smsRestricted && callsRestricted) {
            throw DeviceDataBackupRestrictedException(DeviceDataBackupKind.SMS_AND_CALLS)
        }
        val outputs = ArrayList<String>(2)
        var smsCount = 0
        var callsCount = 0
        if (!smsRestricted) {
            val (json, count) = SmsCallLogExporter.buildSmsJson(
                ContentQueryParser.parseRows(smsRes.stdout)
            )
            smsCount = count
            outputs +=
                writer.writeTextDocument(treeUri, "sms_$stamp.json", "application/json", json)
        }
        if (!callsRestricted) {
            val (csv, count) = SmsCallLogExporter.buildCallLogCsv(
                ContentQueryParser.parseRows(callsRes.stdout)
            )
            callsCount = count
            outputs += writer.writeTextDocument(treeUri, "call_logs_$stamp.csv", "text/csv", csv)
        }
        return DeviceDataBackupResult(
            kind = DeviceDataBackupKind.SMS_AND_CALLS,
            primaryCount = smsCount,
            secondaryCount = callsCount,
            outputRelativePaths = outputs,
            partialRestricted = smsRestricted || callsRestricted
        )
    }
}

private object AdbDeviceConnector {
    suspend fun ensureConnected(
        mutex: Mutex,
        deviceStore: DeviceStore,
        adbClientProvider: () -> AdbClient,
        deviceId: String,
        verifyAccessIfAlreadyConnected: Boolean = true
    ): AdbClient = ensureConnectedWithInfo(
        mutex = mutex,
        deviceStore = deviceStore,
        adbClientProvider = adbClientProvider,
        deviceId = deviceId,
        verifyAccessIfAlreadyConnected = verifyAccessIfAlreadyConnected
    ).first

    suspend fun ensureConnectedWithInfo(
        mutex: Mutex,
        deviceStore: DeviceStore,
        adbClientProvider: () -> AdbClient,
        deviceId: String,
        verifyAccessIfAlreadyConnected: Boolean = true
    ): Pair<AdbClient, Boolean> = mutex.withLock {
        val device = deviceStore.get(deviceId)
            ?: throw AdbClientException(AdbFailure.NotPaired("Saved device not found"))
        val client = adbClientProvider()
        val current = client.connectedDevice
        val alreadyMatches = current != null && matchesDevice(current, device)
        if (!alreadyMatches) {
            connectForDevice(client, device, deviceStore)
        } else if (verifyAccessIfAlreadyConnected) {
            verifyHostAccessOrDisconnect(client)
        }
        client to (alreadyMatches && current.transportKind == AdbTransportKind.WIFI)
    }

    suspend fun forceReconnectWifi(
        mutex: Mutex,
        deviceStore: DeviceStore,
        adbClientProvider: () -> AdbClient,
        deviceId: String
    ): AdbClient = mutex.withLock {
        val device = deviceStore.get(deviceId)
            ?: throw AdbClientException(AdbFailure.NotPaired("Saved device not found"))
        val client = adbClientProvider()
        runCatching { client.disconnect() }
        connectForDevice(client, device, deviceStore)
        client
    }

    fun matchesDevice(connected: AdbConnectedDevice, device: Device): Boolean = when {
        connected.transportKind == AdbTransportKind.USB && device.method == LaunchMethod.ADB_USB ->
            device.lastAddress.isNullOrBlank() || device.lastAddress == connected.usbSerialNumber

        connected.transportKind == AdbTransportKind.WIFI &&
            device.method == LaunchMethod.ADB_WIFI -> {
            val (host, _) = parseHostPort(device.lastAddress)
            host != null && host == connected.host
        }

        else -> false
    }

    private suspend fun connectForDevice(
        client: AdbClient,
        device: Device,
        deviceStore: DeviceStore
    ) {
        val (host, port) = parseHostPort(device.lastAddress)
        when (device.method) {
            LaunchMethod.ADB_USB -> client.usb.connect(serialOrDeviceName = device.lastAddress)

            LaunchMethod.ADB_WIFI -> {
                if (host != null) client.recordKnownPairedHost(host)
                try {
                    val connected = connectWifiWithMdnsFallback(client, host, port)
                    persistDiscoveredWifiAddress(deviceStore, device, connected)
                } catch (wifiFailure: AdbClientException) {
                    if (client.usb.attachedDevices().isNotEmpty()) {
                        client.usb.connect()
                    } else {
                        throw wifiFailure
                    }
                }
            }

            LaunchMethod.SHIZUKU, LaunchMethod.ROOT -> {
                if (client.usb.attachedDevices().isNotEmpty()) {
                    client.usb.connect()
                } else {
                    if (host != null) client.recordKnownPairedHost(host)
                    val connected = connectWifiWithMdnsFallback(client, host, port)
                    persistDiscoveredWifiAddress(deviceStore, device, connected)
                }
            }
        }
        verifyHostAccessOrDisconnect(client)
    }

    private suspend fun connectWifiWithMdnsFallback(
        client: AdbClient,
        host: String?,
        port: Int?
    ): AdbConnectedDevice = try {
        client.connect(host = host, port = port)
    } catch (directError: AdbClientException) {
        val retryable = directError.failure is AdbFailure.DebuggingOff ||
            directError.failure is AdbFailure.TransportError
        if (port == null || !retryable) throw directError
        try {
            client.connect(host = host, port = null)
        } catch (sameHostError: AdbClientException) {
            val sameHostRetryable = sameHostError.failure is AdbFailure.DebuggingOff ||
                sameHostError.failure is AdbFailure.TransportError
            if (host == null || !sameHostRetryable) throw sameHostError
            client.connect(host = null, port = null)
        }
    }

    private fun persistDiscoveredWifiAddress(
        deviceStore: DeviceStore,
        device: Device,
        connected: AdbConnectedDevice
    ) {
        if (connected.transportKind == AdbTransportKind.WIFI && connected.port > 0) {
            val discoveredAddress = "${connected.host}:${connected.port}"
            if (discoveredAddress != device.lastAddress) {
                val latest = deviceStore.get(device.id) ?: device
                deviceStore.upsert(latest.copy(lastAddress = discoveredAddress))
            }
        }
    }

    private suspend fun verifyHostAccessOrDisconnect(client: AdbClient) {
        try {
            HostPairingBridge.verifyAccessOrThrow(client)
        } catch (e: AdbClientException) {
            runCatching { client.disconnect() }
            throw e
        }
    }

    private fun parseHostPort(address: String?): Pair<String?, Int?> {
        val trimmed = address?.trim()?.takeIf(String::isNotEmpty) ?: return null to null
        val colonIdx = trimmed.lastIndexOf(':')
        return if (colonIdx > 0 && colonIdx < trimmed.length - 1) {
            val port = trimmed.substring(colonIdx + 1).toIntOrNull()
            if (port != null) trimmed.substring(0, colonIdx) to port else trimmed to null
        } else {
            trimmed to null
        }
    }
}

private object RecoveryThumbnailCodec {
    suspend fun fetchPreviewBytes(
        cacheDir: File,
        client: AdbClient,
        item: RecoverableFileItem,
        maxSourceBytes: Long,
        targetPx: Int,
        quality: Int,
        rethrowTransportErrors: Boolean = false
    ): ByteArray? {
        val isMedia = item.mediaKind == RecoverableMediaKind.IMAGE ||
            item.mediaKind == RecoverableMediaKind.VIDEO
        return if (item.sizeBytes !in 1L..maxSourceBytes || !isMedia) {
            null
        } else {
            withTempMediaFile(cacheDir, client, item, rethrowTransportErrors) { tempFile ->
                when (item.mediaKind) {
                    RecoverableMediaKind.IMAGE ->
                        decodeSampledImageFile(tempFile, targetPx, quality)

                    RecoverableMediaKind.VIDEO ->
                        extractVideoFrameJpeg(tempFile, targetPx, quality)

                    RecoverableMediaKind.DOCUMENT, RecoverableMediaKind.OTHER -> null
                }
            }
        }
    }

    private suspend fun withTempMediaFile(
        cacheDir: File,
        client: AdbClient,
        item: RecoverableFileItem,
        rethrowTransportErrors: Boolean,
        decode: (File) -> ByteArray?
    ): ByteArray? {
        val thumbDir = File(cacheDir, "recovery_thumbs").apply { mkdirs() }
        val tempFile = File.createTempFile("preview_", ".tmp", thumbDir)
        return try {
            FileOutputStream(tempFile).use { fos ->
                client.sync.pull(
                    remotePath = item.remotePath,
                    output = fos,
                    verifySha256 = false
                )
            }
            decode(tempFile)
        } catch (e: AdbClientException) {
            if (rethrowTransportErrors) throw e else null
        } catch (e: IOException) {
            if (rethrowTransportErrors) throw e else null
        } catch (_: RuntimeException) {
            null
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    fun extractVideoFrameJpeg(file: File, targetPx: Int, quality: Int): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val bitmap = retriever.getFrameAtTime(0L) ?: return null
            val scaled = scaleDownBitmap(bitmap, targetPx)
            if (scaled !== bitmap) bitmap.recycle()
            compressJpeg(scaled, quality).also { scaled.recycle() }
        } catch (_: RuntimeException) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun decodeSampledImageFile(file: File, targetPx: Int, quality: Int): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val decoded = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, targetPx)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        } else {
            null
        }
        return decoded?.let { bmp ->
            val scaled = scaleDownBitmap(bmp, targetPx)
            if (scaled !== bmp) bmp.recycle()
            compressJpeg(scaled, quality).also { scaled.recycle() }
        }
    }

    private fun scaleDownBitmap(bitmap: Bitmap, targetPx: Int): Bitmap {
        val maxDim = maxOf(bitmap.width, bitmap.height)
        return if (maxDim <= targetPx) {
            bitmap
        } else {
            val scale = targetPx.toFloat() / maxDim.toFloat()
            val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        }
    }

    private fun compressJpeg(bitmap: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        }

    private fun computeInSampleSize(width: Int, height: Int, targetPx: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= targetPx && height / (sample * 2) >= targetPx) {
            sample *= 2
        }
        return sample
    }
}

internal fun groupMediaFolders(
    entries: List<AdbSyncEntry>,
    roots: List<String> = MEDIA_DISCOVERY_ROOTS
): List<MediaFolderSummary> {
    val mediaItems = entries
        .asSequence()
        .filter { it.isRegularFile }
        .distinctBy { it.remotePath }
        .map { it.toRecoverableItem(roots) }
        .filter {
            it.mediaKind == RecoverableMediaKind.IMAGE ||
                it.mediaKind == RecoverableMediaKind.VIDEO
        }
        .toList()
    val grouped = mediaItems.groupBy { it.remotePath.substringBeforeLast('/', "") }
    return grouped.entries.mapNotNull { (folderPath, items) ->
        if (items.isEmpty() || folderPath.isBlank()) {
            null
        } else {
            val sortedNewest = items.sortedByDescending { it.modifiedEpochSeconds }
            val cover = sortedNewest.firstOrNull { it.mediaKind == RecoverableMediaKind.IMAGE }
                ?: sortedNewest.first()
            MediaFolderSummary(
                name = folderPath.substringAfterLast('/', folderPath),
                remotePath = folderPath,
                itemCount = items.size,
                totalBytes = items.sumOf { it.sizeBytes },
                latestModifiedEpochSeconds = sortedNewest.first().modifiedEpochSeconds,
                coverItem = cover,
                items = sortedNewest
            )
        }
    }.sortedByDescending { it.latestModifiedEpochSeconds }
}

internal fun AdbSyncEntry.toRecoverableItem(roots: List<String>): RecoverableFileItem {
    val matchingRoot = roots
        .map { it.trimEnd('/') }
        .firstOrNull { remotePath == it || remotePath.startsWith("$it/") }
    val rootParent = matchingRoot?.substringBeforeLast('/', "") ?: ""
    val relative = when {
        rootParent.isNotEmpty() && remotePath.startsWith("$rootParent/") ->
            remotePath.removePrefix("$rootParent/")

        remotePath.startsWith("/sdcard/") -> remotePath.removePrefix("/sdcard/")

        else -> remotePath.trimStart('/')
    }
    val parent = remotePath.substringBeforeLast('/', "").substringAfterLast('/', "")
    return RecoverableFileItem(
        remotePath = remotePath,
        name = name,
        parentFolder = parent,
        relativePath = relative,
        sizeBytes = sizeBytes,
        modifiedEpochSeconds = modifiedEpochSeconds,
        mediaKind = classifyMediaKind(name)
    )
}

internal fun classifyMediaKind(name: String): RecoverableMediaKind {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "dng" -> RecoverableMediaKind.IMAGE

        "mp4", "mkv", "mov", "3gp", "webm", "avi" -> RecoverableMediaKind.VIDEO

        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "zip" ->
            RecoverableMediaKind.DOCUMENT

        else -> RecoverableMediaKind.OTHER
    }
}

internal val MEDIA_DISCOVERY_ROOTS = listOf(
    "/sdcard/DCIM",
    "/sdcard/Pictures",
    "/sdcard/Movies",
    "/sdcard/Android/media/com.whatsapp/WhatsApp/Media",
    "/sdcard/WhatsApp/Media",
    "/sdcard/Pictures/Telegram",
    "/sdcard/Download"
)
