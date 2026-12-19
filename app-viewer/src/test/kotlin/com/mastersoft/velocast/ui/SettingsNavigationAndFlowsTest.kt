@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.BuildConfig
import com.mastersoft.velocast.StreamCodecPreference
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.client.InMemoryUnlockPinStore
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.navigation.SettingsRoute
import com.mastersoft.velocast.ui.navigation.ViewerAppDependencies
import com.mastersoft.velocast.ui.navigation.ViewerNavHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
class SettingsNavigationAndFlowsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun mountSettingsHub(
        store: InMemoryDeviceStore = InMemoryDeviceStore(),
        pinStore: InMemoryUnlockPinStore = InMemoryUnlockPinStore()
    ): FakeViewerSettingsGateway {
        val sessionGateway = FakeViewerSessionGateway()
        val settingsGateway = FakeViewerSettingsGateway(pinStore)
        val deps = ViewerAppDependencies(
            deviceStore = store,
            onboardingGateway = FakeOnboardingGateway(),
            sessionGateway = sessionGateway,
            pairingGateway = FakeViewerPairingGateway(),
            prepareGateway = FakeViewerPrepareGateway(),
            mirrorGateway = FakeViewerMirrorGateway(sessionGateway),
            settingsGateway = settingsGateway,
            diagnosticsGateway = FakeViewerDiagnosticsGateway()
        )
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(
                    windowSizeClass = compactSize,
                    dependencies = deps,
                    startDestination = SettingsRoute
                )
            }
        }
        composeRule.waitForIdle()
        return settingsGateway
    }

    @Test
    fun hubNavigatesToStreamAndRecordingSubScreensAndSyncsSummaries() {
        val settingsGateway = mountSettingsHub()

        composeRule.onNodeWithText("Auto · Audio off").assertIsDisplayed()
        composeRule.onNodeWithText("HUD off").assertIsDisplayed()

        // 1. Connection & Stream
        composeRule.onNodeWithText("Connection & Stream").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Audio forwarding").performClick()
        composeRule.onNodeWithText("Max").performClick()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("HEVC"))
        composeRule.onNodeWithText("HEVC").performClick()
        composeRule.onNodeWithText("75%").performClick()
        composeRule.onNodeWithText("12 Mbps").performClick()
        composeRule.waitForIdle()

        assertTrue(settingsGateway.mutablePrefs.value.audioForwardingEnabled)
        assertEquals(StreamQualityPreset.MAX, settingsGateway.mutablePrefs.value.qualityPreset)
        assertEquals(
            StreamCodecPreference.HEVC,
            settingsGateway.mutablePrefs.value.streamCodecPreference
        )
        assertEquals(0.75f, settingsGateway.mutablePrefs.value.streamResolutionScale, 0.001f)
        assertEquals(12, settingsGateway.mutablePrefs.value.customBitrateMbps)

        composeRule.onNodeWithContentDescription("Navigate back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Max · Audio on").assertIsDisplayed()

        // 2. Recording, Overlay & Toolbox
        composeRule.onNodeWithText("Recording, Overlay & Toolbox").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Record device audio").performClick()
        composeRule.onNodeWithText("Show performance HUD").performClick()
        composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasText("Reset toolbox to defaults"))
        composeRule.onNodeWithText("Screenshot").performClick()
        composeRule.waitForIdle()
        assertFalse(settingsGateway.mutablePrefs.value.recordingIncludeAudio)
        assertTrue(settingsGateway.mutablePrefs.value.hudEnabled)
        assertFalse(
            ToolboxAction.Screenshot in settingsGateway.mutablePrefs.value.enabledToolboxActions
        )

        composeRule.onNodeWithText("Reset toolbox to defaults").performClick()
        composeRule.waitForIdle()
        assertTrue(
            ToolboxAction.Screenshot in settingsGateway.mutablePrefs.value.enabledToolboxActions
        )

        composeRule.onNodeWithContentDescription("Navigate back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("HUD on").assertIsDisplayed()
    }

    @Test
    fun hubNavigatesToDevicesDataAndAppLegalSubScreensAndSyncsSummaries() {
        val device = sampleDevice(
            id = "dev-redmi",
            displayName = "REDMI Note 10 Pro",
            model = "M2101K6G",
            lastSeen = 9_000L
        )
        val store = InMemoryDeviceStore().apply { upsert(device) }
        val settingsGateway = mountSettingsHub(store)

        composeRule.onNodeWithText("REDMI Note 10 Pro").assertIsDisplayed()
        composeRule.onNodeWithText("1 device").assertIsDisplayed()

        // 3. Devices & Security via paired host card
        composeRule.onNodeWithText("REDMI Note 10 Pro").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Unlock helper").assertIsDisplayed()
        composeRule.onNodeWithText("Paired devices").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Navigate back").performClick()
        composeRule.waitForIdle()

        // 4. Data & Diagnostics
        composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasText("Data & Diagnostics"))
        composeRule.onNodeWithText("Data & Diagnostics").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("File & photo recovery").performClick()
        composeRule.onNodeWithText("Sync host clipboard here").performClick()
        composeRule.waitForIdle()
        assertFalse(settingsGateway.mutablePrefs.value.fileRecoveryEnabled)
        assertTrue(settingsGateway.mutablePrefs.value.clipboardHostToViewerEnabled)
        composeRule.onNodeWithText("Open Diagnostics").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Stream stats").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Navigate back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Navigate back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Off").assertIsDisplayed()

        // 5. App & Legal
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("App & Legal"))
        composeRule.onNodeWithText(BuildConfig.VERSION_NAME).assertIsDisplayed()
        composeRule.onNodeWithText("App & Legal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(
            "VeloCast Viewer ${BuildConfig.VERSION_NAME}"
        ).assertIsDisplayed()
        composeRule.onNodeWithText("View introduction again").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Control your devices from here").assertIsDisplayed()
    }

    @Test
    fun hubHidesPairedHostSummaryCardWhenNoDevicesArePaired() {
        mountSettingsHub()

        assertEquals(
            0,
            composeRule.onAllNodesWithText("Paired host", substring = true)
                .fetchSemanticsNodes()
                .size
        )
        composeRule.onNodeWithText("No devices").assertIsDisplayed()
    }

    @Test
    fun devicesAndSecuritySubScreenSupportsUnlockPinAndRevokeDialogs() {
        val device = sampleDevice(id = "dev-sec", displayName = "Pixel 4a", model = "Pixel 4a")
        val store = InMemoryDeviceStore().apply { upsert(device) }
        val pinStore = InMemoryUnlockPinStore()
        mountSettingsHub(store, pinStore)

        composeRule.onNodeWithText("Devices & Unlock Helper").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Set up PIN").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Save PIN anyway").performClick()
        composeRule.waitForIdle()
        listOf("1", "3", "5", "7").forEach { digit ->
            composeRule.onNodeWithText(digit).performClick()
        }
        composeRule.onNodeWithContentDescription("Confirm PIN").performClick()
        composeRule.waitForIdle()
        assertTrue(pinStore.hasPin(device.id))
        composeRule.onNodeWithText("Change PIN").assertIsDisplayed()

        composeRule.onNodeWithText("Revoke").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Revoke Pixel 4a?").assertIsDisplayed()
        composeRule.onAllNodesWithText("Revoke")[1].performClick()
        composeRule.waitForIdle()

        assertNull(store.get(device.id))
        assertFalse(pinStore.hasPin(device.id))
    }

    @Test
    fun recordingSubfolderInputSanitizesAndAppliesFolder() {
        val settingsGateway = mountSettingsHub()

        composeRule.onNodeWithText("Recording, Overlay & Toolbox").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Subfolder name").performTextClearance()
        composeRule.onNodeWithText("Subfolder name").performTextInput("Movies/../Demo Clips")
        composeRule.onNodeWithText("Apply folder").performClick()
        composeRule.waitForIdle()

        assertEquals("Demo Clips", settingsGateway.mutablePrefs.value.recordingSubfolder)
        composeRule.onNode(hasScrollAction()).assertIsDisplayed()
    }
}
