@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.mastersoft.velocast.designsystem.components.ChoiceOption
import com.mastersoft.velocast.designsystem.components.ChoiceRow
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.DiagnosticsLog
import com.mastersoft.velocast.designsystem.components.EmptyState
import com.mastersoft.velocast.designsystem.components.Hud
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.designsystem.components.PinPad
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.components.ToolboxSheet
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class DesignSystemScreenshotPart2Test {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun toggleRowScreenshots() {
        captureFourConfigurations(composeRule, "ToggleRow") {
            ToggleRow(
                title = stringResource(R.string.vc_gallery_toggle_title),
                supportingText = stringResource(R.string.vc_gallery_toggle_support),
                checked = true,
                onCheckedChange = {}
            )
        }
    }

    @Test
    fun choiceRowScreenshots() {
        captureFourConfigurations(composeRule, "ChoiceRow") {
            ChoiceRow(
                title = stringResource(R.string.vc_gallery_choice_title),
                options = listOf(
                    ChoiceOption("auto", stringResource(R.string.vc_gallery_choice_auto)),
                    ChoiceOption("balanced", stringResource(R.string.vc_gallery_choice_balanced)),
                    ChoiceOption("max", stringResource(R.string.vc_gallery_choice_max))
                ),
                selectedValue = "balanced",
                onSelect = {}
            )
        }
    }

    @Test
    fun emptyStateScreenshots() {
        captureFourConfigurations(composeRule, "EmptyState") {
            EmptyState(
                title = stringResource(R.string.vc_gallery_empty_title),
                message = stringResource(R.string.vc_gallery_empty_message),
                actionLabel = stringResource(R.string.vc_gallery_empty_action),
                onActionClick = {}
            )
        }
    }

    @Test
    fun diagnosticsLogScreenshots() {
        captureFourConfigurations(composeRule, "DiagnosticsLog") {
            DiagnosticsLog(
                entries = listOf(
                    DiagnosticLogEntry(
                        id = "1",
                        timestamp = "12:01:02",
                        level = LogLevel.Info,
                        message = stringResource(R.string.vc_gallery_log_info)
                    ),
                    DiagnosticLogEntry(
                        id = "2",
                        timestamp = "12:01:05",
                        level = LogLevel.Warning,
                        message = stringResource(R.string.vc_gallery_log_warn)
                    ),
                    DiagnosticLogEntry(
                        id = "3",
                        timestamp = "12:01:09",
                        level = LogLevel.Error,
                        message = stringResource(R.string.vc_gallery_log_err)
                    )
                ),
                onCopy = {},
                onShare = {}
            )
        }
    }

    @Test
    fun pinPadScreenshots() {
        captureFourConfigurations(composeRule, "PinPad") {
            PinPad(
                enteredLength = 3,
                maxLength = 6,
                onDigitClick = {},
                onBackspaceClick = {},
                onConfirmClick = {},
                secureWindow = false
            )
        }
    }

    @Test
    fun hudScreenshots() {
        captureFourConfigurations(composeRule, "Hud") {
            Hud(latencyMs = 42, bitrateMbps = 12.0f, visible = true)
        }
    }

    @Test
    fun toolboxSheetScreenshots() {
        captureFourConfigurations(composeRule, "ToolboxSheet") {
            ToolboxSheet(
                onAction = {},
                onDisconnect = {},
                onExpandedChange = {}
            )
        }
    }
}
