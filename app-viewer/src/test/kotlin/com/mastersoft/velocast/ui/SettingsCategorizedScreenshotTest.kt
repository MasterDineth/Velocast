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
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.screens.SettingsAppLegalContent
import com.mastersoft.velocast.ui.screens.SettingsConnectionStreamContent
import com.mastersoft.velocast.ui.screens.SettingsDataDiagnosticsContent
import com.mastersoft.velocast.ui.screens.SettingsDevicesSecurityContent
import com.mastersoft.velocast.ui.screens.SettingsRecordingOverlayContent
import com.mastersoft.velocast.ui.viewmodel.PairedDeviceSettingsItem
import com.mastersoft.velocast.ui.viewmodel.SettingsTelemetryUi
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class SettingsCategorizedScreenshotTest {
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
    fun settingsConnectionStreamScreenshot() {
        captureScreen("Settings_connection_stream") {
            SettingsConnectionStreamContent(
                state = sampleCategorizedSettingsState(),
                onPreferenceAction = {}
            )
        }
    }

    @Test
    fun settingsRecordingOverlayScreenshot() {
        captureScreen("Settings_recording_overlay") {
            SettingsRecordingOverlayContent(
                state = sampleCategorizedSettingsState(),
                onPreferenceAction = {}
            )
        }
    }

    @Test
    fun settingsDevicesSecurityScreenshot() {
        captureScreen("Settings_devices_security") {
            SettingsDevicesSecurityContent(
                state = sampleCategorizedSettingsState(),
                onUnlockAction = {},
                onRequestRevoke = {},
                onConfirmRevoke = {}
            )
        }
    }

    @Test
    fun settingsDataDiagnosticsScreenshot() {
        captureScreen("Settings_data_diagnostics") {
            SettingsDataDiagnosticsContent(
                state = sampleCategorizedSettingsState(),
                onPreferenceAction = {},
                onOpenDiagnostics = {}
            )
        }
    }

    @Test
    fun settingsAppLegalScreenshot() {
        captureScreen("Settings_app_legal") {
            SettingsAppLegalContent(
                appVersion = "2.3.0",
                onReopenOnboarding = {},
                onOpenPrivacyAndLicences = {}
            )
        }
    }
}

internal fun sampleCategorizedSettingsState(): SettingsUiState = SettingsUiState(
    autoConnectEnabled = true,
    keepOldPhoneAwake = true,
    qualityPreset = StreamQualityPreset.MAX,
    audioForwardingEnabled = true,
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
            requireUserAuth = true,
            lastSeen = 5_000L
        )
    ),
    appVersion = "2.3.0"
)
