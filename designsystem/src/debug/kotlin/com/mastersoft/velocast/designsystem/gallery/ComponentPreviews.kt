package com.mastersoft.velocast.designsystem.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.designsystem.R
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
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private const val PREVIEW_STEP_CURRENT = 2
private const val PREVIEW_STEP_TOTAL = 4

@VeloCastPreviews
@Composable
private fun StatusChipPreview() {
    VeloCastTheme {
        Surface {
            Column(
                modifier = Modifier.padding(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                DeviceStatus.entries.forEach { StatusChip(status = it) }
            }
        }
    }
}

@VeloCastPreviews
@Composable
private fun DeviceCardPreview() {
    VeloCastTheme {
        Surface(modifier = Modifier.padding(Spacing.md)) {
            DeviceCard(
                deviceName = stringResource(R.string.vc_gallery_device_name),
                modelName = stringResource(R.string.vc_gallery_device_model),
                lastSeenText = stringResource(R.string.vc_gallery_device_last_seen),
                status = DeviceStatus.Ready,
                primaryActionLabel = stringResource(R.string.vc_gallery_connect),
                onPrimaryAction = {},
                onRename = {},
                onDetails = {},
                onForget = {}
            )
        }
    }
}

@VeloCastPreviews
@Composable
private fun StepIndicatorPreview() {
    VeloCastTheme {
        Surface {
            Column(
                modifier = Modifier.padding(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                StepIndicator(currentStep = PREVIEW_STEP_CURRENT, totalSteps = PREVIEW_STEP_TOTAL)
                StepIndicator(
                    currentStep = PREVIEW_STEP_CURRENT,
                    totalSteps = PREVIEW_STEP_TOTAL,
                    numbered = true
                )
            }
        }
    }
}

@VeloCastPreviews
@Composable
private fun ChecklistRowPreview() {
    VeloCastTheme {
        Surface {
            Column(
                modifier = Modifier.padding(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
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
}

@VeloCastPreviews
@Composable
private fun ProgressStepsPreview() {
    VeloCastTheme {
        Surface(modifier = Modifier.padding(Spacing.md)) {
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
}

@VeloCastPreviews
@Composable
private fun ErrorPanelPreview() {
    VeloCastTheme {
        Surface(modifier = Modifier.padding(Spacing.md)) {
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
