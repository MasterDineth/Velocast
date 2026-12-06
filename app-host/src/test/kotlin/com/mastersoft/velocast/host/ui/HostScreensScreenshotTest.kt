@file:Suppress("MagicNumber")

package com.mastersoft.velocast.host.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.ui.screens.FirstRunContent
import com.mastersoft.velocast.host.ui.screens.PairingHelperContent
import com.mastersoft.velocast.host.ui.screens.PrepareChecklistContent
import com.mastersoft.velocast.host.ui.viewmodel.FirstRunUiState
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperUiState
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistItemUi
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class HostScreensScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun captureScreen(
        name: String,
        darkTheme: Boolean = false,
        fontScale: Float = 1f,
        width: Dp = 412.dp,
        height: Dp = 915.dp,
        content: @Composable () -> Unit
    ) {
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = fontScale)
            ) {
                VeloCastTheme(darkTheme = darkTheme, reduceMotion = true) {
                    Surface(modifier = Modifier.size(width, height)) {
                        Box { content() }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(filePath = "src/test/snapshots/$name.png")
    }

    @Test
    fun firstRunCard1Light() {
        captureScreen("FirstRun_card1_light") {
            FirstRunContent(
                state = FirstRunUiState(currentPage = 0),
                onPageChanged = {},
                onNext = {},
                onSkip = {},
                onStart = {}
            )
        }
    }

    @Test
    fun firstRunCard3Dark() {
        captureScreen("FirstRun_card3_dark", darkTheme = true) {
            FirstRunContent(
                state = FirstRunUiState(currentPage = 2),
                onPageChanged = {},
                onNext = {},
                onSkip = {},
                onStart = {}
            )
        }
    }

    @Test
    fun prepareInProgressLight() {
        captureScreen("Prepare_inProgress_light") {
            PrepareChecklistContent(
                state = samplePrepareState(allDone = false),
                snackbarHostState = SnackbarHostState(),
                onFixNext = {},
                onFixItem = {},
                onPairViewer = {},
                onContinueToStatus = {}
            )
        }
    }

    @Test
    fun prepareAllDoneLight() {
        captureScreen("Prepare_allDone_light") {
            PrepareChecklistContent(
                state = samplePrepareState(allDone = true),
                snackbarHostState = SnackbarHostState(),
                onFixNext = {},
                onFixItem = {},
                onPairViewer = {},
                onContinueToStatus = {}
            )
        }
    }

    @Test
    fun prepareLargeFont360dp() {
        captureScreen("Prepare_largeFont_360dp", fontScale = 2f, width = 360.dp) {
            PrepareChecklistContent(
                state = samplePrepareState(allDone = false),
                snackbarHostState = SnackbarHostState(),
                onFixNext = {},
                onFixItem = {},
                onPairViewer = {},
                onContinueToStatus = {}
            )
        }
    }

    @Test
    fun pairingHelperWaitingLight() {
        captureScreen("PairingHelper_waiting_light") {
            PairingHelperContent(
                state = PairingHelperUiState(
                    currentStep = 1,
                    isWindowOpen = true,
                    isPaired = false,
                    hasWifi = true
                ),
                snackbarHostState = SnackbarHostState(),
                onBack = {},
                onOpenWirelessDebugging = {},
                onDone = {}
            )
        }
    }

    @Test
    fun pairingHelperCompletedDark() {
        captureScreen("PairingHelper_completed_dark", darkTheme = true) {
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

    private fun samplePrepareState(allDone: Boolean): PrepareChecklistUiState {
        val secondStatus = if (allDone) ChecklistStatus.Done else ChecklistStatus.NeedsAction
        val items = listOf(
            PrepareChecklistItemUi(
                id = ChecklistItemId.DEV_OPTIONS_ENABLED,
                titleRes = R.string.checklist_dev_options_title,
                reasonRes = R.string.checklist_dev_options_reason,
                fixInstructionsRes = R.string.prepare_fix_dev_options,
                status = ChecklistStatus.Done,
                actionLabelRes = null,
                isRequired = true,
                isFocused = false
            ),
            PrepareChecklistItemUi(
                id = ChecklistItemId.WIRELESS_DEBUGGING,
                titleRes = R.string.checklist_wireless_debugging_title,
                reasonRes = R.string.checklist_wireless_debugging_reason,
                fixInstructionsRes = R.string.prepare_fix_wireless_debugging,
                status = secondStatus,
                actionLabelRes = if (allDone) null else R.string.prepare_item_action_fix,
                isRequired = true,
                isFocused = !allDone
            ),
            PrepareChecklistItemUi(
                id = ChecklistItemId.OPTIONAL_LAUNCHER_AVAILABLE,
                titleRes = R.string.checklist_optional_launcher_title,
                reasonRes = R.string.checklist_optional_launcher_reason,
                fixInstructionsRes = R.string.prepare_fix_optional_launcher,
                status = ChecklistStatus.Optional,
                actionLabelRes = R.string.prepare_item_action_open_advanced,
                isRequired = false,
                isFocused = false
            )
        )
        return PrepareChecklistUiState(
            requiredDoneCount = if (allDone) 10 else 6,
            requiredTotalCount = 10,
            progressFraction = if (allDone) 1f else 0.6f,
            items = items,
            nextActionableId = if (allDone) null else ChecklistItemId.WIRELESS_DEBUGGING,
            allRequiredDone = allDone
        )
    }
}
