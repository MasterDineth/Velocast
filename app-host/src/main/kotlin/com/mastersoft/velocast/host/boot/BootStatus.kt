package com.mastersoft.velocast.host.boot

import com.mastersoft.velocast.host.status.HostLaunchMethod

/** Overall state of post-reboot wireless debugging and launcher recovery. */
enum class BootPhase {
    NONE,
    IN_PROGRESS,
    SUCCEEDED,
    FAILED
}

/** Which Android boot broadcast initiated or updated boot recovery. */
enum class BootTrigger {
    LOCKED_BOOT_COMPLETED,
    BOOT_COMPLETED
}

/** Typed explanation when wireless debugging could not be restored automatically after reboot. */
enum class BootFailureReason(val wireCode: String, val defaultSummary: String) {
    NONE("none", ""),
    MISSING_WRITE_SECURE_SETTINGS(
        "missing_write_secure_settings",
        "WRITE_SECURE_SETTINGS permission is not granted."
    ),
    WIFI_NOT_CONNECTED_TIMEOUT(
        "wifi_not_connected_timeout",
        "Wi-Fi did not connect within 10 minutes after boot."
    ),
    DEFERRED_UNTIL_UNLOCK(
        "deferred_until_unlock",
        "Phone remained locked after reboot; wireless debugging or launcher requires first unlock."
    ),
    SETTINGS_WRITE_REJECTED(
        "settings_write_rejected",
        "Settings.Global rejected enabling USB or Wireless debugging."
    ),
    VERIFICATION_FAILED_TIMEOUT(
        "verification_failed_timeout",
        "Wireless debugging did not remain enabled after writing Settings.Global within 10 minutes."
    )
}

/** Outcome of starting the configured post-boot server launcher (ADB needs nothing; S09/S10 add Shizuku/Root). */
enum class LauncherBootResult {
    NOT_APPLICABLE,
    DEFERRED_UNTIL_UNLOCK,
    NOT_IMPLEMENTED_YET,
    STARTED,
    FAILED
}

/** Single recorded boot-recovery attempt inside [BootStatus.attempts]. */
data class BootAttemptEntry(
    val attemptNumber: Int,
    val elapsedMs: Long,
    val timestampEpochMs: Long,
    val trigger: BootTrigger,
    val userUnlocked: Boolean,
    val wifiConnected: Boolean,
    val hasWriteSecureSettings: Boolean,
    val wroteAdbEnabled: Boolean,
    val wroteAdbWifiEnabled: Boolean,
    val verifiedAdbWifiEnabled: Boolean,
    val outcomeDetail: String
)

/**
 * Persistent boot-recovery status recording whether Wireless debugging came back after reboot,
 * how long it took, every retry attempt, and why it failed or deferred if it did not.
 */
data class BootStatus(
    val phase: BootPhase = BootPhase.NONE,
    val lastTrigger: BootTrigger? = null,
    val userUnlocked: Boolean = true,
    val wirelessDebuggingRestored: Boolean = false,
    val recoveryDurationMs: Long? = null,
    val failureReason: BootFailureReason = BootFailureReason.NONE,
    val failureDetail: String? = null,
    val configuredLauncher: HostLaunchMethod = HostLaunchMethod.ADB_WIFI,
    val launcherResult: LauncherBootResult = LauncherBootResult.NOT_APPLICABLE,
    val launcherDetail: String? = null,
    val attemptCount: Int = 0,
    val attempts: List<BootAttemptEntry> = emptyList(),
    val startedAtElapsedMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L
) {
    companion object {
        const val MAX_LOG_ENTRIES = 40
    }
}
