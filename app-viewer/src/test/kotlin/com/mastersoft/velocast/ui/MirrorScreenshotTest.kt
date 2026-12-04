@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import android.graphics.Bitmap
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.VideoSize
import com.mastersoft.velocast.screenshot.ScreenshotSaveResult
import com.mastersoft.velocast.screenshot.ScreenshotSaver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MirrorScreenshotTest {
    @Test
    fun `resolveTargetSize prefers VIDEO_SIZE stream dimensions over view dimensions`() {
        val videoSize = VideoSize(
            streamWidth = 1080,
            streamHeight = 2400,
            display = DisplayGeometry(1080, 2400, 0)
        )
        val resolved = ScreenshotSaver.resolveTargetSize(
            videoSize = videoSize,
            viewWidth = 412,
            viewHeight = 915
        )
        assertEquals(1080, resolved?.width)
        assertEquals(2400, resolved?.height)
    }

    @Test
    fun `api 29 to 36 saves via MediaStore without requesting legacy storage permission`() {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        var mediaStoreCalled = false
        val saver = ScreenshotSaver(
            sdkInt = 36,
            hasLegacyStoragePermission = { false },
            saveViaMediaStore = { _, _ ->
                mediaStoreCalled = true
                true
            },
            saveViaLegacyPublicPictures = { _, _ -> null },
            saveViaAppExternalPictures = { _, _ -> null }
        )

        val result = saver.save(bitmap, "VeloCast_test.png")
        bitmap.recycle()

        assertTrue(mediaStoreCalled)
        assertTrue(result is ScreenshotSaveResult.Saved)
    }

    @Test
    fun `api 26 to 28 requests permission first then falls back to app external Pictures`() {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val saver = ScreenshotSaver(
            sdkInt = 28,
            hasLegacyStoragePermission = { false },
            saveViaMediaStore = { _, _ -> false },
            saveViaLegacyPublicPictures = { _, _ -> null },
            saveViaAppExternalPictures = { _, name -> "/app/Pictures/VeloCast/$name" }
        )

        val firstAttempt = saver.save(
            bitmap = bitmap,
            fileName = "VeloCast_28.png",
            allowLegacyPermissionPrompt = true
        )
        assertEquals(ScreenshotSaveResult.NeedsLegacyStoragePermission, firstAttempt)

        val fallbackAttempt = saver.save(
            bitmap = bitmap,
            fileName = "VeloCast_28.png",
            allowLegacyPermissionPrompt = false
        )
        bitmap.recycle()
        assertEquals(
            ScreenshotSaveResult.Saved("/app/Pictures/VeloCast/VeloCast_28.png"),
            fallbackAttempt
        )
    }
}
