@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.screens.DevicesContent
import com.mastersoft.velocast.ui.screens.OnboardingContent
import com.mastersoft.velocast.ui.viewmodel.DeviceListItemUi
import com.mastersoft.velocast.ui.viewmodel.DevicesUiState
import com.mastersoft.velocast.ui.viewmodel.OnboardingUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
class ViewerScreensScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun captureScreen(
        name: String,
        width: Dp = 412.dp,
        height: Dp = 915.dp,
        content: @Composable () -> Unit
    ) {
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(width, height)) {
                    Box { content() }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(filePath = "src/test/snapshots/$name.png")
    }

    @Test
    fun onboardingFirstCardScreenshot() {
        captureScreen("Onboarding_card1") {
            OnboardingContent(
                state = OnboardingUiState(currentPage = 0),
                onPageChanged = {},
                onNext = {},
                onSkip = {},
                onGetStarted = {},
                onRequestNotifications = {}
            )
        }
    }

    @Test
    fun devicesEmptyStateScreenshot() {
        val compact = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        captureScreen("Devices_empty") {
            DevicesContent(
                state = DevicesUiState(isLoading = false, devices = emptyList()),
                widthSizeClass = compact.widthSizeClass,
                onConnect = {},
                onSelectDevice = {},
                onOpenDetails = {},
                onAddDevice = {},
                onToggleAutoConnect = {},
                onStartRename = {},
                onConfirmRename = { _, _ -> },
                onDismissRename = {},
                onStartForget = {},
                onConfirmForget = {},
                onDismissForget = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                onOpenPrepareCheck = {},
                onOpenUnlockHelper = {}
            )
        }
    }

    @Test
    fun devicesLoadingSkeletonScreenshot() {
        val compact = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        captureScreen("Devices_loading") {
            DevicesContent(
                state = DevicesUiState(isLoading = true),
                widthSizeClass = compact.widthSizeClass,
                onConnect = {},
                onSelectDevice = {},
                onOpenDetails = {},
                onAddDevice = {},
                onToggleAutoConnect = {},
                onStartRename = {},
                onConfirmRename = { _, _ -> },
                onDismissRename = {},
                onStartForget = {},
                onConfirmForget = {},
                onDismissForget = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                onOpenPrepareCheck = {},
                onOpenUnlockHelper = {}
            )
        }
    }

    @Test
    fun devicesPopulatedCompactScreenshot() {
        val compact = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        captureScreen("Devices_populated") {
            DevicesContent(
                state = sampleDevicesPopulatedState(),
                widthSizeClass = compact.widthSizeClass,
                onConnect = {},
                onSelectDevice = {},
                onOpenDetails = {},
                onAddDevice = {},
                onToggleAutoConnect = {},
                onStartRename = {},
                onConfirmRename = { _, _ -> },
                onDismissRename = {},
                onStartForget = {},
                onConfirmForget = {},
                onDismissForget = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                onOpenPrepareCheck = {},
                onOpenUnlockHelper = {}
            )
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w960dp-h700dp-xxhdpi")
    fun devicesExpandedListDetailScreenshot() {
        val expanded = WindowSizeClass.calculateFromSize(DpSize(960.dp, 700.dp))
        captureScreen("Devices_expanded", width = 960.dp, height = 700.dp) {
            DevicesContent(
                state = sampleDevicesPopulatedState(),
                widthSizeClass = expanded.widthSizeClass,
                onConnect = {},
                onSelectDevice = {},
                onOpenDetails = {},
                onAddDevice = {},
                onToggleAutoConnect = {},
                onStartRename = {},
                onConfirmRename = { _, _ -> },
                onDismissRename = {},
                onStartForget = {},
                onConfirmForget = {},
                onDismissForget = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                onOpenPrepareCheck = {},
                onOpenUnlockHelper = {}
            )
        }
    }
}

private fun sampleDevicesPopulatedState(): DevicesUiState = DevicesUiState(
    isLoading = false,
    selectedDeviceId = "dev-1",
    autoConnectEnabled = true,
    devices = listOf(
        DeviceListItemUi(
            id = "dev-1",
            displayName = "Pixel 4a",
            modelName = "Pixel 4a",
            lastSeenMs = 0L,
            status = DeviceStatus.Ready,
            fixHintRes = null,
            unresolvedPrepareCount = 0,
            method = LaunchMethod.ADB_WIFI
        ),
        DeviceListItemUi(
            id = "dev-2",
            displayName = "Moto G Power",
            modelName = "Moto G",
            lastSeenMs = 0L,
            status = DeviceStatus.NeedsAttention,
            fixHintRes = com.mastersoft.velocast.R.string.devices_hint_needs_prepare,
            unresolvedPrepareCount = 2,
            method = LaunchMethod.ADB_USB
        )
    )
)
