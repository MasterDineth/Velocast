package com.mastersoft.velocast.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.screens.ConnectingContent
import com.mastersoft.velocast.ui.viewmodel.ConnectingUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ConnectingErrorPanelTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun debuggingOffShowsRetryBesideRescueGuideAndInvokesRetryAction() {
        val triggeredActions = mutableListOf<ErrorFixAction>()
        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ConnectingContent(
                    state = ConnectingUiState(
                        deviceId = "dev-1",
                        deviceName = "Pixel 6a",
                        activeError = ViewerErrorMapper.map(SessionError.DebuggingOff())
                    ),
                    onCancel = {},
                    onErrorFix = { triggeredActions += it },
                    onCopyDiagnostics = {}
                )
            }
        }

        composeRule
            .onNodeWithText("USB or Wireless debugging is off on the host device.")
            .assertIsDisplayed()
        val rescueBounds = composeRule
            .onNodeWithText("Open Rescue guide")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val retryBounds = composeRule
            .onNodeWithText("Retry")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Retry beside Open Rescue guide ($rescueBounds vs $retryBounds)",
            retryBounds.left >= rescueBounds.right
        )
        composeRule
            .onNodeWithText("Connect USB cable")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithText("Retry").performScrollTo().performClick()
        assertEquals(listOf(ErrorFixAction.Retry), triggeredActions)
    }

    @Test
    fun wirelessOffAfterRebootShowsRetryBesideRescueGuide() {
        val triggeredActions = mutableListOf<ErrorFixAction>()
        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ConnectingContent(
                    state = ConnectingUiState(
                        deviceId = "dev-1",
                        deviceName = "Pixel 6a",
                        activeError = ViewerErrorMapper.map(SessionError.WirelessOffAfterReboot())
                    ),
                    onCancel = {},
                    onErrorFix = { triggeredActions += it },
                    onCopyDiagnostics = {}
                )
            }
        }

        composeRule.onNodeWithText("Open Rescue guide").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").assertIsDisplayed()
        composeRule
            .onNodeWithText("Connect USB cable")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithText("Retry").performScrollTo().performClick()
        assertEquals(listOf(ErrorFixAction.Retry), triggeredActions)
    }
}
