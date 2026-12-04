package com.mastersoft.velocast.screenshot

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.core.content.ContextCompat
import com.mastersoft.velocast.protocol.VideoSize
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Target PNG pixel dimensions resolved from stream `VIDEO_SIZE` (`FUN-11`). */
data class ScreenshotTargetSize(val width: Int, val height: Int)

/** Outcome of capturing and persisting a mirror screenshot on API 26–36. */
sealed interface ScreenshotSaveResult {
    data class Saved(val displayLocation: String) : ScreenshotSaveResult
    data object NeedsLegacyStoragePermission : ScreenshotSaveResult
    data class Failed(val reason: String) : ScreenshotSaveResult
}

/**
 * Pure-logic and platform-isolated screenshot saver supporting API 29–36 (`MediaStore` with
 * `IS_PENDING`) and API 26–28 (`WRITE_EXTERNAL_STORAGE` public Pictures + `MediaScannerConnection`,
 * or app-scoped external Pictures fallback when denied).
 */
class ScreenshotSaver(
    private val sdkInt: Int,
    private val hasLegacyStoragePermission: () -> Boolean,
    private val saveViaMediaStore: (Bitmap, String) -> Boolean,
    private val saveViaLegacyPublicPictures: (Bitmap, String) -> String?,
    private val saveViaAppExternalPictures: (Bitmap, String) -> String?
) {
    fun save(
        bitmap: Bitmap,
        fileName: String,
        allowLegacyPermissionPrompt: Boolean = true
    ): ScreenshotSaveResult = if (sdkInt >= Build.VERSION_CODES.Q) {
        if (saveViaMediaStore(bitmap, fileName)) {
            ScreenshotSaveResult.Saved("${Environment.DIRECTORY_PICTURES}/VeloCast/$fileName")
        } else {
            ScreenshotSaveResult.Failed("MediaStore insert or write failed")
        }
    } else if (hasLegacyStoragePermission()) {
        val path = saveViaLegacyPublicPictures(bitmap, fileName)
        if (path != null) {
            ScreenshotSaveResult.Saved(path)
        } else {
            ScreenshotSaveResult.Failed("Legacy gallery write failed")
        }
    } else if (allowLegacyPermissionPrompt) {
        ScreenshotSaveResult.NeedsLegacyStoragePermission
    } else {
        val fallbackPath = saveViaAppExternalPictures(bitmap, fileName)
        if (fallbackPath != null) {
            ScreenshotSaveResult.Saved(fallbackPath)
        } else {
            ScreenshotSaveResult.Failed("App external Pictures write failed")
        }
    }

    companion object {
        private const val PNG_QUALITY = 100
        private const val SUBDIR_NAME = "VeloCast"

        fun resolveTargetSize(
            videoSize: VideoSize?,
            viewWidth: Int,
            viewHeight: Int
        ): ScreenshotTargetSize? {
            val resolvedW = videoSize?.streamWidth?.takeIf { it > 0 } ?: viewWidth
            val resolvedH = videoSize?.streamHeight?.takeIf { it > 0 } ?: viewHeight
            return if (resolvedW > 0 && resolvedH > 0) {
                ScreenshotTargetSize(resolvedW, resolvedH)
            } else {
                null
            }
        }

        fun forContext(context: Context): ScreenshotSaver {
            val appContext = context.applicationContext
            return ScreenshotSaver(
                sdkInt = Build.VERSION.SDK_INT,
                hasLegacyStoragePermission = {
                    ContextCompat.checkSelfPermission(
                        appContext,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ) == PackageManager.PERMISSION_GRANTED
                },
                saveViaMediaStore = { bitmap, name ->
                    writeToMediaStore(appContext, bitmap, name)
                },
                saveViaLegacyPublicPictures = { bitmap, name ->
                    writeToLegacyPublicPictures(appContext, bitmap, name)
                },
                saveViaAppExternalPictures = { bitmap, name ->
                    writeToAppExternalPictures(appContext, bitmap, name)
                }
            )
        }

        private fun writeToMediaStore(context: Context, bitmap: Bitmap, fileName: String): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/$SUBDIR_NAME"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            return if (uri == null) {
                false
            } else {
                try {
                    val wrote = resolver.openOutputStream(uri)?.use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
                    } ?: false
                    if (wrote) {
                        val doneValues = ContentValues().apply {
                            put(MediaStore.Images.Media.IS_PENDING, 0)
                        }
                        resolver.update(uri, doneValues, null, null)
                    } else {
                        resolver.delete(uri, null, null)
                    }
                    wrote
                } catch (_: IOException) {
                    resolver.delete(uri, null, null)
                    false
                } catch (_: SecurityException) {
                    resolver.delete(uri, null, null)
                    false
                }
            }
        }

        @Suppress("DEPRECATION")
        private fun writeToLegacyPublicPictures(
            context: Context,
            bitmap: Bitmap,
            fileName: String
        ): String? {
            val picturesRoot =
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val dir = File(picturesRoot, SUBDIR_NAME)
            return writePngFile(dir, fileName, bitmap)?.also { savedPath ->
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(savedPath),
                    arrayOf("image/png"),
                    null
                )
            }
        }

        private fun writeToAppExternalPictures(
            context: Context,
            bitmap: Bitmap,
            fileName: String
        ): String? {
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                ?: context.filesDir
            val dir = File(baseDir, SUBDIR_NAME)
            return writePngFile(dir, fileName, bitmap)
        }

        private fun writePngFile(dir: File, fileName: String, bitmap: Bitmap): String? = try {
            if (!dir.exists() && !dir.mkdirs()) {
                null
            } else {
                val target = File(dir, fileName)
                val compressed = FileOutputStream(target).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
                }
                if (compressed) target.absolutePath else null
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}

/**
 * Captures the mirror [SurfaceView]'s bound decoder surface at full stream resolution (`VIDEO_SIZE`)
 * via [PixelCopy.request] on `surfaceView.holder.surface` (`FUN-11`).
 */
class MirrorScreenshotCapturer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val saver: ScreenshotSaver = ScreenshotSaver.forContext(context),
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
) {
    private var pendingRetryBitmap: Bitmap? = null

    fun capture(
        surfaceView: SurfaceView?,
        videoSize: VideoSize?,
        onResult: (ScreenshotSaveResult) -> Unit
    ) {
        val view = surfaceView
        val surface = view?.holder?.surface
        if (view == null || surface == null || !surface.isValid) {
            onResult(ScreenshotSaveResult.Failed("Mirror surface not ready"))
            return
        }
        val targetSize = ScreenshotSaver.resolveTargetSize(videoSize, view.width, view.height)
        if (targetSize == null) {
            onResult(ScreenshotSaveResult.Failed("Stream dimensions unavailable"))
            return
        }
        val bitmap = Bitmap.createBitmap(
            targetSize.width,
            targetSize.height,
            Bitmap.Config.ARGB_8888
        )
        try {
            PixelCopy.request(
                surface,
                bitmap,
                { copyResult ->
                    if (copyResult == PixelCopy.SUCCESS) {
                        saveCapturedBitmap(
                            bitmap = bitmap,
                            allowLegacyPermissionPrompt = true,
                            onResult = onResult
                        )
                    } else {
                        bitmap.recycle()
                        onResult(ScreenshotSaveResult.Failed("PixelCopy failed ($copyResult)"))
                    }
                },
                mainHandler
            )
        } catch (e: IllegalArgumentException) {
            bitmap.recycle()
            onResult(ScreenshotSaveResult.Failed(e.message ?: "Capture error"))
        } catch (e: IllegalStateException) {
            bitmap.recycle()
            onResult(ScreenshotSaveResult.Failed(e.message ?: "Capture error"))
        }
    }

    fun onLegacyStoragePermissionResult(onResult: (ScreenshotSaveResult) -> Unit) {
        val bitmap = pendingRetryBitmap ?: return
        pendingRetryBitmap = null
        saveCapturedBitmap(
            bitmap = bitmap,
            allowLegacyPermissionPrompt = false,
            onResult = onResult
        )
    }

    fun dispose() {
        pendingRetryBitmap?.recycle()
        pendingRetryBitmap = null
    }

    private fun saveCapturedBitmap(
        bitmap: Bitmap,
        allowLegacyPermissionPrompt: Boolean,
        onResult: (ScreenshotSaveResult) -> Unit
    ) {
        val fileName = "VeloCast_${System.currentTimeMillis()}.png"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                saver.save(
                    bitmap = bitmap,
                    fileName = fileName,
                    allowLegacyPermissionPrompt = allowLegacyPermissionPrompt
                )
            }
            if (result is ScreenshotSaveResult.NeedsLegacyStoragePermission) {
                pendingRetryBitmap?.recycle()
                pendingRetryBitmap = bitmap
            } else {
                bitmap.recycle()
            }
            onResult(result)
        }
    }
}
