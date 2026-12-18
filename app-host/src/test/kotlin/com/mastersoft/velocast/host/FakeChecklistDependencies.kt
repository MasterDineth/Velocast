package com.mastersoft.velocast.host

import android.content.Intent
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
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.host.status.ServerStatusClient

class FakeSettingsReader : SettingsReader {
    val globalInts = LinkedHashMap<String, SettingReadResult<Int>>()
    val globalLongs = LinkedHashMap<String, SettingReadResult<Long>>()

    var writeSecureSettingsGranted: Boolean? = false
    var batteryOptimisationOff: Boolean? = false
    var notificationsAllowed: Boolean? = false
    var bootReceiverReady: Boolean? = false
    var wifiConnected: Boolean? = false
    var localWifiIp: String? = null
    var batteryState: BatterySnapshot? = BatterySnapshot(levelPercent = 80, isCharging = false)
    var optionalLauncher: OptionalLauncherAvailability = OptionalLauncherAvailability.NONE

    var allowGlobalWrites: Boolean = true
    var mutateOnSuccessfulWrite: Boolean = true
    val writeIntCalls = mutableListOf<Pair<String, Int>>()
    val writeLongCalls = mutableListOf<Pair<String, Long>>()

    override fun readGlobalInt(name: String): SettingReadResult<Int> =
        globalInts[name] ?: SettingReadResult.NotSet

    override fun readGlobalLong(name: String): SettingReadResult<Long> =
        globalLongs[name] ?: SettingReadResult.NotSet

    override fun writeGlobalInt(name: String, value: Int): Boolean {
        writeIntCalls += name to value
        if (!allowGlobalWrites) return false
        if (mutateOnSuccessfulWrite) {
            globalInts[name] = SettingReadResult.Found(value)
        }
        return true
    }

    override fun writeGlobalLong(name: String, value: Long): Boolean {
        writeLongCalls += name to value
        if (!allowGlobalWrites) return false
        if (mutateOnSuccessfulWrite) {
            globalLongs[name] = SettingReadResult.Found(value)
        }
        return true
    }

    override fun hasWriteSecureSettings(): Boolean? = writeSecureSettingsGranted

    override fun isIgnoringBatteryOptimizations(): Boolean? = batteryOptimisationOff

    override fun areNotificationsEnabled(): Boolean? = notificationsAllowed

    override fun isBootReceiverReady(): Boolean? = bootReceiverReady

    override fun readWifiState(): WifiSnapshot =
        WifiSnapshot(isConnected = wifiConnected, ipv4Address = localWifiIp)

    override fun readBatteryState(): BatterySnapshot? = batteryState

    override fun readOptionalLauncherAvailability(): OptionalLauncherAvailability = optionalLauncher

    fun configureAllReady() {
        globalInts[ChecklistEngine.SETTING_DEV_OPTIONS_ENABLED] = SettingReadResult.Found(1)
        globalInts[ChecklistEngine.SETTING_ADB_ENABLED] = SettingReadResult.Found(1)
        globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(1)
        globalLongs[ChecklistEngine.SETTING_ADB_ALLOWED_CONNECTION_TIME] =
            SettingReadResult.Found(0L)
        globalInts[ChecklistEngine.SETTING_STAY_ON_WHILE_PLUGGED_IN] =
            SettingReadResult.Found(ChecklistEngine.STAY_AWAKE_ALL_PLUGGED_TYPES)
        writeSecureSettingsGranted = true
        batteryOptimisationOff = true
        notificationsAllowed = true
        bootReceiverReady = true
        wifiConnected = true
        localWifiIp = "192.168.1.42"
        batteryState = BatterySnapshot(levelPercent = 95, isCharging = true)
        optionalLauncher = OptionalLauncherAvailability.SHIZUKU
    }
}

class FakeGuideIntentFactory : GuideIntentFactory {
    val requestedTargets = mutableListOf<GuideTarget>()

    override fun createIntent(target: GuideTarget): Intent? {
        requestedTargets += target
        return null
    }
}

class FakeServerStatusClient(
    var nextState: ServerProcessState = ServerProcessState.Stopped,
    var stopResult: Boolean = true
) : ServerStatusClient {
    val queriedPorts = mutableListOf<Int>()
    val stopRequestedPorts = mutableListOf<Int>()

    override suspend fun queryStatus(port: Int): ServerProcessState {
        queriedPorts += port
        return nextState
    }

    override suspend fun requestStop(port: Int): Boolean {
        stopRequestedPorts += port
        return stopResult
    }
}

class FakeRegressionNotifier : RegressionNotifier {
    data class NotificationEvent(
        val newlyRegressed: Set<ChecklistItemId>,
        val allRegressed: Set<ChecklistItemId>
    )

    val notifications = mutableListOf<NotificationEvent>()
    var clearCount = 0

    override fun notifyRegressions(
        newlyRegressed: Set<ChecklistItemId>,
        allRegressed: Set<ChecklistItemId>
    ) {
        notifications += NotificationEvent(
            newlyRegressed = newlyRegressed.toSet(),
            allRegressed = allRegressed.toSet()
        )
    }

    override fun clearNotification() {
        clearCount += 1
    }
}
