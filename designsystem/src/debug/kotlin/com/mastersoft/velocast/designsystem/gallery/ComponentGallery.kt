package com.mastersoft.velocast.designsystem.gallery

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.components.ChecklistRow
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.designsystem.components.DeviceCard
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.components.StatusChip
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private const val GALLERY_STEP_CURRENT = 2
private const val GALLERY_STEP_TOTAL = 4

/**
 * Multi-configuration preview annotation covering Light, Dark, 200% font scale, and 360 dp width.
 */
@Preview(name = "Light", showBackground = true, widthDp = 412)
@Preview(
    name = "Dark",
    showBackground = true,
    widthDp = 412,
    uiMode = Configuration.UI_MODE_NIGHT_YES
)
@Preview(name = "Font 200%", showBackground = true, widthDp = 412, fontScale = 2.0f)
@Preview(name = "Width 360dp", showBackground = true, widthDp = 360)
annotation class VeloCastPreviews

/**
 * Debug-only interactive gallery showing all VeloCast design system components and states.
 */
@Composable
fun ComponentGallery(
    modifier: Modifier = Modifier,
    initialDarkTheme: Boolean = false,
    initialDynamicColor: Boolean = false
) {
    var darkTheme by remember { mutableStateOf(initialDarkTheme) }
    var dynamicColor by remember { mutableStateOf(initialDynamicColor) }

    VeloCastTheme(darkTheme = darkTheme, dynamicColor = dynamicColor) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg)
            ) {
                GalleryThemeControls(
                    darkTheme = darkTheme,
                    onDarkThemeChange = { darkTheme = it },
                    dynamicColor = dynamicColor,
                    onDynamicColorChange = { dynamicColor = it }
                )
                GalleryStatusAndCardsSection()
                GalleryChecklistAndProgressSection()
                GalleryFormsAndLogsSection()
                GalleryMirrorControlsSection()
            }
        }
    }
}

@Composable
private fun GalleryThemeControls(
    darkTheme: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    dynamicColor: Boolean,
    onDynamicColorChange: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            text = stringResource(R.string.vc_gallery_title),
            style = MaterialTheme.typography.headlineSmall
        )
        ToggleRow(
            title = stringResource(R.string.vc_gallery_dark_theme),
            checked = darkTheme,
            onCheckedChange = onDarkThemeChange
        )
        ToggleRow(
            title = stringResource(R.string.vc_gallery_dynamic_color),
            checked = dynamicColor,
            onCheckedChange = onDynamicColorChange
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GalleryStatusAndCardsSection() {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            DeviceStatus.entries.forEach { status ->
                StatusChip(status = status)
            }
        }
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
        StepIndicator(currentStep = GALLERY_STEP_CURRENT, totalSteps = GALLERY_STEP_TOTAL)
        StepIndicator(
            currentStep = GALLERY_STEP_CURRENT,
            totalSteps = GALLERY_STEP_TOTAL,
            numbered = true
        )
    }
}

@Composable
internal fun GalleryChecklistAndProgressSection() {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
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
        GalleryProgressAndErrorSamples()
    }
}

@VeloCastPreviews
@Composable
private fun ComponentGalleryPreview() {
    var pinCount by remember { mutableIntStateOf(2) }
    if (pinCount < 0) pinCount = 0
    ComponentGallery()
}
