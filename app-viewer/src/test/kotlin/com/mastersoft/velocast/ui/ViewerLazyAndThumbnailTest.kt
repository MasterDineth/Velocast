@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.screens.RescueGuideContent
import com.mastersoft.velocast.ui.screens.SettingsContent
import com.mastersoft.velocast.ui.screens.rememberDecodedBitmap
import com.mastersoft.velocast.ui.viewmodel.RescueGuideUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.ThumbnailBytes
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ViewerLazyAndThumbnailTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rescueGuideLazyColumnScrollsToOffScreenItems() {
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    Box {
                        RescueGuideContent(
                            state = RescueGuideUiState(),
                            onAnswerYes = {},
                            onAnswerNo = {},
                            onStepBack = {},
                            onResetFlow = {},
                            onPairWithUsb = {},
                            onOpenAddDevice = {},
                            onOpenDevices = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasText("Pair with USB cable"))
        composeRule.onNodeWithText("Pair with USB cable").assertIsDisplayed()
    }

    @Test
    fun settingsLazyColumnScrollsToOffScreenSections() {
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    Box {
                        SettingsContent(
                            state = SettingsUiState(),
                            onPreferenceAction = {},
                            onUnlockAction = {},
                            onRequestRevoke = {},
                            onConfirmRevoke = {},
                            onOpenPrivacyAndLicences = {},
                            onReopenOnboarding = {},
                            onOpenDiagnostics = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasText("Privacy & licences"))
        composeRule.onNodeWithText("Privacy & licences").assertIsDisplayed()
    }

    @Test
    fun rememberDecodedBitmapDecodesAsyncAndCachesInMemory() {
        val pngBytes = ByteArrayOutputStream().use { out ->
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        val showSecond = mutableStateOf(false)
        var nullResult: ImageBitmap? = null
        var emptyResult: ImageBitmap? = null
        var firstResult: ImageBitmap? = null
        var secondInitialResult: ImageBitmap? = null

        composeRule.setContent {
            nullResult = rememberDecodedBitmap(null)
            emptyResult = rememberDecodedBitmap(ThumbnailBytes(ByteArray(0)))
            firstResult = rememberDecodedBitmap(ThumbnailBytes(pngBytes))
            if (showSecond.value) {
                secondInitialResult = rememberDecodedBitmap(ThumbnailBytes(pngBytes.copyOf()))
            }
        }

        composeRule.waitUntil(timeoutMillis = 3_000) { firstResult != null }
        assertNull(nullResult)
        assertNull(emptyResult)
        assertNotNull(firstResult)

        // With the bitmap already in the in-memory LruCache, a second composition with equal
        // bytes receives the exact cached ImageBitmap instance without re-decoding.
        showSecond.value = true
        composeRule.waitForIdle()
        assertSame(firstResult, secondInitialResult)
    }
}
