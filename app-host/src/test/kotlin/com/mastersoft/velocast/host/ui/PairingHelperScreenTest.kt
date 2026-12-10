package com.mastersoft.velocast.host.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.ui.screens.PairingHelperContent
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class PairingHelperScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `open wireless debugging CTA is shown only on step 3`() {
        var openClicks = 0
        composeRule.setContent {
            VeloCastTheme {
                PairingHelperContent(
                    state = PairingHelperUiState(
                        currentStep = 1,
                        isWindowOpen = true,
                        isPaired = false,
                        hasWifi = true
                    ),
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onOpenWirelessDebugging = { openClicks++ },
                    onDone = {}
                )
            }
        }

        val openWirelessCta = hasText("Open Wireless debugging") and hasClickAction()
        composeRule.onNode(openWirelessCta).assertDoesNotExist()
        composeRule.onNodeWithText("Waiting for viewer…").assertIsDisplayed()

        // Step 1 -> Step 2 via primary Next button
        composeRule.onAllNodes(hasText("Next") and hasClickAction()).onLast().performClick()
        composeRule.waitForIdle()
        composeRule.onNode(openWirelessCta).assertDoesNotExist()

        // Step 2 -> Step 3 via primary Next button
        composeRule.onAllNodes(hasText("Next") and hasClickAction()).onLast().performClick()
        composeRule.waitForIdle()
        composeRule.onNode(openWirelessCta).assertIsDisplayed().performClick()
        assertEquals(1, openClicks)
    }

    @Test
    fun `paired state shows compact paired status pill and Back to Prepare button`() {
        composeRule.setContent {
            VeloCastTheme {
                PairingHelperContent(
                    state = PairingHelperUiState(
                        currentStep = 3,
                        isWindowOpen = false,
                        isPaired = true,
                        hasWifi = true
                    ),
                    snackbarHostState = SnackbarHostState(),
                    onBack = {},
                    onOpenWirelessDebugging = {},
                    onDone = {}
                )
            }
        }

        composeRule.onNodeWithText("Viewer paired").assertIsDisplayed()
        composeRule.onNodeWithText("Back to Prepare").assertIsDisplayed()
        composeRule.onNode(hasText("Open Wireless debugging") and hasClickAction())
            .assertIsDisplayed()
    }
}
