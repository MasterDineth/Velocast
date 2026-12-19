@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.components.ChecklistRow
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.designsystem.components.ChoiceOption
import com.mastersoft.velocast.designsystem.components.ChoiceRow
import com.mastersoft.velocast.designsystem.components.DeviceCard
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.DiagnosticsLog
import com.mastersoft.velocast.designsystem.components.EmptyState
import com.mastersoft.velocast.designsystem.components.ErrorPanel
import com.mastersoft.velocast.designsystem.components.Hud
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.designsystem.components.PinPad
import com.mastersoft.velocast.designsystem.components.ProgressStepItem
import com.mastersoft.velocast.designsystem.components.ProgressSteps
import com.mastersoft.velocast.designsystem.components.StatusChip
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.components.StepState
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.designsystem.components.ToolboxSheet
import com.mastersoft.velocast.designsystem.components.applySecureWindowFlag
import com.mastersoft.velocast.designsystem.components.restoreSecureWindowFlag
import com.mastersoft.velocast.designsystem.theme.DarkVeloCastColorScheme
import com.mastersoft.velocast.designsystem.theme.LightVeloCastColorScheme
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccessibilitySemanticsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allInteractiveElementsMeetTouchTargetAndLabelRules() {
        var activeSlot by mutableIntStateOf(0)
        val slots = sampleComponentSlots()
        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    slots[activeSlot]()
                }
            }
        }

        var totalInteractiveCount = 0
        slots.indices.forEach { index ->
            activeSlot = index
            composeRule.waitForIdle()
            val clickableNodes = composeRule.onAllNodes(
                SemanticsMatcher("Has OnClick action") { node ->
                    node.config.contains(SemanticsActions.OnClick)
                },
                useUnmergedTree = false
            ).fetchSemanticsNodes()
            totalInteractiveCount += clickableNodes.size

            with(composeRule.density) {
                clickableNodes.forEach { node ->
                    val widthDp = node.boundsInRoot.width.toDp()
                    val heightDp = node.boundsInRoot.height.toDp()
                    assertTrue(
                        "Slot $index width $widthDp < 48.dp (${node.config})",
                        widthDp >= 47.9.dp
                    )
                    assertTrue(
                        "Slot $index height $heightDp < 48.dp (${node.config})",
                        heightDp >= 47.9.dp
                    )
                    val text = node.config.getOrNull(SemanticsProperties.Text)
                        ?.joinToString("") { it.text }
                        .orEmpty()
                    val desc = node.config.getOrNull(SemanticsProperties.ContentDescription)
                        ?.joinToString("")
                        .orEmpty()
                    assertTrue(
                        "Slot $index node must have label or contentDescription",
                        text.isNotBlank() || desc.isNotBlank()
                    )
                }
            }
        }
        assertTrue("Expected interactive nodes across slots", totalInteractiveCount >= 20)
    }

    @Test
    fun deviceCardExposesStatusStateAndOverflowMenu() {
        var renamed = false
        composeRule.setContent {
            VeloCastTheme {
                DeviceCard(
                    deviceName = "Pixel 6a",
                    modelName = "Pixel 6a",
                    lastSeenText = "Just now",
                    status = DeviceStatus.Ready,
                    primaryActionLabel = "Connect",
                    onPrimaryAction = {},
                    onRename = { renamed = true },
                    onDetails = {},
                    onForget = {}
                )
            }
        }
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Ready")
        ).assertExists()
        composeRule.onNodeWithContentDescription("More options for Pixel 6a").performClick()
        composeRule.onNodeWithText("Rename").performClick()
        assertTrue(renamed)
    }

    @Test
    fun stepIndicatorAndChecklistRowSemantics() {
        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                Column {
                    StepIndicator(currentStep = 2, totalSteps = 4)
                    ChecklistRow(
                        title = "USB debugging",
                        reason = "Turn on USB debugging.",
                        status = ChecklistStatus.NeedsAction,
                        fixInstructions = "Open Developer options and enable USB debugging."
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription("Step 2 of 4").assertIsDisplayed()
        composeRule.onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "Needs action, collapsed"
            )
        ).assertExists()
        composeRule.onNodeWithText("USB debugging").performClick()
        composeRule.onNodeWithText("Open Developer options and enable USB debugging.")
            .assertIsDisplayed()
        composeRule.onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "Needs action, expanded"
            )
        ).assertExists()
    }

    @Test
    fun errorPanelExpandsDetailsAndInvokesCallbacks() {
        var fixed = false
        var retried = false
        var copied = false
        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ErrorPanel(
                    causeMessage = "The two phones are on different Wi-Fi networks.",
                    fixLabel = "Open Rescue guide",
                    onFixClick = { fixed = true },
                    companionActionLabel = "Retry",
                    onCompanionAction = { retried = true },
                    onCopyDiagnostics = { copied = true },
                    details = "Subnet 192.168.1.x vs 10.0.0.x"
                )
            }
        }
        composeRule.onNodeWithText("Details").performClick()
        composeRule.onNodeWithText("Subnet 192.168.1.x vs 10.0.0.x").assertIsDisplayed()
        composeRule.onNodeWithText("Open Rescue guide").performClick()
        composeRule.onNodeWithText("Retry").performClick()
        composeRule.onNodeWithText("Copy diagnostics").performClick()
        assertTrue(fixed)
        assertTrue(retried)
        assertTrue(copied)
    }

    @Test
    fun pinPadAppliesSecureFlagAndNeverExposesEnteredDigits() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val window = activity.window
        assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        val wasSecure = applySecureWindowFlag(window)
        assertFalse(wasSecure)
        assertTrue((window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)
        restoreSecureWindowFlag(window, wasSecure)
        assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)

        composeRule.setContent {
            VeloCastTheme {
                PinPad(
                    enteredLength = 2,
                    maxLength = 6,
                    onDigitClick = {},
                    onBackspaceClick = {},
                    onConfirmClick = {},
                    secureWindow = false
                )
            }
        }
        composeRule.onNodeWithContentDescription("2 of 6 digits entered").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Digit 5").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Delete last digit").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Confirm PIN").assertIsDisplayed()
    }

    @Test
    fun hudVisibilityAndToolboxPositionPersistence() {
        var hudVisible by mutableStateOf(false)
        var recordedOffset: IntOffset? = null
        var lastAction: ToolboxAction? = null

        composeRule.setContent {
            VeloCastTheme {
                Column {
                    Hud(latencyMs = 42, bitrateMbps = 12.0f, visible = hudVisible)
                    ToolboxSheet(
                        savedOffset = IntOffset(12, 24),
                        onOffsetChange = { recordedOffset = it },
                        onAction = { lastAction = it }
                    )
                }
            }
        }
        composeRule.onNodeWithText("0 FPS · 12.00 Mbps · 42 ms").assertDoesNotExist()
        hudVisible = true
        composeRule.onNodeWithText("0 FPS · 12.00 Mbps · 42 ms").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Wake").performClick()
        assertEquals(ToolboxAction.Wake, lastAction)
        assertEquals(IntOffset(12, 24), recordedOffset)
    }

    @Test
    fun toolboxDockSupportsCollapseExpandVolumeActionsAndActionFiltering() {
        var expanded by mutableStateOf(false)
        val clicked = mutableListOf<ToolboxAction>()

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ToolboxSheet(
                    expanded = expanded,
                    onExpandedChange = { expanded = it },
                    visibleActions = setOf(
                        ToolboxAction.Back,
                        ToolboxAction.VolumeDown,
                        ToolboxAction.VolumeUp
                    ),
                    showStatusDot = true,
                    onAction = { clicked += it },
                    onDisconnect = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("Toggle mirror controls")
            .assertIsDisplayed()
            .performClick()
        assertTrue(expanded)

        composeRule.onNodeWithContentDescription("Volume up").performClick()
        composeRule.onNodeWithContentDescription("Volume down").performClick()
        composeRule.onNodeWithContentDescription("Wake").assertDoesNotExist()
        assertEquals(listOf(ToolboxAction.VolumeUp, ToolboxAction.VolumeDown), clicked)

        composeRule.onNodeWithContentDescription("Collapse controls").performClick()
        assertFalse(expanded)
    }

    @Test
    fun toolboxRecordActionExposesRecordingStateAndCollapsedHandleIndicator() {
        var expanded by mutableStateOf(true)
        var recording by mutableStateOf(false)
        val clicked = mutableListOf<ToolboxAction>()

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ToolboxSheet(
                    expanded = expanded,
                    onExpandedChange = { expanded = it },
                    isRecording = recording,
                    showStatusDot = true,
                    onAction = { clicked += it },
                    onDisconnect = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("Record screen").assertIsDisplayed()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not recording")
        ).assertExists()
        composeRule.onNodeWithContentDescription("Record screen").performClick()
        assertEquals(listOf(ToolboxAction.Record), clicked)

        recording = true
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Stop recording").assertIsDisplayed()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Recording")
        ).assertExists()

        expanded = false
        composeRule.waitForIdle()
        composeRule.onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "Collapsed, recording"
            )
        ).assertExists()
    }

    @Test
    fun dynamicColorDefaultsToEnabledAndFallsBackOnRobolectric() {
        var lightPrimary: androidx.compose.ui.graphics.Color? = null
        var darkPrimary: androidx.compose.ui.graphics.Color? = null
        composeRule.setContent {
            VeloCastTheme(darkTheme = false) {
                lightPrimary = androidx.compose.material3.MaterialTheme.colorScheme.primary
            }
            VeloCastTheme(darkTheme = true) {
                darkPrimary = androidx.compose.material3.MaterialTheme.colorScheme.primary
            }
        }
        composeRule.waitForIdle()
        assertEquals(LightVeloCastColorScheme.primary, lightPrimary)
        assertEquals(DarkVeloCastColorScheme.primary, darkPrimary)
    }

    private fun sampleComponentSlots(): List<@Composable () -> Unit> =
        primaryComponentSlots() + secondaryComponentSlots()

    private fun primaryComponentSlots(): List<@Composable () -> Unit> = listOf(
        { StatusChip(status = DeviceStatus.Ready) },
        {
            DeviceCard(
                deviceName = "Old Phone",
                modelName = "Pixel 6a",
                lastSeenText = "2m ago",
                status = DeviceStatus.NeedsAttention,
                primaryActionLabel = "Connect",
                onPrimaryAction = {},
                onRename = {},
                onDetails = {},
                onForget = {}
            )
        },
        { StepIndicator(currentStep = 2, totalSteps = 4, numbered = true) },
        {
            ChecklistRow(
                title = "Wireless debugging",
                reason = "Needed for Wi-Fi mirroring.",
                status = ChecklistStatus.NeedsAction,
                fixInstructions = "Enable Wireless debugging.",
                actionLabel = "Fix",
                onActionClick = {}
            )
        },
        {
            ProgressSteps(
                steps = listOf(
                    ProgressStepItem("Found", StepState.Done),
                    ProgressStepItem("Connecting", StepState.Current),
                    ProgressStepItem("Wake", StepState.Pending)
                )
            )
        },
        {
            ErrorPanel(
                causeMessage = "Connection lost.",
                fixLabel = "Retry now",
                onFixClick = {},
                onCopyDiagnostics = {},
                details = "Timeout"
            )
        }
    )

    private fun secondaryComponentSlots(): List<@Composable () -> Unit> = listOf(
        {
            ToggleRow(
                title = "Keep awake",
                supportingText = "While charging",
                checked = true,
                onCheckedChange = {}
            )
        },
        {
            ChoiceRow(
                title = "Quality",
                options = listOf(ChoiceOption("auto", "Auto"), ChoiceOption("max", "Max")),
                selectedValue = "auto",
                onSelect = {}
            )
        },
        {
            EmptyState(
                message = "Add your old phone to get started.",
                actionLabel = "Add old phone",
                onActionClick = {}
            )
        },
        {
            DiagnosticsLog(
                entries = listOf(DiagnosticLogEntry("1", "12:00", LogLevel.Info, "Connected")),
                onCopy = {},
                onShare = {}
            )
        },
        {
            PinPad(
                enteredLength = 4,
                maxLength = 6,
                onDigitClick = {},
                onBackspaceClick = {},
                onConfirmClick = {},
                secureWindow = false
            )
        },
        { Hud(latencyMs = 42, bitrateMbps = 12.0f, visible = true) },
        { ToolboxSheet(onAction = {}, expanded = false, showStatusDot = true) },
        { ToolboxSheet(onAction = {}, expanded = false, isRecording = true, showStatusDot = true) },
        {
            ToolboxSheet(onAction = {
            }, isRecording = true, onDisconnect = {}, onExpandedChange = {})
        }
    )
}
