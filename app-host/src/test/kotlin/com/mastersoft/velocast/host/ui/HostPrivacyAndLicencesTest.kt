@file:Suppress("MagicNumber")

package com.mastersoft.velocast.host.ui

import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.ui.navigation.AdvancedRoute
import com.mastersoft.velocast.host.ui.navigation.HostAppDependencies
import com.mastersoft.velocast.host.ui.navigation.HostNavHost
import com.mastersoft.velocast.host.ui.screens.ADVANCED_LIST_TAG
import com.mastersoft.velocast.host.ui.screens.HOST_PRIVACY_LIST_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
class HostPrivacyAndLicencesTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun advancedOpensHostPrivacyAndLicencesAndNavigatesBack() {
        val statusGateway = FakeHostStatusGateway()
        val deps = HostAppDependencies(
            prefsGateway = FakeHostPrefsGateway(),
            statusGateway = statusGateway,
            pairingGateway = FakeHostPairingGateway(),
            launcherGateway = FakeHostLauncherGateway(statusGateway.repository),
            trustGateway = FakeHostTrustGateway(),
            launchIntent = { true },
            openUrl = { true },
            copyText = { _, _ -> },
            shareText = {},
            appVersion = "2.2.0"
        )
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                HostNavHost(
                    windowSizeClass = compactSize,
                    dependencies = deps,
                    startDestination = AdvancedRoute
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ADVANCED_LIST_TAG)
            .performScrollToNode(hasText("Privacy & licences"))
        composeRule.onNodeWithText("Privacy & licences").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Privacy guarantees").assertIsDisplayed()
        composeRule.onNodeWithTag(HOST_PRIVACY_LIST_TAG)
            .performScrollToNode(hasText("HiddenApiBypass (6.1)"))
        composeRule.onNodeWithText("HiddenApiBypass (6.1)").assertIsDisplayed()
        composeRule.onNodeWithTag(HOST_PRIVACY_LIST_TAG)
            .performScrollToNode(hasText("Shizuku API & Provider (13.1.5)"))
        composeRule.onNodeWithText("Shizuku API & Provider (13.1.5)").assertIsDisplayed()
        composeRule.onNodeWithTag(HOST_PRIVACY_LIST_TAG)
            .performScrollToNode(hasText("libsu Core (6.0.0)"))
        composeRule.onNodeWithText("libsu Core (6.0.0)").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Navigate back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ADVANCED_LIST_TAG)
            .performScrollToNode(hasText("ADB (Default)"))
        composeRule.onNodeWithText("ADB (Default)").assertIsDisplayed()
    }
}
