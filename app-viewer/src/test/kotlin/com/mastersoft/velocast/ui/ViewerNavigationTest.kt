@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.launcher.adb.AdbQrPayload
import com.mastersoft.velocast.ui.navigation.DevicesRoute
import com.mastersoft.velocast.ui.navigation.OnboardingRoute
import com.mastersoft.velocast.ui.navigation.ViewerAppDependencies
import com.mastersoft.velocast.ui.navigation.ViewerNavHost
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
class ViewerNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun testDependencies(
        store: InMemoryDeviceStore = InMemoryDeviceStore(),
        onboardingGateway: FakeOnboardingGateway = FakeOnboardingGateway(),
        sessionGateway: FakeViewerSessionGateway = FakeViewerSessionGateway(),
        pairingGateway: FakeViewerPairingGateway = FakeViewerPairingGateway(),
        prepareGateway: FakeViewerPrepareGateway = FakeViewerPrepareGateway()
    ): ViewerAppDependencies = ViewerAppDependencies(
        deviceStore = store,
        onboardingGateway = onboardingGateway,
        sessionGateway = sessionGateway,
        pairingGateway = pairingGateway,
        prepareGateway = prepareGateway
    )

    @Test
    fun onboardingSkipNavigatesToDevicesEmptyState() {
        val onboardingGateway = FakeOnboardingGateway()
        val deps = testDependencies(onboardingGateway = onboardingGateway)
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(
                    windowSizeClass = compactSize,
                    dependencies = deps,
                    startDestination = OnboardingRoute
                )
            }
        }

        composeRule.onNodeWithText("Control your old phone from here").assertIsDisplayed()
        composeRule.onNodeWithText("Skip").performClick()
        composeRule.waitForIdle()

        assertEquals(1, onboardingGateway.completedCalls)
        composeRule.onNodeWithText("No old phones yet").assertIsDisplayed()
    }

    @Test
    fun bottomBarSwitchesBetweenDevicesGuideAndSettings() {
        val deps = testDependencies()
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(
                    windowSizeClass = compactSize,
                    dependencies = deps,
                    startDestination = DevicesRoute
                )
            }
        }

        composeRule.onNodeWithText("Guide").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pair with USB cable").assertIsDisplayed()

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Auto-connect on launch").assertIsDisplayed()

        composeRule.onNodeWithText("Devices").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("No old phones yet").assertIsDisplayed()
    }

    @Test
    fun addDeviceCodeFlowNavigatesThroughPrepareCheckToDeviceDetails() {
        val store = InMemoryDeviceStore()
        val pairingGateway = FakeViewerPairingGateway()
        pairingGateway.qrHandler = { onQr ->
            onQr(AdbQrPayload("studio-wait123456", "WaitPass1234"))
            CompletableDeferred<Device>().await()
        }
        pairingGateway.codeHandler = { host, port, _ ->
            val created = sampleDevice(
                id = "paired-pixel",
                displayName = "Bedroom Pixel",
                lastAddress = "$host:$port",
                preparedItems = emptySet()
            )
            store.upsert(created)
            created
        }
        val deps = testDependencies(store = store, pairingGateway = pairingGateway)
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(
                    windowSizeClass = compactSize,
                    dependencies = deps,
                    startDestination = DevicesRoute
                )
            }
        }

        composeRule.onNodeWithText("Add old phone").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Pairing code").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("IP address").performTextInput("192.168.1.42")
        composeRule.onNodeWithText("Pairing port").performTextInput("37123")
        composeRule.onNodeWithText("6-digit pairing code").performTextInput("123456")
        composeRule.onNodeWithText("Pair").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Prepare check").assertIsDisplayed()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Bedroom Pixel").assertIsDisplayed()
        composeRule.onNodeWithText("Edit name").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w960dp-h800dp-xxhdpi")
    fun expandedWindowSizeRendersListDetailTogether() {
        val store = InMemoryDeviceStore()
        store.upsert(
            sampleDevice(
                id = "dev-tablet",
                displayName = "Spare Pixel 5",
                model = "Pixel 5"
            )
        )
        val deps = testDependencies(store = store)
        val expandedSize = WindowSizeClass.calculateFromSize(DpSize(960.dp, 800.dp))

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(
                    windowSizeClass = expandedSize,
                    dependencies = deps,
                    startDestination = DevicesRoute
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(2, composeRule.onAllNodesWithText("Spare Pixel 5").fetchSemanticsNodes().size)
        composeRule.onNodeWithText("Edit name").assertIsDisplayed()
    }
}
