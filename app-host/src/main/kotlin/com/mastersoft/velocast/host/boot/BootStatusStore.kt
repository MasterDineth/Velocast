package com.mastersoft.velocast.host.boot

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.protocol.ProtocolV2

/** Direct-Boot-safe persistence for [BootStatus] and configured post-boot launcher settings. */
interface BootStatusStore {
    fun load(): BootStatus

    fun save(status: BootStatus)

    fun loadConfiguredLauncher(): Pair<HostLaunchMethod, Int>

    fun saveConfiguredLauncher(method: HostLaunchMethod, port: Int)
}

/** Thread-safe in-memory [BootStatusStore] for unit tests. */
class InMemoryBootStatusStore(
    initialStatus: BootStatus = BootStatus(),
    initialMethod: HostLaunchMethod = HostLaunchMethod.ADB_WIFI,
    initialPort: Int = ProtocolV2.DEFAULT_PORT
) : BootStatusStore {
    private val lock = Any()
    private var status: BootStatus = initialStatus
    private var launcherConfig: Pair<HostLaunchMethod, Int> = initialMethod to initialPort

    override fun load(): BootStatus = synchronized(lock) { status }

    override fun save(status: BootStatus) {
        synchronized(lock) {
            this.status = status
        }
    }

    override fun loadConfiguredLauncher(): Pair<HostLaunchMethod, Int> =
        synchronized(lock) { launcherConfig }

    override fun saveConfiguredLauncher(method: HostLaunchMethod, port: Int) {
        synchronized(lock) {
            launcherConfig = method to port
        }
    }
}

/**
 * [SharedPreferences]-backed [BootStatusStore] stored in Device Encrypted (DE) storage so
 * `LOCKED_BOOT_COMPLETED` can read and record boot progress before first unlock (`L10`).
 * Never stores secrets.
 */
class SharedPreferencesBootStatusStore(private val prefs: SharedPreferences) : BootStatusStore {

    override fun load(): BootStatus = synchronized(prefs) {
        if (!prefs.getBoolean(KEY_HAS_STATUS, false)) {
            val (method, _) = loadConfiguredLauncher()
            return BootStatus(configuredLauncher = method)
        }
        val phase = enumOrDefault(prefs.getString(KEY_PHASE, null), BootPhase.NONE)
        val trigger = prefs.getString(KEY_LAST_TRIGGER, null)?.let {
            enumOrNull<BootTrigger>(it)
        }
        val duration = prefs.getLong(KEY_RECOVERY_DURATION_MS, MISSING_LONG)
            .takeIf { it != MISSING_LONG }
        val failureReason = enumOrDefault(
            prefs.getString(KEY_FAILURE_REASON, null),
            BootFailureReason.NONE
        )
        val launcher = enumOrDefault(
            prefs.getString(KEY_CONFIGURED_LAUNCHER, null),
            HostLaunchMethod.ADB_WIFI
        )
        val launcherResult = enumOrDefault(
            prefs.getString(KEY_LAUNCHER_RESULT, null),
            LauncherBootResult.NOT_APPLICABLE
        )
        val attempts = decodeAttempts(prefs.getString(KEY_ATTEMPTS_LOG, null).orEmpty())

        BootStatus(
            phase = phase,
            lastTrigger = trigger,
            userUnlocked = prefs.getBoolean(KEY_USER_UNLOCKED, true),
            wirelessDebuggingRestored = prefs.getBoolean(KEY_WIRELESS_RESTORED, false),
            recoveryDurationMs = duration,
            failureReason = failureReason,
            failureDetail = prefs.getString(KEY_FAILURE_DETAIL, null),
            configuredLauncher = launcher,
            launcherResult = launcherResult,
            launcherDetail = prefs.getString(KEY_LAUNCHER_DETAIL, null),
            attemptCount = prefs.getInt(KEY_ATTEMPT_COUNT, attempts.size),
            attempts = attempts,
            startedAtElapsedMs = prefs.getLong(KEY_STARTED_ELAPSED_MS, 0L),
            updatedAtEpochMs = prefs.getLong(KEY_UPDATED_AT_MS, 0L)
        )
    }

    override fun save(status: BootStatus) = synchronized(prefs) {
        val boundedAttempts = status.attempts.takeLast(BootStatus.MAX_LOG_ENTRIES)
        prefs.edit {
            putBoolean(KEY_HAS_STATUS, true)
            putString(KEY_PHASE, status.phase.name)
            putString(KEY_LAST_TRIGGER, status.lastTrigger?.name)
            putBoolean(KEY_USER_UNLOCKED, status.userUnlocked)
            putBoolean(KEY_WIRELESS_RESTORED, status.wirelessDebuggingRestored)
            putLong(KEY_RECOVERY_DURATION_MS, status.recoveryDurationMs ?: MISSING_LONG)
            putString(KEY_FAILURE_REASON, status.failureReason.name)
            putString(KEY_FAILURE_DETAIL, status.failureDetail)
            putString(KEY_CONFIGURED_LAUNCHER, status.configuredLauncher.name)
            putString(KEY_LAUNCHER_RESULT, status.launcherResult.name)
            putString(KEY_LAUNCHER_DETAIL, status.launcherDetail)
            putInt(KEY_ATTEMPT_COUNT, status.attemptCount)
            putString(KEY_ATTEMPTS_LOG, encodeAttempts(boundedAttempts))
            putLong(KEY_STARTED_ELAPSED_MS, status.startedAtElapsedMs)
            putLong(KEY_UPDATED_AT_MS, status.updatedAtEpochMs)
        }
    }

    override fun loadConfiguredLauncher(): Pair<HostLaunchMethod, Int> = synchronized(prefs) {
        val method = enumOrDefault(
            prefs.getString(KEY_CONFIGURED_LAUNCHER, null),
            HostLaunchMethod.ADB_WIFI
        )
        val port = prefs.getInt(KEY_CONFIGURED_PORT, ProtocolV2.DEFAULT_PORT)
            .takeIf { it in MIN_PORT..MAX_PORT } ?: ProtocolV2.DEFAULT_PORT
        method to port
    }

    override fun saveConfiguredLauncher(method: HostLaunchMethod, port: Int) = synchronized(prefs) {
        prefs.edit {
            putString(KEY_CONFIGURED_LAUNCHER, method.name)
            putInt(KEY_CONFIGURED_PORT, port)
        }
    }

    private fun encodeAttempts(entries: List<BootAttemptEntry>): String =
        entries.joinToString(separator = "\n") { entry ->
            val sanitizedDetail = entry.outcomeDetail
                .replace('\t', ' ')
                .replace('\n', ' ')
                .replace('\r', ' ')
            listOf(
                entry.attemptNumber.toString(),
                entry.elapsedMs.toString(),
                entry.timestampEpochMs.toString(),
                entry.trigger.name,
                entry.userUnlocked.toString(),
                entry.wifiConnected.toString(),
                entry.hasWriteSecureSettings.toString(),
                entry.wroteAdbEnabled.toString(),
                entry.wroteAdbWifiEnabled.toString(),
                entry.verifiedAdbWifiEnabled.toString(),
                sanitizedDetail
            ).joinToString(separator = FIELD_SEPARATOR)
        }

    private fun decodeAttempts(raw: String): List<BootAttemptEntry> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line -> decodeAttemptLine(line) }
            .toList()
    }

    private fun decodeAttemptLine(line: String): BootAttemptEntry? {
        val parts = line.split(FIELD_SEPARATOR, limit = ATTEMPT_FIELD_COUNT)
        if (parts.size != ATTEMPT_FIELD_COUNT) return null
        val attemptNumber = parts[IDX_ATTEMPT_NUMBER].toIntOrNull()
        val elapsedMs = parts[IDX_ELAPSED_MS].toLongOrNull()
        val epochMs = parts[IDX_EPOCH_MS].toLongOrNull()
        val trigger = enumOrNull<BootTrigger>(parts[IDX_TRIGGER])
        val timesValid = elapsedMs != null && epochMs != null
        val metaValid = attemptNumber != null && trigger != null
        return if (timesValid && metaValid) {
            BootAttemptEntry(
                attemptNumber = checkNotNull(attemptNumber),
                elapsedMs = checkNotNull(elapsedMs),
                timestampEpochMs = checkNotNull(epochMs),
                trigger = checkNotNull(trigger),
                userUnlocked = parts[IDX_USER_UNLOCKED].toBooleanStrictOrNull() ?: true,
                wifiConnected = parts[IDX_WIFI_CONNECTED].toBooleanStrictOrNull() ?: false,
                hasWriteSecureSettings = parts[IDX_HAS_SECURE_SETTINGS].toBooleanStrictOrNull()
                    ?: false,
                wroteAdbEnabled = parts[IDX_WROTE_ADB].toBooleanStrictOrNull() ?: false,
                wroteAdbWifiEnabled = parts[IDX_WROTE_ADB_WIFI].toBooleanStrictOrNull() ?: false,
                verifiedAdbWifiEnabled = parts[IDX_VERIFIED_ADB_WIFI].toBooleanStrictOrNull()
                    ?: false,
                outcomeDetail = parts[IDX_OUTCOME_DETAIL]
            )
        } else {
            null
        }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T =
        enumOrNull<T>(raw) ?: default

    private inline fun <reified T : Enum<T>> enumOrNull(raw: String?): T? =
        if (raw == null) null else enumValues<T>().firstOrNull { it.name == raw }

    companion object {
        const val PREFS_NAME = "velocast_host_boot_status"
        private const val KEY_HAS_STATUS = "has_status"
        private const val KEY_PHASE = "phase"
        private const val KEY_LAST_TRIGGER = "last_trigger"
        private const val KEY_USER_UNLOCKED = "user_unlocked"
        private const val KEY_WIRELESS_RESTORED = "wireless_restored"
        private const val KEY_RECOVERY_DURATION_MS = "recovery_duration_ms"
        private const val KEY_FAILURE_REASON = "failure_reason"
        private const val KEY_FAILURE_DETAIL = "failure_detail"
        private const val KEY_CONFIGURED_LAUNCHER = "configured_launcher"
        private const val KEY_CONFIGURED_PORT = "configured_port"
        private const val KEY_LAUNCHER_RESULT = "launcher_result"
        private const val KEY_LAUNCHER_DETAIL = "launcher_detail"
        private const val KEY_ATTEMPT_COUNT = "attempt_count"
        private const val KEY_ATTEMPTS_LOG = "attempts_log"
        private const val KEY_STARTED_ELAPSED_MS = "started_elapsed_ms"
        private const val KEY_UPDATED_AT_MS = "updated_at_ms"
        private const val MISSING_LONG = -1L
        private const val FIELD_SEPARATOR = "\t"
        private const val ATTEMPT_FIELD_COUNT = 11
        private const val IDX_ATTEMPT_NUMBER = 0
        private const val IDX_ELAPSED_MS = 1
        private const val IDX_EPOCH_MS = 2
        private const val IDX_TRIGGER = 3
        private const val IDX_USER_UNLOCKED = 4
        private const val IDX_WIFI_CONNECTED = 5
        private const val IDX_HAS_SECURE_SETTINGS = 6
        private const val IDX_WROTE_ADB = 7
        private const val IDX_WROTE_ADB_WIFI = 8
        private const val IDX_VERIFIED_ADB_WIFI = 9
        private const val IDX_OUTCOME_DETAIL = 10
        private const val MIN_PORT = 1
        private const val MAX_PORT = 65535

        fun createDeviceProtected(context: Context): SharedPreferencesBootStatusStore {
            val appContext = context.applicationContext
            val deContext = appContext.createDeviceProtectedStorageContext()
            return SharedPreferencesBootStatusStore(
                deContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            )
        }
    }
}
