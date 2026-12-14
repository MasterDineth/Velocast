@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.screens.DiagnosticsContent
import com.mastersoft.velocast.ui.screens.RescueGuideContent
import com.mastersoft.velocast.ui.screens.SettingsContent
import com.mastersoft.velocast.ui.viewmodel.CapabilityReportRowUi
import com.mastersoft.velocast.ui.viewmodel.CapabilitySupportStatus
import com.mastersoft.velocast.ui.viewmodel.DiagnosticsUiState
import com.mastersoft.velocast.ui.viewmodel.LatencyStatsUi
import com.mastersoft.velocast.ui.viewmodel.PairedDeviceSettingsItem
import com.mastersoft.velocast.ui.viewmodel.RescueFlowNode
import com.mastersoft.velocast.ui.viewmodel.RescueGuideUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsTelemetryUi
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.UnlockSetupDialogState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ViewerScreensScreenshotPart4Test {
    @get:Rule
    val composeRule = createComposeRule()

    private fun captureScreen(name: String, content: @Composable () -> Unit) {
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    Box { content() }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(filePath = "src/test/snapshots/$name.png")
    }

    @Test
    fun settingsDefaultScreenshot() {
        captureScreen("Settings_default") {
            SettingsContent(
                state = SettingsUiState(
                    autoConnectEnabled = true,
                    keepOldPhoneAwake = true,
                    qualityPreset = StreamQualityPreset.AUTO,
                    hudEnabled = false,
                    telemetry = SettingsTelemetryUi(isLive = false),
                    pairedDevices = listOf(
                        PairedDeviceSettingsItem(
                            id = "dev-1",
                            displayName = "Pixel 4a",
                            modelName = "Pixel 4a",
                            method = LaunchMethod.ADB_WIFI,
                            hasUnlockPin = true,
                            unlockPinEnabled = true,
                            requireUserAuth = true
                        )
                    )
                ),
                onPreferenceAction = {},
                onUnlockAction = {},
                onRequestRevoke = {},
                onConfirmRevoke = {},
                onOpenPrivacyAndLicences = {},
                onReopenOnboarding = {},
                onOpenDiagnostics = {}
            )
        }
    }

    @Test
    fun settingsUnlockPinPadScreenshot() {
        captureScreen("Settings_unlock_pinpad") {
            SettingsContent(
                state = SettingsUiState(
                    unlockSetupDialog = UnlockSetupDialogState.PinEntry(
                        deviceId = "dev-1",
                        deviceName = "Pixel 4a",
                        enteredLength = 2,
                        requireUserAuth = true
                    )
                ),
                onPreferenceAction = {},
                onUnlockAction = {},
                onRequestRevoke = {},
                onConfirmRevoke = {},
                onOpenPrivacyAndLicences = {},
                onReopenOnboarding = {},
                onOpenDiagnostics = {}
            )
        }
    }

    @Test
    fun settingsToolboxCustomizationScreenshot() {
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    Box {
                        SettingsContent(
                            state = SettingsUiState(
                                enabledToolboxActions = ToolboxAction.entries.toSet() - setOf(
                                    ToolboxAction.ScreenOff,
                                    ToolboxAction.Screenshot
                                ),
                                toolboxExpanded = true
                            ),
                            onPreferenceAction = {},
                            onUnlockAction = {},
                            onRequestRevoke = {},
                            onConfirmRevoke = {},
                            onOpenPrivacyAndLicences = {},
                            onReopenOnboarding = {},
                            onOpenDiagnostics = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Reset to defaults"))
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/Settings_toolbox_customization.png"
        )
    }

    @Test
    fun diagnosticsPopulatedScreenshot() {
        captureScreen("Diagnostics_populated") {
            DiagnosticsContent(
                state = DiagnosticsUiState(
                    timeline = listOf(
                        DiagnosticLogEntry(
                            id = "1",
                            timestamp = "14:02:11",
                            level = LogLevel.Info,
                            message = "Streaming from Pixel 4a (ADB_TUNNEL)"
                        ),
                        DiagnosticLogEntry(
                            id = "2",
                            timestamp = "14:02:15",
                            level = LogLevel.Warning,
                            message = "[QUEUE_DROP] droppedTotal=1"
                        )
                    ),
                    lastError = ViewerErrorMapper.map(SessionError.LinkLost("Socket closed")),
                    capabilities = listOf(
                        CapabilityReportRowUi("virtual_display", CapabilitySupportStatus.Supported),
                        CapabilityReportRowUi("input_injection", CapabilitySupportStatus.Degraded),
                        CapabilityReportRowUi("display_power", CapabilitySupportStatus.Unsupported)
                    ),
                    latencyStats = LatencyStatsUi(
                        medianEndToEndMs = 22L,
                        p95EndToEndMs = 41L,
                        minRttMs = 4L,
                        decodeMs = 5L,
                        renderMs = 2L,
                        renderedFrames = 240L,
                        droppedFrames = 1L,
                        dataChannelLabel = "ADB_TUNNEL"
                    ),
                    redactIpAddresses = true
                ),
                onToggleRedactIp = {},
                onCopy = {},
                onShare = {},
                onErrorFix = {}
            )
        }
    }

    @Test
    fun rescueGuideFlowAndOtgScreenshot() {
        captureScreen("RescueGuide_flow_and_otg") {
            RescueGuideContent(
                state = RescueGuideUiState(
                    currentNode = RescueFlowNode.OutcomeOtgMouse,
                    history = listOf(
                        RescueFlowNode.ScreenVisible,
                        RescueFlowNode.TouchWorks,
                        RescueFlowNode.DebuggingEnabled
                    )
                ),
                onAnswerYes = {},
                onAnswerNo = {},
                onStepBack = {},
                onResetFlow = {},
                onPairWithUsb = {},
                onOpenAddDevice = {},
                onOpenDevices = {}
            )
        }
    }
}
