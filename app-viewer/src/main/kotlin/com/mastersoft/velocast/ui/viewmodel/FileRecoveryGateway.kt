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
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.AdbSyncEntry
import com.mastersoft.velocast.launcher.adb.AdbSyncPullResult
import com.mastersoft.velocast.launcher.adb.AdbTransportKind
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One-Tap Rescue Presets surfacing common recovery locations on the old phone (`S18A`).
 */
enum class RescuePreset(val remoteRoots: List<String>) {
    PHOTOS_AND_VIDEOS(listOf("/sdcard/DCIM")),
    DOWNLOADS_AND_DOCUMENTS(listOf("/sdcard/Download", "/sdcard/Documents")),
    MESSAGING_MEDIA(
        listOf(
            "/sdcard/Android/media/com.whatsapp/WhatsApp/Media",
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

/** Gateway backing `FileRecoveryViewModel` (`S18A`). */
interface FileRecoveryGateway {
    suspend fun scanPreset(deviceId: String, preset: RescuePreset): List<RecoverableFileItem>

    suspend fun fetchThumbnail(deviceId: String, item: RecoverableFileItem): ByteArray?

    suspend fun pullFile(
        deviceId: String,
        item: RecoverableFileItem,
        destinationTreeUri: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult

    fun readSavedDestination(): Pair<String, String>?

    fun saveDestination(treeUri: String, displayName: String)
}

/** Production [FileRecoveryGateway] backed by [AdbClient.sync] and SAF [RecoveryDestinationFactory]. */
class AdbFileRecoveryGateway(
    private val context: Context,
    private val deviceStore: DeviceStore,
    private val prefs: MirrorPreferences,
    private val adbClientProvider: () -> AdbClient,
    private val destinationFactory: RecoveryDestinationFactory =
        AndroidSafRecoveryDestinationFactory(context),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : FileRecoveryGateway {
    private val connectMutex = Mutex()

    override suspend fun scanPreset(
        deviceId: String,
        preset: RescuePreset
    ): List<RecoverableFileItem> = withContext(ioDispatcher) {
        val client = ensureConnectedClient(deviceId)
        val entries = client.sync.listRecursive(rootDirs = preset.remoteRoots)
        entries
            .map { entry -> entry.toRecoverableItem(preset.remoteRoots) }
            .sortedByDescending { it.modifiedEpochSeconds }
    }

    override suspend fun fetchThumbnail(deviceId: String, item: RecoverableFileItem): ByteArray? =
        withContext(ioDispatcher) {
            if (item.sizeBytes !in 1L..MAX_THUMB_SOURCE_BYTES) return@withContext null
            val canThumb = item.mediaKind == RecoverableMediaKind.IMAGE ||
                item.mediaKind == RecoverableMediaKind.VIDEO
            if (!canThumb) return@withContext null

            val client = ensureConnectedClient(deviceId)
            when (item.mediaKind) {
                RecoverableMediaKind.IMAGE -> {
                    val bytes = runCatching {
                        client.sync.pullBytes(item.remotePath, MAX_THUMB_SOURCE_BYTES.toInt())
                    }.getOrNull() ?: return@withContext null
                    RecoveryThumbnailCodec.decodeSampledImageBytes(bytes)
                }

                RecoverableMediaKind.VIDEO -> fetchVideoThumbnail(client, item)

                RecoverableMediaKind.DOCUMENT,
                RecoverableMediaKind.OTHER -> null
            }
        }

    override suspend fun pullFile(
        deviceId: String,
        item: RecoverableFileItem,
        destinationTreeUri: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult = withContext(ioDispatcher) {
        val client = ensureConnectedClient(deviceId)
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

    override fun readSavedDestination(): Pair<String, String>? {
        val uri = prefs.recoveryDestinationTreeUri?.takeIf(String::isNotBlank) ?: return null
        val label = prefs.recoveryDestinationLabel?.takeIf(String::isNotBlank) ?: "Selected folder"
        return uri to label
    }

    override fun saveDestination(treeUri: String, displayName: String) {
        prefs.recoveryDestinationTreeUri = treeUri
        prefs.recoveryDestinationLabel = displayName
    }

    private suspend fun ensureConnectedClient(deviceId: String): AdbClient = connectMutex.withLock {
        val device = deviceStore.get(deviceId)
            ?: throw AdbClientException(AdbFailure.NotPaired("Saved device not found"))
        val client = adbClientProvider()
        val current = client.connectedDevice
        if (current != null &&
            matchesDevice(current.transportKind, current.host, current.usbSerialNumber, device)
        ) {
            return@withLock client
        }
        connectForDevice(client, device)
        client
    }

    private suspend fun connectForDevice(client: AdbClient, device: Device) {
        val (host, port) = parseHostPort(device.lastAddress)
        when (device.method) {
            LaunchMethod.ADB_USB -> client.usb.connect(serialOrDeviceName = device.lastAddress)

            LaunchMethod.ADB_WIFI -> {
                if (host != null) client.recordKnownPairedHost(host)
                try {
                    client.connect(host = host, port = port)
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
                    client.connect(host = host, port = port)
                }
            }
        }
    }

    private suspend fun fetchVideoThumbnail(
        client: AdbClient,
        item: RecoverableFileItem
    ): ByteArray? {
        val thumbDir = File(context.cacheDir, "recovery_thumbs").apply { mkdirs() }
        val tempFile = File.createTempFile("thumb_", ".tmp", thumbDir)
        return try {
            FileOutputStream(tempFile).use { fos ->
                client.sync.pull(
                    remotePath = item.remotePath,
                    output = fos,
                    verifySha256 = false
                )
            }
            RecoveryThumbnailCodec.extractVideoFrameJpeg(tempFile)
        } catch (_: AdbClientException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private companion object {
        const val MAX_THUMB_SOURCE_BYTES = 12L * 1024L * 1024L
    }
}

private object RecoveryThumbnailCodec {
    private const val THUMB_TARGET_PX = 180
    private const val THUMB_JPEG_QUALITY = 80

    fun extractVideoFrameJpeg(file: File): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val bitmap = retriever.getFrameAtTime(0L) ?: return null
            val scaled = scaleDownBitmap(bitmap)
            if (scaled !== bitmap) bitmap.recycle()
            compressJpeg(scaled).also { scaled.recycle() }
        } catch (_: RuntimeException) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun decodeSampledImageBytes(rawBytes: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val decoded = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, THUMB_TARGET_PX)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
        } else {
            null
        }
        return decoded?.let { bmp ->
            val scaled = scaleDownBitmap(bmp)
            if (scaled !== bmp) bmp.recycle()
            compressJpeg(scaled).also { scaled.recycle() }
        }
    }

    private fun scaleDownBitmap(bitmap: Bitmap): Bitmap {
        val maxDim = maxOf(bitmap.width, bitmap.height)
        return if (maxDim <= THUMB_TARGET_PX) {
            bitmap
        } else {
            val scale = THUMB_TARGET_PX.toFloat() / maxDim.toFloat()
            val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        }
    }

    private fun compressJpeg(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, THUMB_JPEG_QUALITY, out)
        out.toByteArray()
    }
}

internal fun AdbSyncEntry.toRecoverableItem(roots: List<String>): RecoverableFileItem {
    val matchingRoot = roots
        .map { it.trimEnd('/') }
        .firstOrNull { remotePath.startsWith("$it/") }
    val rootParent = matchingRoot?.substringBeforeLast('/', "") ?: ""
    val relative = if (rootParent.isNotEmpty() && remotePath.startsWith("$rootParent/")) {
        remotePath.removePrefix("$rootParent/")
    } else {
        remotePath.trimStart('/')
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

private fun computeInSampleSize(width: Int, height: Int, targetPx: Int): Int {
    var sample = 1
    while (width / (sample * 2) >= targetPx && height / (sample * 2) >= targetPx) {
        sample *= 2
    }
    return sample
}

private fun matchesDevice(
    transportKind: AdbTransportKind,
    connectedHost: String,
    connectedUsbSerial: String?,
    device: Device
): Boolean = when {
    transportKind == AdbTransportKind.USB && device.method == LaunchMethod.ADB_USB ->
        device.lastAddress.isNullOrBlank() || device.lastAddress == connectedUsbSerial

    transportKind == AdbTransportKind.WIFI && device.method == LaunchMethod.ADB_WIFI -> {
        val (host, _) = parseHostPort(device.lastAddress)
        host != null && host == connectedHost
    }

    else -> false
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
