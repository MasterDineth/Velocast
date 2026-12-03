@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import com.mastersoft.velocast.designsystem.components.ToolboxSheet
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rXA-w360dp-h800dp")
class PseudoLocaleClippingTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pseudoLocaleRendersEveryComponentWithoutHorizontalClipping() {
        var readyPseudoLabel = ""
        var activeIndex by mutableIntStateOf(0)
        val components = pseudoLocaleComponents()

        composeRule.setContent {
            readyPseudoLabel = stringResource(R.string.vc_status_ready)
            VeloCastTheme(reduceMotion = true) {
                Surface(modifier = Modifier.width(360.dp)) {
                    Box(modifier = Modifier.padding(Spacing.md)) {
                        components[activeIndex]()
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Expected en-XA pseudo-localized string, got: $readyPseudoLabel",
            readyPseudoLabel != "Ready" && readyPseudoLabel.contains('[')
        )

        val maxWidthPx = with(composeRule.density) { 360.dp.toPx() } + 1f
        components.indices.forEach { index ->
            activeIndex = index
            composeRule.waitForIdle()

            val textNodes = composeRule.onAllNodes(
                SemanticsMatcher("Has text") { it.config.contains(SemanticsProperties.Text) },
                useUnmergedTree = true
            ).fetchSemanticsNodes()

            textNodes.forEach { node ->
                val bounds = node.boundsInRoot
                val label = node.config.getOrNull(SemanticsProperties.Text)
                    ?.joinToString("") { it.text }
                    .orEmpty()
                assertTrue("Component $index text '$label' collapsed width", bounds.width > 0f)
                assertTrue("Component $index text '$label' collapsed height", bounds.height > 0f)
                assertTrue(
                    "Component $index text '$label' clipped (right=${bounds.right}, max=$maxWidthPx)",
                    bounds.right <= maxWidthPx && bounds.left >= -1f
                )
            }
        }
    }

    private fun pseudoLocaleComponents(): List<@Composable () -> Unit> =
        primaryPseudoLocaleComponents() + secondaryPseudoLocaleComponents()

    private fun primaryPseudoLocaleComponents(): List<@Composable () -> Unit> = listOf(
        { StatusChip(status = DeviceStatus.NeedsAttention) },
        {
            DeviceCard(
                deviceName = "Pixel 6a",
                modelName = "Google Pixel 6a",
                lastSeenText = "2 min ago",
                status = DeviceStatus.NeedsAttention,
                fixHint = "Turn on Wireless debugging.",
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
                title = "Keep authorisation",
                reason = "Prevent 7-day expiry.",
                status = ChecklistStatus.NeedsAction,
                fixInstructions = "Enable Disable adb authorisation timeout.",
                actionLabel = "Fix",
                onActionClick = {},
                initiallyExpanded = true
            )
        },
        {
            ProgressSteps(
                steps = listOf(
                    ProgressStepItem("Found", StepState.Done),
                    ProgressStepItem("Authenticated", StepState.Current),
                    ProgressStepItem("Waking screen", StepState.Pending)
                )
            )
        },
        {
            ErrorPanel(
                causeMessage = "The two phones are on different Wi-Fi networks.",
                fixLabel = "Retry",
                onFixClick = {},
                onCopyDiagnostics = {},
                details = "Subnet mismatch",
                initiallyExpanded = true
            )
        }
    )

    private fun secondaryPseudoLocaleComponents(): List<@Composable () -> Unit> = listOf(
        {
            ToggleRow(
                title = "Keep old phone awake",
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
                title = "No old phone",
                message = "Pair your old phone once while it works.",
                actionLabel = "Add old phone",
                onActionClick = {}
            )
        },
        {
            DiagnosticsLog(
                entries = listOf(DiagnosticLogEntry("1", "12:00:00", LogLevel.Info, "Ready")),
                onCopy = {},
                onShare = {}
            )
        },
        {
            PinPad(
                enteredLength = 2,
                maxLength = 6,
                onDigitClick = {},
                onBackspaceClick = {},
                onConfirmClick = {},
                secureWindow = false
            )
        },
        { Hud(latencyMs = 42, bitrateMbps = 12.0f, visible = true) },
        { ToolboxSheet(onAction = {}) }
    )
}
