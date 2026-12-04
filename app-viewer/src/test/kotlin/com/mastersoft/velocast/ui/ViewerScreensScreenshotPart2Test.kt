@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.launcher.adb.AdbUsbAuthStage
import com.mastersoft.velocast.launcher.adb.AdbUsbDeviceDescriptor
import com.mastersoft.velocast.launcher.adb.AdbUsbState
import com.mastersoft.velocast.launcher.adb.PrepareStepId
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.screens.AddDeviceContent
import com.mastersoft.velocast.ui.screens.DeviceDetailsContent
import com.mastersoft.velocast.ui.screens.PrepareCheckContent
import com.mastersoft.velocast.ui.viewmodel.AddDeviceUiState
import com.mastersoft.velocast.ui.viewmodel.DeviceDetailsUiState
import com.mastersoft.velocast.ui.viewmodel.PrepareCheckUiState
import com.mastersoft.velocast.ui.viewmodel.PrepareChecklistItemUi
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ViewerScreensScreenshotPart2Test {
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
    fun addDeviceQrScreenshot() {
        captureScreen("AddDevice_qr") {
            AddDeviceContent(
                state = AddDeviceUiState(
                    currentStep = 2,
                    selectedOption = PairingOption.QR,
                    qrPayloadText = "WIFI:T:ADB;S:studio-demo123456;P:TestPass9876;;",
                    isListeningQr = true
                ),
                onSelectOption = {},
                onStartQrPairing = {},
                onHostChanged = {},
                onPortChanged = {},
                onCodeChanged = {},
                onPairWithCode = {},
                onRequestUsbPermission = {},
                onConnectUsb = {},
                onOpenRescueGuide = {},
                onErrorFix = {}
            )
        }
    }

    @Test
    fun addDeviceCodeValidationErrorScreenshot() {
        captureScreen("AddDevice_code_error") {
            AddDeviceContent(
                state = AddDeviceUiState(
                    currentStep = 1,
                    selectedOption = PairingOption.CODE,
                    hostInput = "192.168.1.42",
                    portInput = "37123",
                    codeInput = "123",
                    codeErrorRes = R.string.add_device_error_code_invalid,
                    error = ViewerErrorMapper.map(SessionError.DifferentNetwork())
                ),
                onSelectOption = {},
                onStartQrPairing = {},
                onHostChanged = {},
                onPortChanged = {},
                onCodeChanged = {},
                onPairWithCode = {},
                onRequestUsbPermission = {},
                onConnectUsb = {},
                onOpenRescueGuide = {},
                onErrorFix = {}
            )
        }
    }

    @Test
    fun addDeviceUsbAuthorisingScreenshot() {
        val usbDevice = AdbUsbDeviceDescriptor(
            deviceName = "/dev/bus/usb/001/002",
            deviceId = 2,
            vendorId = 0x18D1,
            productId = 0x4EE7,
            productName = "Pixel 4a"
        )
        captureScreen("AddDevice_usb_authorising") {
            AddDeviceContent(
                state = AddDeviceUiState(
                    currentStep = 2,
                    selectedOption = PairingOption.USB,
                    usbState = AdbUsbState.Authorising(
                        device = usbDevice,
                        stage = AdbUsbAuthStage.DEVICE_ADB_APPROVAL
                    )
                ),
                onSelectOption = {},
                onStartQrPairing = {},
                onHostChanged = {},
                onPortChanged = {},
                onCodeChanged = {},
                onPairWithCode = {},
                onRequestUsbPermission = {},
                onConnectUsb = {},
                onOpenRescueGuide = {},
                onErrorFix = {}
            )
        }
    }

    @Test
    fun prepareCheckPartialScreenshot() {
        val items = listOf(
            PrepareChecklistItemUi(
                id = PrepareStepId.STAY_ON_WHILE_PLUGGED_IN,
                titleRes = R.string.prepare_step_stay_awake_title,
                reasonRes = R.string.prepare_step_stay_awake_done,
                status = ChecklistStatus.Done,
                fixInstructionsRes = R.string.prepare_step_stay_awake_fix,
                needsOldScreen = false
            ),
            PrepareChecklistItemUi(
                id = PrepareStepId.GRANT_WRITE_SECURE_SETTINGS,
                titleRes = R.string.prepare_step_secure_settings_title,
                reasonRes = R.string.prepare_step_secure_settings_needs,
                status = ChecklistStatus.NeedsAction,
                fixInstructionsRes = R.string.prepare_step_secure_settings_fix,
                needsOldScreen = true
            )
        )
        captureScreen("PrepareCheck_partial") {
            PrepareCheckContent(
                state = PrepareCheckUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    isRunning = false,
                    items = items
                ),
                onRetry = {},
                onOpenHostInstructions = {},
                onDismissHostInstructions = {},
                onContinue = {},
                onErrorFix = {},
                onCopyDiagnostics = {}
            )
        }
    }

    @Test
    fun deviceDetailsReadyScreenshot() {
        captureScreen("DeviceDetails_ready") {
            DeviceDetailsContent(
                state = DeviceDetailsUiState(
                    isLoading = false,
                    deviceFound = true,
                    deviceId = "dev-1",
                    displayName = "Pixel 4a",
                    modelName = "Pixel 4a",
                    status = DeviceStatus.Ready,
                    method = LaunchMethod.ADB_WIFI,
                    authAgeDays = 2,
                    batteryPercent = 88,
                    hostAppVersion = "2.0.0",
                    unresolvedPrepareCount = 0
                ),
                onConnect = {},
                onWake = {},
                onOpenPrepareCheck = {},
                onOpenUnlockHelper = {},
                onStartRename = {},
                onConfirmRename = {},
                onDismissRename = {},
                onStartForget = {},
                onConfirmForget = {},
                onDismissForget = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                onBackToDevices = {}
            )
        }
    }

    @Test
    fun deviceDetailsOfflineScreenshot() {
        captureScreen("DeviceDetails_offline") {
            DeviceDetailsContent(
                state = DeviceDetailsUiState(
                    isLoading = false,
                    deviceFound = true,
                    deviceId = "dev-2",
                    displayName = "Galaxy S9",
                    modelName = "SM-G960F",
                    status = DeviceStatus.Offline,
                    method = LaunchMethod.ADB_WIFI,
                    isOffline = true,
                    unresolvedPrepareCount = 2,
                    activeError = ViewerErrorMapper.map(SessionError.WirelessOffAfterReboot())
                ),
                onConnect = {},
                onWake = {},
                onOpenPrepareCheck = {},
                onOpenUnlockHelper = {},
                onStartRename = {},
                onConfirmRename = {},
                onDismissRename = {},
                onStartForget = {},
                onConfirmForget = {},
                onDismissForget = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                onBackToDevices = {}
            )
        }
    }
}
