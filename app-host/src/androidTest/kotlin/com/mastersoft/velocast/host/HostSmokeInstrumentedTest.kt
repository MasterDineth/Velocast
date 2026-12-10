package com.mastersoft.velocast.host

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mastersoft.velocast.host.checklist.BatterySnapshot
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.GuideIntentFactory
import com.mastersoft.velocast.host.checklist.GuideTarget
import com.mastersoft.velocast.host.checklist.OptionalLauncherAvailability
import com.mastersoft.velocast.host.checklist.SettingReadResult
import com.mastersoft.velocast.host.checklist.SettingsReader
import com.mastersoft.velocast.host.checklist.WifiSnapshot
import com.mastersoft.velocast.host.notification.RegressionNotifier
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.HostTestOverrides
import com.mastersoft.velocast.host.status.InMemoryHostStatusStore
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.host.status.ServerStatusClient
import com.mastersoft.velocast.host.ui.screens.ADVANCED_LIST_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith

/**
 * Instrumentation smoke test launching `:app-host` with a fake [SettingsReader] injected via
 * [HostTestOverrides], stepping through First run -> Prepare checklist -> Fix next item ->
 * Status home -> Advanced -> Reset confirmation dialog.
 */
@RunWith(AndroidJUnit4::class)
class HostSmokeInstrumentedTest {

    @get:Rule(order = 0)
    val fakeHostEnvRule = object : TestWatcher() {
        override fun starting(description: Description) {
            val appContext =
                InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            HostPreferences(appContext).clearAll()
            val fakeReader = SmokeFakeSettingsReader().apply {
                configureAllReady()
                globalLongs[ChecklistEngine.SETTING_ADB_ALLOWED_CONNECTION_TIME] =
                    SettingReadResult.Found(604_800_000L)
            }
            val noOpNotifier = object : RegressionNotifier {
                override fun notifyRegressions(
                    newlyRegressed: Set<ChecklistItemId>,
                    allRegressed: Set<ChecklistItemId>
                ) = Unit

                override fun clearNotification() = Unit
            }
            val fakeStatusClient = object : ServerStatusClient {
                override suspend fun queryStatus(port: Int): ServerProcessState =
                    ServerProcessState.Stopped
            }
            val noOpGuideFactory = object : GuideIntentFactory {
                override fun createIntent(target: GuideTarget): Intent? = null
            }
            HostTestOverrides.statusRepository = HostStatusRepository(
                engine = ChecklistEngine(fakeReader, noOpGuideFactory),
                settingsReader = fakeReader,
                serverStatusClient = fakeStatusClient,
                statusStore = InMemoryHostStatusStore(),
                regressionNotifier = noOpNotifier
            )
        }

        override fun finished(description: Description) {
            HostTestOverrides.reset()
            val appContext =
                InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            HostPreferences(appContext).clearAll()
        }
    }

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<HostMainActivity>()

    @Test
    fun walkFirstRunPrepareFixNextStatusAndAdvanced() {
        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText("Skip")
        }
        composeRule.onNodeWithText("Skip").performClick()

        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText("Fix next item")
        }
        composeRule.onNodeWithText("Fix next item").performClick()

        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText("View status")
        }
        composeRule.onNodeWithText("View status").performClick()

        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText("Ready to connect")
        }
        composeRule.onNodeWithText("Ready to connect").assertIsDisplayed()
        composeRule.onNodeWithText("192.168.1.42:27183").assertIsDisplayed()

        composeRule.onNodeWithText("Advanced launch & viewers")
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText("ADB (Default)")
        }
        composeRule.onNodeWithText("Shizuku (Optional)").assertIsDisplayed()
        composeRule.onNodeWithText("Root (Optional · Advanced)").assertIsDisplayed()

        composeRule.onNodeWithTag(ADVANCED_LIST_TAG)
            .performScrollToNode(hasText("Reset"))
        composeRule.onNodeWithText("Reset").performClick()
        composeRule.onNodeWithText("Reset all VeloCast setup?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
    }

    @Test
    fun checklistDisplaysNeedsActionAndDoneStatesFromFakeSettingsReader() {
        val appContext =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val fakeReader = SmokeFakeSettingsReader().apply {
            configureAllReady()
            globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(0)
            globalInts[ChecklistEngine.SETTING_STAY_ON_WHILE_PLUGGED_IN] =
                SettingReadResult.Found(0)
        }
        val noOpNotifier = object : RegressionNotifier {
            override fun notifyRegressions(
                newlyRegressed: Set<ChecklistItemId>,
                allRegressed: Set<ChecklistItemId>
            ) = Unit

            override fun clearNotification() = Unit
        }
        val fakeStatusClient = object : ServerStatusClient {
            override suspend fun queryStatus(port: Int): ServerProcessState =
                ServerProcessState.Stopped
        }
        val noOpGuideFactory = object : GuideIntentFactory {
            override fun createIntent(target: GuideTarget): Intent? = null
        }
        HostPreferences(appContext).firstRunCompleted = true
        HostTestOverrides.statusRepository = HostStatusRepository(
            engine = ChecklistEngine(fakeReader, noOpGuideFactory),
            settingsReader = fakeReader,
            serverStatusClient = fakeStatusClient,
            statusStore = InMemoryHostStatusStore(),
            regressionNotifier = noOpNotifier
        )

        composeRule.activityRule.scenario.recreate()
        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText("Fix next item")
        }
        composeRule.onNodeWithText("Wireless debugging").assertIsDisplayed()
        composeRule.onNodeWithText("Keep awake while charging").assertIsDisplayed()
        composeRule.onNodeWithText("Fix next item").performClick()
        composeRule.onNodeWithText("Fix next item").performClick()

        composeRule.waitUntil(timeoutMillis = WAIT_TIMEOUT_MS) {
            hasNodeWithText("View status")
        }
    }

    private fun hasNodeWithText(text: String): Boolean = runCatching {
        composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }.getOrDefault(false)

    private companion object {
        const val WAIT_TIMEOUT_MS = 10_000L
    }
}

private class SmokeFakeSettingsReader : SettingsReader {
    val globalInts = LinkedHashMap<String, SettingReadResult<Int>>()
    val globalLongs = LinkedHashMap<String, SettingReadResult<Long>>()
    var writeSecureSettingsGranted: Boolean? = true

    override fun readGlobalInt(name: String): SettingReadResult<Int> =
        globalInts[name] ?: SettingReadResult.NotSet

    override fun readGlobalLong(name: String): SettingReadResult<Long> =
        globalLongs[name] ?: SettingReadResult.NotSet

    override fun writeGlobalInt(name: String, value: Int): Boolean {
        globalInts[name] = SettingReadResult.Found(value)
        return true
    }

    override fun writeGlobalLong(name: String, value: Long): Boolean {
        globalLongs[name] = SettingReadResult.Found(value)
        return true
    }

    override fun hasWriteSecureSettings(): Boolean? = writeSecureSettingsGranted

    override fun isIgnoringBatteryOptimizations(): Boolean? = true

    override fun areNotificationsEnabled(): Boolean? = true

    override fun isBootReceiverReady(): Boolean? = true

    override fun readWifiState(): WifiSnapshot =
        WifiSnapshot(isConnected = true, ipv4Address = "192.168.1.42")

    override fun readBatteryState(): BatterySnapshot? =
        BatterySnapshot(levelPercent = 90, isCharging = true)

    override fun readOptionalLauncherAvailability(): OptionalLauncherAvailability =
        OptionalLauncherAvailability.NONE

    fun configureAllReady() {
        globalInts[ChecklistEngine.SETTING_DEV_OPTIONS_ENABLED] = SettingReadResult.Found(1)
        globalInts[ChecklistEngine.SETTING_ADB_ENABLED] = SettingReadResult.Found(1)
        globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(1)
        globalLongs[ChecklistEngine.SETTING_ADB_ALLOWED_CONNECTION_TIME] =
            SettingReadResult.Found(0L)
        globalInts[ChecklistEngine.SETTING_STAY_ON_WHILE_PLUGGED_IN] =
            SettingReadResult.Found(ChecklistEngine.STAY_AWAKE_ALL_PLUGGED_TYPES)
    }
}
