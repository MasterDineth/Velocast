package com.mastersoft.velocast.host

import com.mastersoft.velocast.host.checklist.BatterySnapshot
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.FixResult
import com.mastersoft.velocast.host.checklist.GuideTarget
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.checklist.OptionalLauncherAvailability
import com.mastersoft.velocast.host.checklist.SettingReadResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecklistItemsTest {

    @Test
    fun `dev options enabled check covers done needsAction and unknown`() {
        val reader = FakeSettingsReader()
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())
        val item = engine.item(ChecklistItemId.DEV_OPTIONS_ENABLED)

        assertEquals(ItemState.NeedsAction, item.check())

        reader.globalInts[ChecklistEngine.SETTING_DEV_OPTIONS_ENABLED] = SettingReadResult.Found(0)
        assertEquals(ItemState.NeedsAction, item.check())

        reader.globalInts[ChecklistEngine.SETTING_DEV_OPTIONS_ENABLED] = SettingReadResult.Found(1)
        assertEquals(ItemState.Done, item.check())

        reader.globalInts[ChecklistEngine.SETTING_DEV_OPTIONS_ENABLED] =
            SettingReadResult.Unreadable
        assertEquals(ItemState.Unknown, item.check())
    }

    @Test
    fun `usb debugging check covers done needsAction and unknown`() {
        val reader = FakeSettingsReader()
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())
        val item = engine.item(ChecklistItemId.USB_DEBUGGING)

        assertEquals(ItemState.NeedsAction, item.check())

        reader.globalInts[ChecklistEngine.SETTING_ADB_ENABLED] = SettingReadResult.Found(1)
        assertEquals(ItemState.Done, item.check())

        reader.globalInts[ChecklistEngine.SETTING_ADB_ENABLED] = SettingReadResult.Unreadable
        assertEquals(ItemState.Unknown, item.check())
    }

    @Test
    fun `wireless debugging check covers done needsAction and unknown`() {
        val reader = FakeSettingsReader()
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())
        val item = engine.item(ChecklistItemId.WIRELESS_DEBUGGING)

        assertEquals(ItemState.NeedsAction, item.check())

        reader.globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(1)
        assertEquals(ItemState.Done, item.check())

        reader.globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Unreadable
        assertEquals(ItemState.Unknown, item.check())
    }

    @Test
    fun `no auth timeout check requires zero long value`() {
        val reader = FakeSettingsReader()
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())
        val item = engine.item(ChecklistItemId.NO_AUTH_TIMEOUT)

        assertEquals(ItemState.NeedsAction, item.check())

        reader.globalLongs[ChecklistEngine.SETTING_ADB_ALLOWED_CONNECTION_TIME] =
            SettingReadResult.Found(604_800_000L)
        assertEquals(ItemState.NeedsAction, item.check())

        reader.globalLongs[ChecklistEngine.SETTING_ADB_ALLOWED_CONNECTION_TIME] =
            SettingReadResult.Found(0L)
        assertEquals(ItemState.Done, item.check())

        reader.globalLongs[ChecklistEngine.SETTING_ADB_ALLOWED_CONNECTION_TIME] =
            SettingReadResult.Unreadable
        assertEquals(ItemState.Unknown, item.check())
    }

    @Test
    fun `stay awake while charging check accepts any non zero bitmask`() {
        val reader = FakeSettingsReader()
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())
        val item = engine.item(ChecklistItemId.STAY_AWAKE_WHILE_CHARGING)

        reader.globalInts[ChecklistEngine.SETTING_STAY_ON_WHILE_PLUGGED_IN] =
            SettingReadResult.Found(0)
        assertEquals(ItemState.NeedsAction, item.check())

        reader.globalInts[ChecklistEngine.SETTING_STAY_ON_WHILE_PLUGGED_IN] =
            SettingReadResult.Found(2)
        assertEquals(ItemState.Done, item.check())

        reader.globalInts[ChecklistEngine.SETTING_STAY_ON_WHILE_PLUGGED_IN] =
            SettingReadResult.Unreadable
        assertEquals(ItemState.Unknown, item.check())
    }

    @Test
    fun `boolean checklist items map true false and null`() {
        val reader = FakeSettingsReader()
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())

        val cases: List<Pair<ChecklistItemId, (Boolean?) -> Unit>> = listOf(
            ChecklistItemId.BATTERY_OPTIMISATION_OFF to { v -> reader.batteryOptimisationOff = v },
            ChecklistItemId.NOTIFICATIONS_ALLOWED to { v -> reader.notificationsAllowed = v },
            ChecklistItemId.SECURE_SETTINGS_GRANTED to { v ->
                reader.writeSecureSettingsGranted = v
            },
            ChecklistItemId.BOOT_RECEIVER_READY to { v -> reader.bootReceiverReady = v },
            ChecklistItemId.WIFI_CONNECTED to { v -> reader.wifiConnected = v }
        )

        for ((id, setter) in cases) {
            val item = engine.item(id)
            setter(false)
            assertEquals("Expected NeedsAction for $id", ItemState.NeedsAction, item.check())

            setter(true)
            assertEquals("Expected Done for $id", ItemState.Done, item.check())

            setter(null)
            assertEquals("Expected Unknown for $id", ItemState.Unknown, item.check())
        }
    }

    @Test
    fun `charging state and optional launcher return Optional when absent`() {
        val reader = FakeSettingsReader()
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())

        val chargingItem = engine.item(ChecklistItemId.CHARGING_STATE)
        reader.batteryState = BatterySnapshot(levelPercent = 55, isCharging = false)
        assertEquals(ItemState.Optional, chargingItem.check())
        reader.batteryState = BatterySnapshot(levelPercent = 55, isCharging = true)
        assertEquals(ItemState.Done, chargingItem.check())
        reader.batteryState = null
        assertEquals(ItemState.Unknown, chargingItem.check())

        val launcherItem = engine.item(ChecklistItemId.OPTIONAL_LAUNCHER_AVAILABLE)
        reader.optionalLauncher = OptionalLauncherAvailability.NONE
        assertEquals(ItemState.Optional, launcherItem.check())
        reader.optionalLauncher = OptionalLauncherAvailability.SHIZUKU
        assertEquals(ItemState.Done, launcherItem.check())
        reader.optionalLauncher = OptionalLauncherAvailability.ROOT
        assertEquals(ItemState.Done, launcherItem.check())
        reader.optionalLauncher = OptionalLauncherAvailability.BOTH
        assertEquals(ItemState.Done, launcherItem.check())
        reader.optionalLauncher = OptionalLauncherAvailability.UNKNOWN
        assertEquals(ItemState.Unknown, launcherItem.check())
    }

    @Test
    fun `global setting fix writes directly when WRITE_SECURE_SETTINGS is granted`() {
        val reader = FakeSettingsReader()
        reader.writeSecureSettingsGranted = true
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())

        assertEquals(FixResult.Fixed, engine.fixItem(ChecklistItemId.WIRELESS_DEBUGGING))
        assertEquals(ItemState.Done, engine.evaluateItem(ChecklistItemId.WIRELESS_DEBUGGING))
        assertEquals(
            listOf(ChecklistEngine.SETTING_ADB_WIFI_ENABLED to 1),
            reader.writeIntCalls
        )

        assertEquals(FixResult.Fixed, engine.fixItem(ChecklistItemId.NO_AUTH_TIMEOUT))
        assertEquals(ItemState.Done, engine.evaluateItem(ChecklistItemId.NO_AUTH_TIMEOUT))
        assertEquals(
            listOf(ChecklistEngine.SETTING_ADB_ALLOWED_CONNECTION_TIME to 0L),
            reader.writeLongCalls
        )

        assertEquals(FixResult.Fixed, engine.fixItem(ChecklistItemId.STAY_AWAKE_WHILE_CHARGING))
        assertEquals(ItemState.Done, engine.evaluateItem(ChecklistItemId.STAY_AWAKE_WHILE_CHARGING))
    }

    @Test
    fun `fix never fakes success when write fails or post-check stays NeedsAction`() {
        val reader = FakeSettingsReader()
        reader.writeSecureSettingsGranted = true
        reader.mutateOnSuccessfulWrite = false
        val engine = ChecklistEngine(reader, FakeGuideIntentFactory())

        val unverifiedResult = engine.fixItem(ChecklistItemId.WIRELESS_DEBUGGING)
        assertTrue(unverifiedResult is FixResult.Failed)
        assertEquals(
            ItemState.NeedsAction,
            (unverifiedResult as FixResult.Failed).stateAfterCheck
        )

        reader.allowGlobalWrites = false
        val writeFailedResult = engine.fixItem(ChecklistItemId.NO_AUTH_TIMEOUT)
        assertTrue(writeFailedResult is FixResult.Failed)
        assertEquals(
            ItemState.NeedsAction,
            (writeFailedResult as FixResult.Failed).stateAfterCheck
        )
    }

    @Test
    fun `fix without WRITE_SECURE_SETTINGS returns NeedsUserAction and correct guide target`() {
        val reader = FakeSettingsReader()
        reader.writeSecureSettingsGranted = false
        val guideFactory = FakeGuideIntentFactory()
        val engine = ChecklistEngine(reader, guideFactory)

        val result = engine.fixItem(ChecklistItemId.WIRELESS_DEBUGGING)
        assertTrue(result is FixResult.NeedsUserAction)
        assertTrue(reader.writeIntCalls.isEmpty())
        assertEquals(listOf(GuideTarget.DEVELOPER_OPTIONS), guideFactory.requestedTargets)

        guideFactory.requestedTargets.clear()
        val expectedTargets = mapOf(
            ChecklistItemId.DEV_OPTIONS_ENABLED to GuideTarget.DEVICE_INFO,
            ChecklistItemId.USB_DEBUGGING to GuideTarget.DEVELOPER_OPTIONS,
            ChecklistItemId.WIRELESS_DEBUGGING to GuideTarget.DEVELOPER_OPTIONS,
            ChecklistItemId.NO_AUTH_TIMEOUT to GuideTarget.DEVELOPER_OPTIONS,
            ChecklistItemId.STAY_AWAKE_WHILE_CHARGING to GuideTarget.DEVELOPER_OPTIONS,
            ChecklistItemId.BATTERY_OPTIMISATION_OFF to GuideTarget.BATTERY_OPTIMISATION,
            ChecklistItemId.NOTIFICATIONS_ALLOWED to GuideTarget.APP_NOTIFICATIONS,
            ChecklistItemId.SECURE_SETTINGS_GRANTED to GuideTarget.NONE,
            ChecklistItemId.BOOT_RECEIVER_READY to GuideTarget.APP_DETAILS,
            ChecklistItemId.WIFI_CONNECTED to GuideTarget.WIFI_SETTINGS,
            ChecklistItemId.CHARGING_STATE to GuideTarget.NONE,
            ChecklistItemId.OPTIONAL_LAUNCHER_AVAILABLE to GuideTarget.NONE
        )

        for ((id, target) in expectedTargets) {
            guideFactory.requestedTargets.clear()
            engine.guideFor(id)
            assertEquals(
                "Wrong guide target for $id",
                listOf(target),
                guideFactory.requestedTargets
            )
        }
    }
}
