@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.mastersoft.velocast.designsystem.components.ChecklistRow
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.designsystem.components.DeviceCard
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.components.ErrorPanel
import com.mastersoft.velocast.designsystem.components.ProgressStepItem
import com.mastersoft.velocast.designsystem.components.ProgressSteps
import com.mastersoft.velocast.designsystem.components.StatusChip
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.components.StepState
import com.mastersoft.velocast.designsystem.theme.Spacing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class DesignSystemScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun statusChipScreenshots() {
        captureFourConfigurations(composeRule, "StatusChip") {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                DeviceStatus.entries.forEach { StatusChip(status = it) }
            }
        }
    }

    @Test
    fun deviceCardScreenshots() {
        captureFourConfigurations(composeRule, "DeviceCard") {
            DeviceCard(
                deviceName = stringResource(R.string.vc_gallery_device_name),
                modelName = stringResource(R.string.vc_gallery_device_model),
                lastSeenText = stringResource(R.string.vc_gallery_device_last_seen),
                status = DeviceStatus.NeedsAttention,
                fixHint = stringResource(R.string.vc_gallery_fix_hint),
                primaryActionLabel = stringResource(R.string.vc_gallery_connect),
                onPrimaryAction = {},
                onRename = {},
                onDetails = {},
                onForget = {}
            )
        }
    }

    @Test
    fun stepIndicatorScreenshots() {
        captureFourConfigurations(composeRule, "StepIndicator") {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                StepIndicator(currentStep = 2, totalSteps = 4)
                StepIndicator(currentStep = 2, totalSteps = 4, numbered = true)
            }
        }
    }

    @Test
    fun checklistRowScreenshots() {
        captureFourConfigurations(composeRule, "ChecklistRow") {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                ChecklistRow(
                    title = stringResource(R.string.vc_gallery_check_usb),
                    reason = stringResource(R.string.vc_gallery_check_usb_reason),
                    status = ChecklistStatus.Done
                )
                ChecklistRow(
                    title = stringResource(R.string.vc_gallery_check_timeout),
                    reason = stringResource(R.string.vc_gallery_check_timeout_reason),
                    status = ChecklistStatus.NeedsAction,
                    fixInstructions = stringResource(R.string.vc_gallery_check_timeout_fix),
                    actionLabel = stringResource(R.string.vc_gallery_fix_action),
                    onActionClick = {},
                    initiallyExpanded = true
                )
                ChecklistRow(
                    title = stringResource(R.string.vc_gallery_check_shizuku),
                    reason = stringResource(R.string.vc_gallery_check_shizuku_reason),
                    status = ChecklistStatus.Optional
                )
            }
        }
    }

    @Test
    fun progressStepsScreenshots() {
        captureFourConfigurations(composeRule, "ProgressSteps") {
            ProgressSteps(
                steps = listOf(
                    ProgressStepItem(
                        stringResource(R.string.vc_gallery_step_found),
                        StepState.Done
                    ),
                    ProgressStepItem(stringResource(R.string.vc_gallery_step_auth), StepState.Done),
                    ProgressStepItem(
                        stringResource(R.string.vc_gallery_step_mirror),
                        StepState.Current
                    ),
                    ProgressStepItem(
                        stringResource(R.string.vc_gallery_step_wake),
                        StepState.Pending
                    )
                )
            )
        }
    }

    @Test
    fun errorPanelScreenshots() {
        captureFourConfigurations(composeRule, "ErrorPanel") {
            ErrorPanel(
                causeMessage = stringResource(R.string.vc_gallery_error_cause),
                fixLabel = stringResource(R.string.vc_gallery_error_fix),
                onFixClick = {},
                onCopyDiagnostics = {},
                details = stringResource(R.string.vc_gallery_error_details),
                initiallyExpanded = true
            )
        }
    }
}
