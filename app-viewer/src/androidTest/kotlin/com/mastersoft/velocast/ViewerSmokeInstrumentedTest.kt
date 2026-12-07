package com.mastersoft.velocast

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mastersoft.velocast.debug.DebugFakeSessionLauncher
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith

/**
 * Instrumentation smoke test launching `:app-viewer`, adding a fake old phone through the debug-only
 * [DebugFakeSessionLauncher], connecting, reaching the Mirror viewer screen, and disconnecting.
 */
@RunWith(AndroidJUnit4::class)
class ViewerSmokeInstrumentedTest {
    @get:Rule(order = 0)
    val fakeLauncherRule = object : TestWatcher() {
        private var app: VeloCastViewerApplication? = null

        override fun starting(description: Description) {
            val targetApp = InstrumentationRegistry.getInstrumentation()
                .targetContext
                .applicationContext as VeloCastViewerApplication
            targetApp.prefs.onboardingCompleted = true
            targetApp.prefs.autoConnectEnabled = false
            DebugFakeSessionLauncher.install(targetApp)
            app = targetApp
        }

        override fun finished(description: Description) {
            app?.let { DebugFakeSessionLauncher.reset(it) }
        }
    }

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ConnectActivity>()

    @Test
    fun launchAddFakeDeviceAndReachMirrorViewerScreen() {
        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText(DebugFakeSessionLauncher.FAKE_DEVICE_NAME) ||
                hasNodeWithText("Skip")
        }

        if (hasNodeWithText("Skip")) {
            composeRule.onNodeWithText("Skip").performClick()
        }

        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText(DebugFakeSessionLauncher.FAKE_DEVICE_NAME)
        }

        composeRule.onNodeWithText("Connect").performClick()

        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithContentDescription(CONTROLS_DESCRIPTION)
        }

        composeRule.onNodeWithContentDescription(CONTROLS_DESCRIPTION)
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Screenshot").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Disconnect").performClick()

        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText(DebugFakeSessionLauncher.FAKE_DEVICE_NAME)
        }
    }

    private fun hasNodeWithText(text: String): Boolean = runCatching {
        composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }.getOrDefault(false)

    private fun hasNodeWithContentDescription(description: String): Boolean = runCatching {
        composeRule.onAllNodesWithContentDescription(description)
            .fetchSemanticsNodes()
            .isNotEmpty()
    }.getOrDefault(false)

    private companion object {
        const val WAIT_TIMEOUT_MS = 10_000L
        const val CONTROLS_DESCRIPTION = "Toggle mirror controls toolbox"
    }
}
