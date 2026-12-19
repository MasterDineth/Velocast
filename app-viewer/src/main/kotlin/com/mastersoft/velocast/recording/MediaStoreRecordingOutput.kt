package com.mastersoft.velocast.recording

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.mastersoft.velocast.client.AndroidMediaMuxerBackend
import com.mastersoft.velocast.client.MuxerBackend
import com.mastersoft.velocast.client.RecordingOutputTarget
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Scoped-storage MP4 output target for [com.mastersoft.velocast.client.SessionRecorder] (`S18C`).
 *
 * Requires zero runtime storage permissions:
 * - API 29+ (Android 10–16): writes into `Movies/<subfolder>` via `MediaStore.Video` (`IS_PENDING`).
 * - API 26–28: writes into `getExternalFilesDir(DIRECTORY_MOVIES)/<subfolder>` and exposes a
 *   `FileProvider` content URI (falling back to a file URI if provider lookup fails in unit tests).
 */
object MediaStoreRecordingOutput {
    const val DEFAULT_SUBFOLDER = "VeloCast"
    private const val MAX_SUBFOLDER_LENGTH = 48
    private const val MOVIES_PREFIX_LOWER = "movies"
    private const val MIME_TYPE_MP4 = "video/mp4"
    private const val FILE_PREFIX = "VeloCast_"
    private const val FILE_SUFFIX = ".mp4"
    private const val PROVIDER_AUTHORITY_SUFFIX = ".fileprovider"
    private const val ALLOWED_SUBFOLDER_SYMBOLS = " _-"
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    /**
     * Sanitizes a user-supplied subfolder name to a single safe folder segment under `Movies/`.
     * Strips path separators, `..` traversal, leading `Movies/` prefix, and special characters,
     * falling back to [DEFAULT_SUBFOLDER] (`"VeloCast"`) when blank.
     */
    fun sanitizeSubfolder(raw: String?): String {
        val segments = raw.orEmpty()
            .split('/', '\\')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
        val withoutMoviesRoot = if (segments.size > 1 &&
            segments.first().lowercase(Locale.ROOT) == MOVIES_PREFIX_LOWER
        ) {
            segments.drop(1)
        } else {
            segments
        }
        val joined = withoutMoviesRoot.joinToString(" ")
        val filtered = buildString(joined.length) {
            for (ch in joined) {
                if (ch.isLetterOrDigit() || ch in ALLOWED_SUBFOLDER_SYMBOLS) {
                    append(ch)
                }
            }
        }
            .replace(WHITESPACE_REGEX, " ")
            .trim(' ', '-', '_')
            .take(MAX_SUBFOLDER_LENGTH)
            .trim()
        return filtered.ifEmpty { DEFAULT_SUBFOLDER }
    }

    /** Formats the user-visible `Movies/<subfolder>` relative directory path. */
    fun buildRelativePath(subfolder: String = DEFAULT_SUBFOLDER): String =
        "${Environment.DIRECTORY_MOVIES}/${sanitizeSubfolder(subfolder)}"

    /** Builds a timestamped, device-neutral MP4 display filename (`VeloCast_yyyyMMdd_HHmmss.mp4`). */
    fun buildFileName(
        epochMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val formatted = TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(epochMillis).atZone(zoneId))
        return "$FILE_PREFIX$formatted$FILE_SUFFIX"
    }

    /** Creates an API-appropriate [RecordingOutputTarget] under `Movies/<subfolder>`. */
    fun create(
        context: Context,
        subfolder: String = DEFAULT_SUBFOLDER,
        epochMillis: Long = System.currentTimeMillis(),
        sdkInt: Int = Build.VERSION.SDK_INT
    ): RecordingOutputTarget {
        val appContext = context.applicationContext
        val safeSubfolder = sanitizeSubfolder(subfolder)
        val fileName = buildFileName(epochMillis)
        return if (sdkInt >= Build.VERSION_CODES.Q) {
            ScopedMediaStoreRecordingTarget(
                resolver = appContext.contentResolver,
                displayName = fileName,
                subfolder = safeSubfolder,
                sdkInt = sdkInt
            )
        } else {
            AppExternalFileRecordingTarget(
                context = appContext,
                displayName = fileName,
                subfolder = safeSubfolder,
                sdkInt = sdkInt
            )
        }
    }

    private class ScopedMediaStoreRecordingTarget(
        private val resolver: ContentResolver,
        override val displayName: String,
        private val subfolder: String,
        private val sdkInt: Int
    ) : RecordingOutputTarget {
        @Volatile
        private var pendingUri: Uri? = null

        @Volatile
        private var pfd: ParcelFileDescriptor? = null

        override val uriString: String
            get() = pendingUri?.toString().orEmpty()

        override fun openMuxer(): MuxerBackend {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, MIME_TYPE_MP4)
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/$subfolder"
                )
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Could not create MediaStore entry for $displayName")
            pendingUri = uri
            return openBackendForUri(uri)
        }

        private fun openBackendForUri(uri: Uri): MuxerBackend {
            val descriptor = resolver.openFileDescriptor(uri, "rw")
            if (descriptor == null) {
                discard()
                throw IOException("Could not open MediaStore file descriptor")
            }
            pfd = descriptor
            return createMuxerOrDiscard(descriptor)
        }

        private fun createMuxerOrDiscard(descriptor: ParcelFileDescriptor): MuxerBackend = try {
            AndroidMediaMuxerBackend(
                fd = descriptor.fileDescriptor,
                sdkInt = sdkInt,
                onClose = ::closeDescriptorQuietly
            )
        } catch (e: IOException) {
            discard()
            throw e
        } catch (e: IllegalArgumentException) {
            discard()
            throw e
        }

        override fun commit() {
            closeDescriptorQuietly()
            val uri = pendingUri ?: return
            val doneValues = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)
        }

        override fun discard() {
            closeDescriptorQuietly()
            val uri = pendingUri ?: return
            pendingUri = null
            try {
                resolver.delete(uri, null, null)
            } catch (_: SecurityException) {
                // Best-effort cleanup of pending row.
            } catch (_: IllegalArgumentException) {
                // Best-effort cleanup of pending row.
            }
        }

        private fun closeDescriptorQuietly() {
            val active = pfd ?: return
            pfd = null
            try {
                active.close()
            } catch (_: IOException) {
                // Best-effort close.
            }
        }
    }

    private class AppExternalFileRecordingTarget(
        private val context: Context,
        override val displayName: String,
        private val subfolder: String,
        private val sdkInt: Int
    ) : RecordingOutputTarget {
        private val file: File by lazy {
            val moviesRoot = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: File(context.filesDir, Environment.DIRECTORY_MOVIES)
            File(File(moviesRoot, subfolder), displayName)
        }

        override val uriString: String
            get() = try {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}$PROVIDER_AUTHORITY_SUFFIX",
                    file
                ).toString()
            } catch (_: IllegalArgumentException) {
                Uri.fromFile(file).toString()
            }

        override fun openMuxer(): MuxerBackend {
            val dir = file.parentFile
            if (dir != null && !dir.exists() && !dir.mkdirs()) {
                throw IOException("Could not create recordings directory")
            }
            return AndroidMediaMuxerBackend(outputPath = file.absolutePath, sdkInt = sdkInt)
        }

        override fun commit() = Unit

        override fun discard() {
            if (file.exists()) {
                file.delete()
            }
        }
    }
}
