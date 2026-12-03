package com.mastersoft.velocast.designsystem.gallery

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.designsystem.R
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
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private const val PREVIEW_PIN_ENTERED = 3
private const val PREVIEW_PIN_MAX = 6
private const val PREVIEW_LATENCY_MS = 42
private const val PREVIEW_BITRATE_MBPS = 12.0f

@VeloCastPreviews
@Composable
private fun ToggleRowPreview() {
    VeloCastTheme {
        Surface {
            ToggleRow(
                title = stringResource(R.string.vc_gallery_toggle_title),
                supportingText = stringResource(R.string.vc_gallery_toggle_support),
                checked = true,
                onCheckedChange = {}
            )
        }
    }
}

@VeloCastPreviews
@Composable
private fun ChoiceRowPreview() {
    VeloCastTheme {
        Surface {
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
}

@VeloCastPreviews
@Composable
private fun EmptyStatePreview() {
    VeloCastTheme {
        Surface {
            EmptyState(
                title = stringResource(R.string.vc_gallery_empty_title),
                message = stringResource(R.string.vc_gallery_empty_message),
                actionLabel = stringResource(R.string.vc_gallery_empty_action),
                onActionClick = {}
            )
        }
    }
}

@VeloCastPreviews
@Composable
private fun DiagnosticsLogPreview() {
    VeloCastTheme {
        Surface(modifier = Modifier.padding(Spacing.md)) {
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
}

@VeloCastPreviews
@Composable
private fun PinPadPreview() {
    VeloCastTheme {
        Surface(modifier = Modifier.padding(Spacing.md)) {
            PinPad(
                enteredLength = PREVIEW_PIN_ENTERED,
                maxLength = PREVIEW_PIN_MAX,
                onDigitClick = {},
                onBackspaceClick = {},
                onConfirmClick = {},
                secureWindow = false
            )
        }
    }
}

@VeloCastPreviews
@Composable
private fun HudPreview() {
    VeloCastTheme {
        Surface {
            Hud(
                latencyMs = PREVIEW_LATENCY_MS,
                bitrateMbps = PREVIEW_BITRATE_MBPS,
                visible = true
            )
        }
    }
}

@VeloCastPreviews
@Composable
private fun ToolboxSheetPreview() {
    VeloCastTheme {
        Surface(modifier = Modifier.padding(Spacing.md)) {
            ToolboxSheet(onAction = {})
        }
    }
}
