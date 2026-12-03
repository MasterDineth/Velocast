package com.mastersoft.velocast.designsystem.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.components.ChoiceOption
import com.mastersoft.velocast.designsystem.components.ChoiceRow
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.DiagnosticsLog
import com.mastersoft.velocast.designsystem.components.EmptyState
import com.mastersoft.velocast.designsystem.components.ErrorPanel
import com.mastersoft.velocast.designsystem.components.Hud
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.designsystem.components.PinPad
import com.mastersoft.velocast.designsystem.components.ProgressStepItem
import com.mastersoft.velocast.designsystem.components.ProgressSteps
import com.mastersoft.velocast.designsystem.components.StepState
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.components.ToolboxSheet
import com.mastersoft.velocast.designsystem.theme.Spacing

private const val SAMPLE_PIN_MAX_LENGTH = 6
private const val SAMPLE_INITIAL_PIN_LENGTH = 2
private const val SAMPLE_HUD_LATENCY_MS = 42
private const val SAMPLE_HUD_BITRATE_MBPS = 12.0f

@Composable
internal fun GalleryProgressAndErrorSamples() {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        ProgressSteps(
            steps = listOf(
                ProgressStepItem(stringResource(R.string.vc_gallery_step_found), StepState.Done),
                ProgressStepItem(stringResource(R.string.vc_gallery_step_auth), StepState.Done),
                ProgressStepItem(
                    stringResource(R.string.vc_gallery_step_mirror),
                    StepState.Current
                ),
                ProgressStepItem(stringResource(R.string.vc_gallery_step_wake), StepState.Pending)
            )
        )
        ErrorPanel(
            causeMessage = stringResource(R.string.vc_gallery_error_cause),
            fixLabel = stringResource(R.string.vc_gallery_error_fix),
            onFixClick = {},
            onCopyDiagnostics = {},
            details = stringResource(R.string.vc_gallery_error_details)
        )
    }
}

@Composable
internal fun GalleryFormsAndLogsSection() {
    var keepAwake by remember { mutableStateOf(true) }
    var quality by remember { mutableStateOf("balanced") }
    val options = listOf(
        ChoiceOption("auto", stringResource(R.string.vc_gallery_choice_auto)),
        ChoiceOption("balanced", stringResource(R.string.vc_gallery_choice_balanced)),
        ChoiceOption("max", stringResource(R.string.vc_gallery_choice_max))
    )
    val logEntries = listOf(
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
    )

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        ToggleRow(
            title = stringResource(R.string.vc_gallery_toggle_title),
            supportingText = stringResource(R.string.vc_gallery_toggle_support),
            checked = keepAwake,
            onCheckedChange = { keepAwake = it }
        )
        ChoiceRow(
            title = stringResource(R.string.vc_gallery_choice_title),
            options = options,
            selectedValue = quality,
            onSelect = { quality = it }
        )
        EmptyState(
            title = stringResource(R.string.vc_gallery_empty_title),
            message = stringResource(R.string.vc_gallery_empty_message),
            actionLabel = stringResource(R.string.vc_gallery_empty_action),
            onActionClick = {}
        )
        DiagnosticsLog(
            entries = logEntries,
            onCopy = {},
            onShare = {}
        )
    }
}

@Composable
internal fun GalleryMirrorControlsSection() {
    var enteredLength by remember { mutableIntStateOf(SAMPLE_INITIAL_PIN_LENGTH) }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        PinPad(
            enteredLength = enteredLength,
            maxLength = SAMPLE_PIN_MAX_LENGTH,
            onDigitClick = { if (enteredLength < SAMPLE_PIN_MAX_LENGTH) enteredLength += 1 },
            onBackspaceClick = { if (enteredLength > 0) enteredLength -= 1 },
            onConfirmClick = {},
            secureWindow = false
        )
        Hud(
            latencyMs = SAMPLE_HUD_LATENCY_MS,
            bitrateMbps = SAMPLE_HUD_BITRATE_MBPS,
            visible = true
        )
        ToolboxSheet(onAction = {})
    }
}
