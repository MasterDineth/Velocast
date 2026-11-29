package com.mastersoft.velocast.host.checklist

import android.content.Intent
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.status.HostReadiness

/**
 * In-process readiness engine for the old-phone Host app (`RQ-02`, `RQ-05`, `RQ-07`, `RQ-10`).
 *
 * Evaluates all prerequisites via [SettingsReader], repairs `Settings.Global` items directly when
 * `WRITE_SECURE_SETTINGS` is granted (always re-checking afterwards), and returns Settings guide
 * [Intent]s when user action is required.
 */
class ChecklistEngine(settingsReader: SettingsReader, guideIntentFactory: GuideIntentFactory) {
    val items: List<ChecklistItem> =
        ChecklistItemFactory.buildAll(settingsReader, guideIntentFactory)
    private val itemsById: Map<ChecklistItemId, ChecklistItem> = items.associateBy { it.id }

    fun item(id: ChecklistItemId): ChecklistItem =
        requireNotNull(itemsById[id]) { "Unknown checklist item: $id" }

    fun evaluateAll(nowEpochMs: Long = System.currentTimeMillis()): ChecklistSnapshot {
        val states = LinkedHashMap<ChecklistItemId, ItemState>(items.size)
        for (item in items) {
            states[item.id] = item.check()
        }
        return ChecklistSnapshot(states = states, checkedAtEpochMs = nowEpochMs)
    }

    fun evaluateItem(id: ChecklistItemId): ItemState = item(id).check()

    fun fixItem(id: ChecklistItemId): FixResult = item(id).fix()

    fun guideFor(id: ChecklistItemId): Intent? = item(id).guide()

    fun nextActionableItem(snapshot: ChecklistSnapshot): ChecklistItem? =
        items.firstOrNull { item ->
            item.isRequired && snapshot.states[item.id] == ItemState.NeedsAction
        } ?: items.firstOrNull { item ->
            item.isRequired && snapshot.states[item.id] == ItemState.Unknown
        }

    fun computeReadiness(states: Map<ChecklistItemId, ItemState>): HostReadiness {
        val requiredItems = items.filter { it.isRequired }
        return when {
            requiredItems.any { states[it.id] == ItemState.NeedsAction } ->
                HostReadiness.NEEDS_ATTENTION

            requiredItems.all { states[it.id] == ItemState.Done } ->
                HostReadiness.READY

            else -> HostReadiness.UNKNOWN
        }
    }

    companion object {
        const val SETTING_DEV_OPTIONS_ENABLED = "development_settings_enabled"
        const val SETTING_ADB_ENABLED = "adb_enabled"
        const val SETTING_ADB_WIFI_ENABLED = "adb_wifi_enabled"
        const val SETTING_ADB_ALLOWED_CONNECTION_TIME = "adb_allowed_connection_time"
        const val SETTING_STAY_ON_WHILE_PLUGGED_IN = "stay_on_while_plugged_in"
        const val STAY_AWAKE_ALL_PLUGGED_TYPES = 7
    }
}

private object ChecklistItemFactory {
    private const val DISABLED_FLAG = 0
    private const val ENABLED_FLAG = 1
    private const val DISABLED_AUTH_TIMEOUT = 0L

    fun buildAll(
        settingsReader: SettingsReader,
        guideIntentFactory: GuideIntentFactory
    ): List<ChecklistItem> = buildDebuggingSettingItems(settingsReader, guideIntentFactory) +
        buildPowerAndAuthSettingItems(settingsReader, guideIntentFactory) +
        buildSystemAndPermissionItems(settingsReader, guideIntentFactory) +
        buildOptionalItems(settingsReader, guideIntentFactory)

    private fun buildDebuggingSettingItems(
        settingsReader: SettingsReader,
        guideIntentFactory: GuideIntentFactory
    ): List<ChecklistItem> = listOf(
        buildGlobalIntItem(
            settingsReader = settingsReader,
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.DEV_OPTIONS_ENABLED,
            titleRes = R.string.checklist_dev_options_title,
            reasonRes = R.string.checklist_dev_options_reason,
            settingKey = ChecklistEngine.SETTING_DEV_OPTIONS_ENABLED,
            desiredValue = ENABLED_FLAG,
            predicate = { it == ENABLED_FLAG },
            guideTarget = GuideTarget.DEVICE_INFO,
            needsUserReason = "Enable Developer options in Settings > About phone."
        ),
        buildGlobalIntItem(
            settingsReader = settingsReader,
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.USB_DEBUGGING,
            titleRes = R.string.checklist_usb_debugging_title,
            reasonRes = R.string.checklist_usb_debugging_reason,
            settingKey = ChecklistEngine.SETTING_ADB_ENABLED,
            desiredValue = ENABLED_FLAG,
            predicate = { it == ENABLED_FLAG },
            guideTarget = GuideTarget.DEVELOPER_OPTIONS,
            needsUserReason = "Enable USB debugging in Developer options."
        ),
        buildGlobalIntItem(
            settingsReader = settingsReader,
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.WIRELESS_DEBUGGING,
            titleRes = R.string.checklist_wireless_debugging_title,
            reasonRes = R.string.checklist_wireless_debugging_reason,
            settingKey = ChecklistEngine.SETTING_ADB_WIFI_ENABLED,
            desiredValue = ENABLED_FLAG,
            predicate = { it == ENABLED_FLAG },
            guideTarget = GuideTarget.DEVELOPER_OPTIONS,
            needsUserReason = "Enable Wireless debugging in Developer options."
        )
    )

    private fun buildPowerAndAuthSettingItems(
        settingsReader: SettingsReader,
        guideIntentFactory: GuideIntentFactory
    ): List<ChecklistItem> = listOf(
        buildGlobalLongItem(
            settingsReader = settingsReader,
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.NO_AUTH_TIMEOUT,
            titleRes = R.string.checklist_no_auth_timeout_title,
            reasonRes = R.string.checklist_no_auth_timeout_reason,
            settingKey = ChecklistEngine.SETTING_ADB_ALLOWED_CONNECTION_TIME,
            desiredValue = DISABLED_AUTH_TIMEOUT,
            predicate = { it == DISABLED_AUTH_TIMEOUT },
            guideTarget = GuideTarget.DEVELOPER_OPTIONS,
            needsUserReason = "Turn on 'Disable adb authorization timeout' in Developer options."
        ),
        buildGlobalIntItem(
            settingsReader = settingsReader,
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.STAY_AWAKE_WHILE_CHARGING,
            titleRes = R.string.checklist_stay_awake_title,
            reasonRes = R.string.checklist_stay_awake_reason,
            settingKey = ChecklistEngine.SETTING_STAY_ON_WHILE_PLUGGED_IN,
            desiredValue = ChecklistEngine.STAY_AWAKE_ALL_PLUGGED_TYPES,
            predicate = { it != DISABLED_FLAG },
            guideTarget = GuideTarget.DEVELOPER_OPTIONS,
            needsUserReason = "Turn on 'Stay awake' while charging in Developer options."
        )
    )

    private fun buildSystemAndPermissionItems(
        settingsReader: SettingsReader,
        guideIntentFactory: GuideIntentFactory
    ): List<ChecklistItem> = listOf(
        buildBooleanItem(
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.BATTERY_OPTIMISATION_OFF,
            titleRes = R.string.checklist_battery_opt_title,
            reasonRes = R.string.checklist_battery_opt_reason,
            guideTarget = GuideTarget.BATTERY_OPTIMISATION,
            needsUserReason = "Disable battery optimisation for VeloCast Host in Settings.",
            reader = { settingsReader.isIgnoringBatteryOptimizations() }
        ),
        buildBooleanItem(
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.NOTIFICATIONS_ALLOWED,
            titleRes = R.string.checklist_notifications_title,
            reasonRes = R.string.checklist_notifications_reason,
            guideTarget = GuideTarget.APP_NOTIFICATIONS,
            needsUserReason = "Allow notifications for VeloCast Host in Settings.",
            reader = { settingsReader.areNotificationsEnabled() }
        ),
        buildBooleanItem(
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.SECURE_SETTINGS_GRANTED,
            titleRes = R.string.checklist_secure_settings_title,
            reasonRes = R.string.checklist_secure_settings_reason,
            guideTarget = GuideTarget.NONE,
            needsUserReason = "Connect the viewer once over ADB so Prepare can grant " +
                "WRITE_SECURE_SETTINGS.",
            reader = { settingsReader.hasWriteSecureSettings() }
        ),
        buildBooleanItem(
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.BOOT_RECEIVER_READY,
            titleRes = R.string.checklist_boot_receiver_title,
            reasonRes = R.string.checklist_boot_receiver_reason,
            guideTarget = GuideTarget.APP_DETAILS,
            needsUserReason = "Ensure VeloCast Host is allowed to start after boot in App info.",
            reader = { settingsReader.isBootReceiverReady() }
        ),
        buildBooleanItem(
            guideIntentFactory = guideIntentFactory,
            id = ChecklistItemId.WIFI_CONNECTED,
            titleRes = R.string.checklist_wifi_connected_title,
            reasonRes = R.string.checklist_wifi_connected_reason,
            guideTarget = GuideTarget.WIFI_SETTINGS,
            needsUserReason = "Connect this old phone to Wi-Fi in Settings.",
            reader = { settingsReader.readWifiState().isConnected }
        )
    )

    private fun buildOptionalItems(
        settingsReader: SettingsReader,
        guideIntentFactory: GuideIntentFactory
    ): List<ChecklistItem> = listOf(
        buildChargingItem(settingsReader, guideIntentFactory),
        buildOptionalLauncherItem(settingsReader, guideIntentFactory)
    )

    private fun buildGlobalIntItem(
        settingsReader: SettingsReader,
        guideIntentFactory: GuideIntentFactory,
        id: ChecklistItemId,
        titleRes: Int,
        reasonRes: Int,
        settingKey: String,
        desiredValue: Int,
        predicate: (Int) -> Boolean,
        guideTarget: GuideTarget,
        needsUserReason: String
    ): ChecklistItem {
        val checkAction: () -> ItemState = {
            when (val res = settingsReader.readGlobalInt(settingKey)) {
                is SettingReadResult.Found ->
                    if (predicate(res.value)) ItemState.Done else ItemState.NeedsAction

                SettingReadResult.NotSet -> ItemState.NeedsAction

                SettingReadResult.Unreadable -> ItemState.Unknown
            }
        }
        val guideAction: () -> Intent? = { guideIntentFactory.createIntent(guideTarget) }
        val fixAction: () -> FixResult = {
            fixWithSecureSettings(
                settingsReader = settingsReader,
                settingKey = settingKey,
                checkAction = checkAction,
                guideAction = guideAction,
                needsUserReason = needsUserReason,
                writeAction = { settingsReader.writeGlobalInt(settingKey, desiredValue) }
            )
        }
        return ChecklistItem(
            id = id,
            titleRes = titleRes,
            reasonRes = reasonRes,
            isRequired = true,
            checkAction = checkAction,
            fixAction = fixAction,
            guideAction = guideAction
        )
    }

    private fun buildGlobalLongItem(
        settingsReader: SettingsReader,
        guideIntentFactory: GuideIntentFactory,
        id: ChecklistItemId,
        titleRes: Int,
        reasonRes: Int,
        settingKey: String,
        desiredValue: Long,
        predicate: (Long) -> Boolean,
        guideTarget: GuideTarget,
        needsUserReason: String
    ): ChecklistItem {
        val checkAction: () -> ItemState = {
            when (val res = settingsReader.readGlobalLong(settingKey)) {
                is SettingReadResult.Found ->
                    if (predicate(res.value)) ItemState.Done else ItemState.NeedsAction

                SettingReadResult.NotSet -> ItemState.NeedsAction

                SettingReadResult.Unreadable -> ItemState.Unknown
            }
        }
        val guideAction: () -> Intent? = { guideIntentFactory.createIntent(guideTarget) }
        val fixAction: () -> FixResult = {
            fixWithSecureSettings(
                settingsReader = settingsReader,
                settingKey = settingKey,
                checkAction = checkAction,
                guideAction = guideAction,
                needsUserReason = needsUserReason,
                writeAction = { settingsReader.writeGlobalLong(settingKey, desiredValue) }
            )
        }
        return ChecklistItem(
            id = id,
            titleRes = titleRes,
            reasonRes = reasonRes,
            isRequired = true,
            checkAction = checkAction,
            fixAction = fixAction,
            guideAction = guideAction
        )
    }

    private fun fixWithSecureSettings(
        settingsReader: SettingsReader,
        settingKey: String,
        checkAction: () -> ItemState,
        guideAction: () -> Intent?,
        needsUserReason: String,
        writeAction: () -> Boolean
    ): FixResult = when {
        checkAction() == ItemState.Done -> FixResult.Fixed

        settingsReader.hasWriteSecureSettings() != true -> FixResult.NeedsUserAction(
            guideIntent = guideAction(),
            reason = needsUserReason
        )

        else -> {
            val wrote = writeAction()
            val verifiedState = checkAction()
            if (wrote && verifiedState == ItemState.Done) {
                FixResult.Fixed
            } else {
                FixResult.Failed(
                    reason = "Failed to verify $settingKey after applying fix " +
                        "(state=$verifiedState).",
                    stateAfterCheck = verifiedState
                )
            }
        }
    }

    private fun buildBooleanItem(
        guideIntentFactory: GuideIntentFactory,
        id: ChecklistItemId,
        titleRes: Int,
        reasonRes: Int,
        guideTarget: GuideTarget,
        needsUserReason: String,
        reader: () -> Boolean?
    ): ChecklistItem {
        val checkAction: () -> ItemState = {
            when (reader()) {
                true -> ItemState.Done
                false -> ItemState.NeedsAction
                null -> ItemState.Unknown
            }
        }
        val guideAction: () -> Intent? = { guideIntentFactory.createIntent(guideTarget) }
        val fixAction: () -> FixResult = {
            if (checkAction() == ItemState.Done) {
                FixResult.Fixed
            } else {
                FixResult.NeedsUserAction(
                    guideIntent = guideAction(),
                    reason = needsUserReason
                )
            }
        }
        return ChecklistItem(
            id = id,
            titleRes = titleRes,
            reasonRes = reasonRes,
            isRequired = true,
            checkAction = checkAction,
            fixAction = fixAction,
            guideAction = guideAction
        )
    }

    private fun buildChargingItem(
        settingsReader: SettingsReader,
        guideIntentFactory: GuideIntentFactory
    ): ChecklistItem {
        val checkAction: () -> ItemState = {
            val battery = settingsReader.readBatteryState()
            when {
                battery == null -> ItemState.Unknown
                battery.isCharging -> ItemState.Done
                else -> ItemState.Optional
            }
        }
        val guideAction: () -> Intent? = { guideIntentFactory.createIntent(GuideTarget.NONE) }
        val fixAction: () -> FixResult = {
            if (checkAction() == ItemState.Done) {
                FixResult.Fixed
            } else {
                FixResult.NeedsUserAction(
                    guideIntent = null,
                    reason = "Plug the old phone into a charger for long standby."
                )
            }
        }
        return ChecklistItem(
            id = ChecklistItemId.CHARGING_STATE,
            titleRes = R.string.checklist_charging_state_title,
            reasonRes = R.string.checklist_charging_state_reason,
            isRequired = false,
            checkAction = checkAction,
            fixAction = fixAction,
            guideAction = guideAction
        )
    }

    private fun buildOptionalLauncherItem(
        settingsReader: SettingsReader,
        guideIntentFactory: GuideIntentFactory
    ): ChecklistItem {
        val checkAction: () -> ItemState = {
            when (settingsReader.readOptionalLauncherAvailability()) {
                OptionalLauncherAvailability.SHIZUKU,
                OptionalLauncherAvailability.ROOT,
                OptionalLauncherAvailability.BOTH -> ItemState.Done

                OptionalLauncherAvailability.NONE -> ItemState.Optional

                OptionalLauncherAvailability.UNKNOWN -> ItemState.Unknown
            }
        }
        val guideAction: () -> Intent? = { guideIntentFactory.createIntent(GuideTarget.NONE) }
        val fixAction: () -> FixResult = {
            if (checkAction() == ItemState.Done) {
                FixResult.Fixed
            } else {
                FixResult.NeedsUserAction(
                    guideIntent = null,
                    reason = "Optionally install Shizuku or configure root for hands-free " +
                        "start after reboot."
                )
            }
        }
        return ChecklistItem(
            id = ChecklistItemId.OPTIONAL_LAUNCHER_AVAILABLE,
            titleRes = R.string.checklist_optional_launcher_title,
            reasonRes = R.string.checklist_optional_launcher_reason,
            isRequired = false,
            checkAction = checkAction,
            fixAction = fixAction,
            guideAction = guideAction
        )
    }
}
