package com.mastersoft.velocast.host.status

import android.content.Context
import android.content.SharedPreferences
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.launcher.shizuku.ShizukuState
import com.mastersoft.velocast.launcher.shizuku.nextAction
import com.mastersoft.velocast.protocol.ProtocolV2

/** Persistence abstraction for the last known [HostStatus]. */
interface HostStatusStore {
    fun load(): HostStatus?

    fun save(status: HostStatus)
}

/** Thread-safe in-memory [HostStatusStore] for unit tests. */
class InMemoryHostStatusStore(initial: HostStatus? = null) : HostStatusStore {
    @Volatile
    private var snapshot: HostStatus? = initial

    override fun load(): HostStatus? = snapshot

    override fun save(status: HostStatus) {
        snapshot = status
    }
}

/**
 * [SharedPreferences]-backed [HostStatusStore] providing synchronous reads so the Host status
 * screen has an instant initial snapshot before live checks complete.
 */
class SharedPreferencesHostStatusStore(private val prefs: SharedPreferences) : HostStatusStore {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    override fun load(): HostStatus? {
        if (!prefs.getBoolean(KEY_HAS_STATUS, false)) {
            return null
        }
        val readiness = enumValueOrDefault(
            prefs.getString(KEY_READINESS, null),
            HostReadiness.UNKNOWN
        )
        val states = LinkedHashMap<ChecklistItemId, ItemState>(ChecklistItemId.entries.size)
        for (id in ChecklistItemId.entries) {
            val rawState = prefs.getString("$KEY_ITEM_PREFIX${id.storageKey}", null)
            if (rawState != null) {
                states[id] = enumValueOrDefault(rawState, ItemState.Unknown)
            }
        }
        val regressedKeys = prefs.getStringSet(KEY_REGRESSED_ITEMS, emptySet()).orEmpty()
        val regressed = regressedKeys.mapNotNullTo(LinkedHashSet()) { key ->
            ChecklistItemId.entries.firstOrNull { it.storageKey == key }
        }
        val method = enumValueOrDefault(
            prefs.getString(KEY_METHOD, null),
            HostLaunchMethod.ADB_WIFI
        )
        val lastSession = prefs.getLong(KEY_LAST_SESSION_MS, MISSING_LONG)
            .takeIf { it != MISSING_LONG }
        val pairedAt = prefs.getLong(KEY_PAIRED_AT_MS, MISSING_LONG)
            .takeIf { it != MISSING_LONG }
        val battery = prefs.getInt(KEY_BATTERY_PERCENT, MISSING_INT)
            .takeIf { it != MISSING_INT }
        val shizukuState = decodeShizukuState(prefs.getString(KEY_SHIZUKU_STATE, null))

        return HostStatus(
            readiness = readiness,
            checklistStates = states,
            regressedItems = regressed,
            address = prefs.getString(KEY_ADDRESS, null),
            port = prefs.getInt(KEY_PORT, ProtocolV2.DEFAULT_PORT),
            method = method,
            serverState = ServerProcessState.Stopped,
            shizukuState = shizukuState,
            shizukuNextAction = shizukuState.nextAction(),
            isRootAutoStartEnabled = prefs.getBoolean(KEY_ROOT_AUTO_START, false),
            hasPairedViewer = prefs.getBoolean(KEY_HAS_PAIRED_VIEWER, false),
            pairedViewerName = prefs.getString(KEY_PAIRED_VIEWER_NAME, null)
                ?.takeIf { it.isNotBlank() },
            pairedAtEpochMs = pairedAt,
            lastSessionEpochMs = lastSession,
            batteryPercent = battery,
            isCharging = prefs.getBoolean(KEY_IS_CHARGING, false),
            updatedAtEpochMs = prefs.getLong(KEY_UPDATED_AT_MS, 0L)
        )
    }

    override fun save(status: HostStatus) {
        val editor = prefs.edit()
            .putBoolean(KEY_HAS_STATUS, true)
            .putString(KEY_READINESS, status.readiness.name)
            .putStringSet(
                KEY_REGRESSED_ITEMS,
                status.regressedItems.mapTo(LinkedHashSet()) { it.storageKey }
            )
            .putString(KEY_ADDRESS, status.address)
            .putInt(KEY_PORT, status.port)
            .putString(KEY_METHOD, status.method.name)
            .putString(KEY_SHIZUKU_STATE, encodeShizukuState(status.shizukuState))
            .putBoolean(KEY_ROOT_AUTO_START, status.isRootAutoStartEnabled)
            .putBoolean(KEY_HAS_PAIRED_VIEWER, status.hasPairedViewer)
            .putString(KEY_PAIRED_VIEWER_NAME, status.pairedViewerName)
            .putLong(KEY_PAIRED_AT_MS, status.pairedAtEpochMs ?: MISSING_LONG)
            .putLong(KEY_LAST_SESSION_MS, status.lastSessionEpochMs ?: MISSING_LONG)
            .putInt(KEY_BATTERY_PERCENT, status.batteryPercent ?: MISSING_INT)
            .putBoolean(KEY_IS_CHARGING, status.isCharging)
            .putLong(KEY_UPDATED_AT_MS, status.updatedAtEpochMs)

        for (id in ChecklistItemId.entries) {
            val key = "$KEY_ITEM_PREFIX${id.storageKey}"
            val state = status.checklistStates[id]
            if (state != null) {
                editor.putString(key, state.name)
            } else {
                editor.remove(key)
            }
        }
        editor.apply()
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(raw: String?, default: T): T =
        if (raw == null) {
            default
        } else {
            enumValues<T>().firstOrNull { it.name == raw } ?: default
        }

    private fun encodeShizukuState(state: ShizukuState): String = when (state) {
        ShizukuState.NotInstalled -> "NotInstalled"
        ShizukuState.NotRunning -> "NotRunning"
        ShizukuState.PermissionNeeded -> "PermissionNeeded"
        ShizukuState.Ready -> "Ready"
    }

    private fun decodeShizukuState(raw: String?): ShizukuState = when (raw) {
        "NotRunning" -> ShizukuState.NotRunning
        "PermissionNeeded" -> ShizukuState.PermissionNeeded
        "Ready" -> ShizukuState.Ready
        else -> ShizukuState.NotInstalled
    }

    companion object {
        const val PREFS_NAME = "velocast_host_status"
        private const val KEY_HAS_STATUS = "has_status"
        private const val KEY_READINESS = "readiness"
        private const val KEY_ITEM_PREFIX = "item_"
        private const val KEY_REGRESSED_ITEMS = "regressed_items"
        private const val KEY_ADDRESS = "address"
        private const val KEY_PORT = "port"
        private const val KEY_METHOD = "method"
        private const val KEY_SHIZUKU_STATE = "shizuku_state"
        private const val KEY_ROOT_AUTO_START = "root_auto_start"
        private const val KEY_HAS_PAIRED_VIEWER = "has_paired_viewer"
        private const val KEY_PAIRED_VIEWER_NAME = "paired_viewer_name"
        private const val KEY_PAIRED_AT_MS = "paired_at_ms"
        private const val KEY_LAST_SESSION_MS = "last_session_ms"
        private const val KEY_BATTERY_PERCENT = "battery_percent"
        private const val KEY_IS_CHARGING = "is_charging"
        private const val KEY_UPDATED_AT_MS = "updated_at_ms"
        private const val MISSING_INT = -1
        private const val MISSING_LONG = -1L
    }
}
