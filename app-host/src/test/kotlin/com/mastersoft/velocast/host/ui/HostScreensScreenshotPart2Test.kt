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
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.ui.screens.AdvancedContent
import com.mastersoft.velocast.host.ui.screens.StatusHomeContent
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedLaunchChoice
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedUiState
import com.mastersoft.velocast.host.ui.viewmodel.StatusAttentionItemUi
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeUiState
import com.mastersoft.velocast.launcher.root.RootSupervisorState
import com.mastersoft.velocast.launcher.shizuku.ShizukuNextAction
import com.mastersoft.velocast.launcher.shizuku.ShizukuState
import com.mastersoft.velocast.server.LaunchedServerEndpoint
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class HostScreensScreenshotPart2Test {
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
    fun statusReadyLight() {
        captureScreen("Status_ready_light") {
            StatusHomeContent(
                state = readyStatusState(),
                snackbarHostState = SnackbarHostState(),
                onRefresh = {},
                onCopyAddress = {},
                onFixItem = {},
                onOpenPrepare = {},
                onToggleStartAfterReboot = {},
                onToggleKeepAwake = {},
                onOpenAdvanced = {}
            )
        }
    }

    @Test
    fun statusNeedsAttentionDark() {
        captureScreen("Status_needsAttention_dark", darkTheme = true) {
            StatusHomeContent(
                state = needsAttentionStatusState(),
                snackbarHostState = SnackbarHostState(),
                onRefresh = {},
                onCopyAddress = {},
                onFixItem = {},
                onOpenPrepare = {},
                onToggleStartAfterReboot = {},
                onToggleKeepAwake = {},
                onOpenAdvanced = {}
            )
        }
    }

    @Test
    fun statusReadyLargeFont360dp() {
        captureScreen("Status_ready_largeFont_360dp", fontScale = 2f, width = 360.dp) {
            StatusHomeContent(
                state = readyStatusState(),
                snackbarHostState = SnackbarHostState(),
                onRefresh = {},
                onCopyAddress = {},
                onFixItem = {},
                onOpenPrepare = {},
                onToggleStartAfterReboot = {},
                onToggleKeepAwake = {},
                onOpenAdvanced = {}
            )
        }
    }

    @Test
    fun advancedAdbLight() {
        captureScreen("Advanced_adb_light") {
            RenderAdvanced(sampleAdvancedState(AdvancedLaunchChoice.ADB))
        }
    }

    @Test
    fun advancedShizukuLight() {
        captureScreen("Advanced_shizuku_light") {
            RenderAdvanced(
                sampleAdvancedState(AdvancedLaunchChoice.SHIZUKU).copy(
                    shizukuState = ShizukuState.Ready,
                    shizukuNextAction = ShizukuNextAction.NONE,
                    isMdnsAdvertising = true
                )
            )
        }
    }

    @Test
    fun advancedRootWarningDark() {
        captureScreen("Advanced_root_warning_dark", darkTheme = true) {
            RenderAdvanced(
                sampleAdvancedState(AdvancedLaunchChoice.ROOT).copy(
                    rootSupervisorState = RootSupervisorState.Running(
                        endpoint = LaunchedServerEndpoint(
                            bindAddress = "0.0.0.0",
                            port = 27183,
                            pid = 1234,
                            uid = 0,
                            launchMethod = "root"
                        ),
                        restartCount = 0
                    ),
                    isRootRunning = true,
                    isRootAutoStartEnabled = true
                )
            )
        }
    }

    @Test
    fun advancedRevokeDialogLight() {
        captureScreen("Advanced_revokeDialog_light") {
            RenderAdvanced(
                sampleAdvancedState(AdvancedLaunchChoice.ADB).copy(showRevokeConfirm = true)
            )
        }
    }

    @Composable
    private fun RenderAdvanced(state: AdvancedUiState) {
        AdvancedContent(
            state = state,
            snackbarHostState = SnackbarHostState(),
            onSelectMethod = {},
            onShizukuAction = {},
            onCheckRoot = {},
            onToggleRootServer = {},
            onToggleRootAutoStart = {},
            onDialogVisible = { _, _ -> },
            onConfirmRevoke = {},
            onConfirmReset = {},
            onDiagnosticsAction = {},
            onOpenUrl = { true }
        )
    }

    private fun readyStatusState(): StatusHomeUiState = StatusHomeUiState(
        readiness = HostReadiness.READY,
        isStreaming = false,
        attentionItems = emptyList(),
        hasPairedViewer = true,
        pairedViewerName = "Pixel 8 Pro",
        address = "192.168.1.42",
        port = 27183,
        methodLabelRes = R.string.status_method_standard,
        lastSessionEpochMs = null,
        batteryPercent = 92,
        isCharging = true,
        startAfterRebootEnabled = true,
        keepAwakeWhileChargingEnabled = true
    )

    private fun needsAttentionStatusState(): StatusHomeUiState = StatusHomeUiState(
        readiness = HostReadiness.NEEDS_ATTENTION,
        attentionItems = listOf(
            StatusAttentionItemUi(
                id = ChecklistItemId.WIRELESS_DEBUGGING,
                titleRes = R.string.checklist_wireless_debugging_title,
                reasonRes = R.string.checklist_wireless_debugging_reason
            )
        ),
        address = "192.168.1.42",
        port = 27183,
        methodLabelRes = R.string.status_method_standard,
        batteryPercent = 74,
        isCharging = false,
        startAfterRebootEnabled = true,
        keepAwakeWhileChargingEnabled = false
    )

    private fun sampleAdvancedState(choice: AdvancedLaunchChoice): AdvancedUiState =
        AdvancedUiState(
            selectedChoice = choice,
            hasPairedViewer = true,
            pairedViewerName = "Pixel 8 Pro",
            deviceId = "a1b2c3d4-e5f6",
            logEntries = listOf(
                DiagnosticLogEntry(
                    id = "1",
                    timestamp = "12:00:00",
                    level = LogLevel.Info,
                    message = "Readiness=READY method=ADB_WIFI"
                )
            )
        )
}
