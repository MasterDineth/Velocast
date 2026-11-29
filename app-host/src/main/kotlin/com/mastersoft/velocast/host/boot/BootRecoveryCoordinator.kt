package com.mastersoft.velocast.host.boot

import android.content.Context
import android.os.SystemClock
import android.os.UserManager
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.SettingReadResult
import com.mastersoft.velocast.host.checklist.SettingsReader
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.host.status.ServerStatusClient
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Monotonic and wall-clock time source for [BootRecoveryCoordinator]. */
interface BootClock {
    fun elapsedRealtimeMs(): Long

    fun currentTimeEpochMs(): Long
}

/** Android [BootClock] backed by [SystemClock.elapsedRealtime] and [System.currentTimeMillis]. */
class AndroidBootClock : BootClock {
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()

    override fun currentTimeEpochMs(): Long = System.currentTimeMillis()
}

/** Checks whether the device has passed first unlock (Credential Encrypted storage available). */
interface UserUnlockProbe {
    fun isUserUnlocked(): Boolean
}

/** Android [UserUnlockProbe] using [UserManager.isUserUnlocked]. */
class AndroidUserUnlockProbe(context: Context) : UserUnlockProbe {
    private val userManager =
        context.applicationContext.getSystemService(Context.USER_SERVICE) as? UserManager

    override fun isUserUnlocked(): Boolean = userManager?.isUserUnlocked ?: true
}

/** Starts the configured post-boot server launcher once Wi-Fi and unlock state allow. */
interface BootLauncherStarter {
    suspend fun startLauncher(method: HostLaunchMethod, port: Int): Pair<LauncherBootResult, String>
}

/**
 * Default S08B [BootLauncherStarter].
 *
 * - `ADB_WIFI` / `ADB_USB` / `NONE`: viewer starts the server on connect, so nothing to launch.
 * - `SHIZUKU`: S09 implements UserService auto-start.
 * - `ROOT`: queries existing local socket status without spawning `su`; S10 adds supervised boot start.
 */
class DefaultBootLauncherStarter(private val serverStatusClient: ServerStatusClient) :
    BootLauncherStarter {
    override suspend fun startLauncher(
        method: HostLaunchMethod,
        port: Int
    ): Pair<LauncherBootResult, String> = when (method) {
        HostLaunchMethod.ADB_WIFI,
        HostLaunchMethod.ADB_USB,
        HostLaunchMethod.NONE ->
            LauncherBootResult.NOT_APPLICABLE to
                "Viewer starts the mirror service over ADB on connect."

        HostLaunchMethod.SHIZUKU ->
            LauncherBootResult.NOT_IMPLEMENTED_YET to
                "Shizuku boot auto-start comes in S09."

        HostLaunchMethod.ROOT -> when (serverStatusClient.queryStatus(port)) {
            is ServerProcessState.Running ->
                LauncherBootResult.STARTED to
                    "Root server already running after boot."

            else ->
                LauncherBootResult.NOT_IMPLEMENTED_YET to
                    "Supervised root boot launcher comes in S10."
        }
    }
}

/** Callback triggered after unlock when post-boot keep-alive and status refresh can touch CE storage. */
fun interface PostUnlockKeepAliveStarter {
    fun onPostUnlockReady(port: Int)
}

/**
 * Coordinates post-boot recovery across `LOCKED_BOOT_COMPLETED` (Direct Boot) and
 * `BOOT_COMPLETED` (post-unlock).
 *
 * Once Wi-Fi is connected and `WRITE_SECURE_SETTINGS` is granted, sets `adb_enabled=1` and
 * `adb_wifi_enabled=1`, verifies both, retries with exponential back-off up to 10 minutes
 * ([MAX_RETRY_WINDOW_MS]), records every attempt in [BootStatusStore], and starts the configured
 * launcher only when unlocked.
 */
class BootRecoveryCoordinator(
    private val settingsReader: SettingsReader,
    private val bootStatusStore: BootStatusStore,
    private val userUnlockProbe: UserUnlockProbe,
    private val launcherStarter: BootLauncherStarter,
    private val postUnlockStarter: PostUnlockKeepAliveStarter = PostUnlockKeepAliveStarter {},
    private val clock: BootClock = AndroidBootClock(),
    private val sleepFn: suspend (Long) -> Unit = { delay(it) },
    private val maxRetryWindowMs: Long = MAX_RETRY_WINDOW_MS,
    private val initialBackoffMs: Long = INITIAL_BACKOFF_MS,
    private val maxBackoffMs: Long = MAX_BACKOFF_MS
) {
    private val runMutex = Mutex()
    private val activeLockedJob = AtomicReference<Job?>(null)

    suspend fun handleBootTrigger(trigger: BootTrigger): BootStatus {
        if (trigger == BootTrigger.BOOT_COMPLETED) {
            activeLockedJob.getAndSet(null)?.cancelAndJoin()
        }
        return runMutex.withLock {
            val currentJob = coroutineContext[Job]
            if (trigger == BootTrigger.LOCKED_BOOT_COMPLETED) {
                activeLockedJob.set(currentJob)
            }
            try {
                executeLockedRecovery(trigger)
            } finally {
                if (trigger == BootTrigger.LOCKED_BOOT_COMPLETED) {
                    activeLockedJob.compareAndSet(currentJob, null)
                }
            }
        }
    }

    private suspend fun executeLockedRecovery(trigger: BootTrigger): BootStatus {
        val (configuredLauncher, port) = bootStatusStore.loadConfiguredLauncher()
        val existing = bootStatusStore.load()
        val isUnlocked = trigger == BootTrigger.BOOT_COMPLETED || userUnlockProbe.isUserUnlocked()
        val canFastPath = trigger == BootTrigger.BOOT_COMPLETED &&
            existing.phase == BootPhase.SUCCEEDED &&
            existing.wirelessDebuggingRestored &&
            BootAttemptEvaluator.isWirelessDebuggingOn(settingsReader)

        return if (canFastPath) {
            handlePostUnlockFastPath(existing, configuredLauncher, port)
        } else {
            runRetryLoop(
                trigger = trigger,
                configuredLauncher = configuredLauncher,
                port = port,
                initialUnlocked = isUnlocked,
                previousStatus = existing
            )
        }
    }

    private suspend fun handlePostUnlockFastPath(
        existing: BootStatus,
        configuredLauncher: HostLaunchMethod,
        port: Int
    ): BootStatus {
        val nowElapsed = clock.elapsedRealtimeMs()
        val nowEpoch = clock.currentTimeEpochMs()
        val (launcherResult, launcherDetail) = launcherStarter.startLauncher(
            configuredLauncher,
            port
        )
        val entry = BootAttemptEntry(
            attemptNumber = existing.attemptCount + 1,
            elapsedMs = (nowElapsed - existing.startedAtElapsedMs).coerceAtLeast(0L),
            timestampEpochMs = nowEpoch,
            trigger = BootTrigger.BOOT_COMPLETED,
            userUnlocked = true,
            wifiConnected = settingsReader.readWifiState().isConnected == true,
            hasWriteSecureSettings = settingsReader.hasWriteSecureSettings() == true,
            wroteAdbEnabled = false,
            wroteAdbWifiEnabled = false,
            verifiedAdbWifiEnabled = true,
            outcomeDetail = "Post-unlock confirmed wireless debugging active; " +
                "launcher=$launcherResult ($launcherDetail)"
        )
        val updated = existing.copy(
            lastTrigger = BootTrigger.BOOT_COMPLETED,
            userUnlocked = true,
            configuredLauncher = configuredLauncher,
            launcherResult = launcherResult,
            launcherDetail = launcherDetail,
            attemptCount = existing.attemptCount + 1,
            attempts = (existing.attempts + entry).takeLast(BootStatus.MAX_LOG_ENTRIES),
            updatedAtEpochMs = nowEpoch
        )
        bootStatusStore.save(updated)
        postUnlockStarter.onPostUnlockReady(port)
        return updated
    }

    private suspend fun runRetryLoop(
        trigger: BootTrigger,
        configuredLauncher: HostLaunchMethod,
        port: Int,
        initialUnlocked: Boolean,
        previousStatus: BootStatus
    ): BootStatus {
        val (startElapsed, history, seedAttempts) =
            BootAttemptEvaluator.seedLoopState(trigger, previousStatus, clock.elapsedRealtimeMs())
        var attemptNumber = seedAttempts
        var backoffMs = initialBackoffMs
        var terminalStatus: BootStatus? = null

        while (terminalStatus == null) {
            attemptNumber += 1
            val elapsedMs = (clock.elapsedRealtimeMs() - startElapsed).coerceAtLeast(0L)
            val nowEpoch = clock.currentTimeEpochMs()
            val unlocked = initialUnlocked || userUnlockProbe.isUserUnlocked()
            val outcome = BootAttemptEvaluator.evaluate(
                settingsReader = settingsReader,
                launcherStarter = launcherStarter,
                attemptNumber = attemptNumber,
                elapsedMs = elapsedMs,
                epochMs = nowEpoch,
                trigger = trigger,
                unlocked = unlocked,
                configuredLauncher = configuredLauncher,
                port = port
            )
            appendAttempt(history, outcome.entry)
            terminalStatus = outcome.terminalStatus(
                trigger = trigger,
                unlocked = unlocked,
                configuredLauncher = configuredLauncher,
                attemptNumber = attemptNumber,
                attempts = history.toList(),
                startElapsed = startElapsed,
                nowEpoch = nowEpoch,
                elapsedSinceBootRun = elapsedMs,
                maxRetryWindowMs = maxRetryWindowMs
            )
            if (terminalStatus == null) {
                saveInProgressAndWait(
                    trigger, unlocked, configuredLauncher, attemptNumber,
                    history, startElapsed, nowEpoch, elapsedMs, backoffMs
                )
                backoffMs = (backoffMs * BACKOFF_MULTIPLIER).coerceAtMost(maxBackoffMs)
            }
        }
        bootStatusStore.save(terminalStatus)
        if (terminalStatus.userUnlocked && terminalStatus.phase == BootPhase.SUCCEEDED) {
            postUnlockStarter.onPostUnlockReady(port)
        }
        return terminalStatus
    }

    private suspend fun saveInProgressAndWait(
        trigger: BootTrigger,
        unlocked: Boolean,
        configuredLauncher: HostLaunchMethod,
        attemptNumber: Int,
        history: List<BootAttemptEntry>,
        startElapsed: Long,
        nowEpoch: Long,
        elapsedMs: Long,
        backoffMs: Long
    ) {
        bootStatusStore.save(
            BootAttemptEvaluator.inProgressStatus(
                trigger = trigger,
                unlocked = unlocked,
                configuredLauncher = configuredLauncher,
                attemptNumber = attemptNumber,
                attempts = history.toList(),
                startElapsed = startElapsed,
                nowEpoch = nowEpoch
            )
        )
        sleepFn(minOf(backoffMs, maxRetryWindowMs - elapsedMs).coerceAtLeast(1L))
    }

    private fun appendAttempt(history: MutableList<BootAttemptEntry>, entry: BootAttemptEntry) {
        history += entry
        if (history.size > BootStatus.MAX_LOG_ENTRIES) {
            history.removeAt(0)
        }
    }

    companion object {
        const val MAX_RETRY_WINDOW_MS = 600_000L
        const val INITIAL_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 30_000L
        private const val BACKOFF_MULTIPLIER = 2L
    }
}

private object BootAttemptEvaluator {

    fun seedLoopState(
        trigger: BootTrigger,
        previousStatus: BootStatus,
        nowElapsedMs: Long
    ): Triple<Long, MutableList<BootAttemptEntry>, Int> {
        val continuingLocked = trigger == BootTrigger.BOOT_COMPLETED &&
            previousStatus.lastTrigger == BootTrigger.LOCKED_BOOT_COMPLETED
        val startElapsed = if (continuingLocked && previousStatus.phase != BootPhase.NONE) {
            previousStatus.startedAtElapsedMs
        } else {
            nowElapsedMs
        }
        val history = if (continuingLocked) {
            previousStatus.attempts.toMutableList()
        } else {
            mutableListOf()
        }
        val seedCount = if (history.isEmpty()) 0 else previousStatus.attemptCount
        return Triple(startElapsed, history, seedCount)
    }

    suspend fun evaluate(
        settingsReader: SettingsReader,
        launcherStarter: BootLauncherStarter,
        attemptNumber: Int,
        elapsedMs: Long,
        epochMs: Long,
        trigger: BootTrigger,
        unlocked: Boolean,
        configuredLauncher: HostLaunchMethod,
        port: Int
    ): AttemptOutcome {
        val secureSettingsState = settingsReader.hasWriteSecureSettings()
        val wifiConnected = settingsReader.readWifiState().isConnected == true
        return when {
            secureSettingsState == false -> {
                val (launcherResult, launcherDetail) = if (
                    configuredLauncher == HostLaunchMethod.SHIZUKU && unlocked
                ) {
                    launcherStarter.startLauncher(configuredLauncher, port)
                } else {
                    LauncherBootResult.NOT_APPLICABLE to ""
                }
                BootOutcomeFactory.missingPermissionOutcome(
                    attemptNumber = attemptNumber,
                    elapsedMs = elapsedMs,
                    epochMs = epochMs,
                    trigger = trigger,
                    unlocked = unlocked,
                    wifiConnected = wifiConnected,
                    launcherResult = launcherResult,
                    launcherDetail = launcherDetail.takeIf { it.isNotBlank() }
                )
            }

            secureSettingsState != true -> BootOutcomeFactory.unreadablePermissionOutcome(
                attemptNumber,
                elapsedMs,
                epochMs,
                trigger,
                unlocked,
                wifiConnected
            )

            !wifiConnected -> BootOutcomeFactory.wifiWaitingOutcome(
                attemptNumber,
                elapsedMs,
                epochMs,
                trigger,
                unlocked
            )

            else -> attemptSettingsWrite(
                settingsReader = settingsReader,
                launcherStarter = launcherStarter,
                attemptNumber = attemptNumber,
                elapsedMs = elapsedMs,
                epochMs = epochMs,
                trigger = trigger,
                unlocked = unlocked,
                configuredLauncher = configuredLauncher,
                port = port
            )
        }
    }

    fun isWirelessDebuggingOn(settingsReader: SettingsReader): Boolean =
        readGlobalIntValue(settingsReader, ChecklistEngine.SETTING_ADB_WIFI_ENABLED) == 1

    fun inProgressStatus(
        trigger: BootTrigger,
        unlocked: Boolean,
        configuredLauncher: HostLaunchMethod,
        attemptNumber: Int,
        attempts: List<BootAttemptEntry>,
        startElapsed: Long,
        nowEpoch: Long
    ): BootStatus = BootStatus(
        phase = BootPhase.IN_PROGRESS,
        lastTrigger = trigger,
        userUnlocked = unlocked,
        wirelessDebuggingRestored = false,
        recoveryDurationMs = null,
        failureReason = BootFailureReason.NONE,
        failureDetail = null,
        configuredLauncher = configuredLauncher,
        launcherResult = LauncherBootResult.NOT_APPLICABLE,
        launcherDetail = null,
        attemptCount = attemptNumber,
        attempts = attempts,
        startedAtElapsedMs = startElapsed,
        updatedAtEpochMs = nowEpoch
    )

    private suspend fun attemptSettingsWrite(
        settingsReader: SettingsReader,
        launcherStarter: BootLauncherStarter,
        attemptNumber: Int,
        elapsedMs: Long,
        epochMs: Long,
        trigger: BootTrigger,
        unlocked: Boolean,
        configuredLauncher: HostLaunchMethod,
        port: Int
    ): AttemptOutcome {
        val wroteAdb = settingsReader.writeGlobalInt(ChecklistEngine.SETTING_ADB_ENABLED, 1)
        val wroteWifi = settingsReader.writeGlobalInt(ChecklistEngine.SETTING_ADB_WIFI_ENABLED, 1)
        val verifiedAdb =
            readGlobalIntValue(settingsReader, ChecklistEngine.SETTING_ADB_ENABLED) == 1
        val verifiedWifi =
            readGlobalIntValue(settingsReader, ChecklistEngine.SETTING_ADB_WIFI_ENABLED) == 1

        val writesOk = wroteAdb && wroteWifi
        val verifiedOk = verifiedAdb && verifiedWifi
        return if (writesOk && verifiedOk) {
            val (launcherResult, launcherDetail) = resolvePostRecoveryLauncher(
                launcherStarter = launcherStarter,
                configuredLauncher = configuredLauncher,
                port = port,
                unlocked = unlocked
            )
            BootOutcomeFactory.succeededWriteOutcome(
                attemptNumber,
                elapsedMs,
                epochMs,
                trigger,
                unlocked,
                launcherResult,
                launcherDetail
            )
        } else {
            BootOutcomeFactory.failedWriteOutcome(
                attemptNumber, elapsedMs, epochMs, trigger, unlocked,
                wroteAdb, wroteWifi, verifiedAdb, verifiedWifi
            )
        }
    }

    private suspend fun resolvePostRecoveryLauncher(
        launcherStarter: BootLauncherStarter,
        configuredLauncher: HostLaunchMethod,
        port: Int,
        unlocked: Boolean
    ): Pair<LauncherBootResult, String> = when {
        configuredLauncher.isAdbOrNone() ->
            launcherStarter.startLauncher(configuredLauncher, port)

        !unlocked ->
            LauncherBootResult.DEFERRED_UNTIL_UNLOCK to
                "User has not unlocked after reboot; deferring launcher start until BOOT_COMPLETED."

        else -> launcherStarter.startLauncher(configuredLauncher, port)
    }

    private fun HostLaunchMethod.isAdbOrNone(): Boolean = when (this) {
        HostLaunchMethod.ADB_WIFI,
        HostLaunchMethod.ADB_USB,
        HostLaunchMethod.NONE -> true

        HostLaunchMethod.SHIZUKU,
        HostLaunchMethod.ROOT -> false
    }

    private fun readGlobalIntValue(settingsReader: SettingsReader, key: String): Int? =
        (settingsReader.readGlobalInt(key) as? SettingReadResult.Found)?.value
}

private object BootOutcomeFactory {

    fun missingPermissionOutcome(
        attemptNumber: Int,
        elapsedMs: Long,
        epochMs: Long,
        trigger: BootTrigger,
        unlocked: Boolean,
        wifiConnected: Boolean,
        launcherResult: LauncherBootResult = LauncherBootResult.NOT_APPLICABLE,
        launcherDetail: String? = null
    ): AttemptOutcome {
        val baseDetail = BootFailureReason.MISSING_WRITE_SECURE_SETTINGS.defaultSummary
        val entryDetail = if (launcherResult != LauncherBootResult.NOT_APPLICABLE &&
            !launcherDetail.isNullOrBlank()
        ) {
            "$baseDetail launcher=$launcherResult ($launcherDetail)"
        } else {
            baseDetail
        }
        return AttemptOutcome.ImmediateFailure(
            entry = BootAttemptEntry(
                attemptNumber = attemptNumber,
                elapsedMs = elapsedMs,
                timestampEpochMs = epochMs,
                trigger = trigger,
                userUnlocked = unlocked,
                wifiConnected = wifiConnected,
                hasWriteSecureSettings = false,
                wroteAdbEnabled = false,
                wroteAdbWifiEnabled = false,
                verifiedAdbWifiEnabled = false,
                outcomeDetail = entryDetail
            ),
            reason = BootFailureReason.MISSING_WRITE_SECURE_SETTINGS,
            detail = baseDetail,
            launcherResult = launcherResult,
            launcherDetail = launcherDetail
        )
    }

    fun unreadablePermissionOutcome(
        attemptNumber: Int,
        elapsedMs: Long,
        epochMs: Long,
        trigger: BootTrigger,
        unlocked: Boolean,
        wifiConnected: Boolean
    ): AttemptOutcome = AttemptOutcome.RetryableFailure(
        entry = BootAttemptEntry(
            attemptNumber = attemptNumber,
            elapsedMs = elapsedMs,
            timestampEpochMs = epochMs,
            trigger = trigger,
            userUnlocked = unlocked,
            wifiConnected = wifiConnected,
            hasWriteSecureSettings = false,
            wroteAdbEnabled = false,
            wroteAdbWifiEnabled = false,
            verifiedAdbWifiEnabled = false,
            outcomeDetail = if (unlocked) {
                "WRITE_SECURE_SETTINGS state unreadable; retrying."
            } else {
                "Waiting for first unlock to evaluate WRITE_SECURE_SETTINGS."
            }
        ),
        timeoutReason = if (unlocked) {
            BootFailureReason.MISSING_WRITE_SECURE_SETTINGS
        } else {
            BootFailureReason.DEFERRED_UNTIL_UNLOCK
        },
        timeoutDetail = if (unlocked) {
            "WRITE_SECURE_SETTINGS could not be verified within 10 minutes."
        } else {
            BootFailureReason.DEFERRED_UNTIL_UNLOCK.defaultSummary
        }
    )

    fun wifiWaitingOutcome(
        attemptNumber: Int,
        elapsedMs: Long,
        epochMs: Long,
        trigger: BootTrigger,
        unlocked: Boolean
    ): AttemptOutcome = AttemptOutcome.RetryableFailure(
        entry = BootAttemptEntry(
            attemptNumber = attemptNumber,
            elapsedMs = elapsedMs,
            timestampEpochMs = epochMs,
            trigger = trigger,
            userUnlocked = unlocked,
            wifiConnected = false,
            hasWriteSecureSettings = true,
            wroteAdbEnabled = false,
            wroteAdbWifiEnabled = false,
            verifiedAdbWifiEnabled = false,
            outcomeDetail = "Wi-Fi not connected yet; waiting with back-off."
        ),
        timeoutReason = if (unlocked) {
            BootFailureReason.WIFI_NOT_CONNECTED_TIMEOUT
        } else {
            BootFailureReason.DEFERRED_UNTIL_UNLOCK
        },
        timeoutDetail = if (unlocked) {
            BootFailureReason.WIFI_NOT_CONNECTED_TIMEOUT.defaultSummary
        } else {
            "Phone remained locked and Wi-Fi did not connect within 10 minutes."
        }
    )

    fun succeededWriteOutcome(
        attemptNumber: Int,
        elapsedMs: Long,
        epochMs: Long,
        trigger: BootTrigger,
        unlocked: Boolean,
        launcherResult: LauncherBootResult,
        launcherDetail: String
    ): AttemptOutcome = AttemptOutcome.Succeeded(
        entry = BootAttemptEntry(
            attemptNumber = attemptNumber,
            elapsedMs = elapsedMs,
            timestampEpochMs = epochMs,
            trigger = trigger,
            userUnlocked = unlocked,
            wifiConnected = true,
            hasWriteSecureSettings = true,
            wroteAdbEnabled = true,
            wroteAdbWifiEnabled = true,
            verifiedAdbWifiEnabled = true,
            outcomeDetail = "Wireless debugging enabled in ${elapsedMs}ms; " +
                "launcher=$launcherResult"
        ),
        launcherResult = launcherResult,
        launcherDetail = launcherDetail
    )

    fun failedWriteOutcome(
        attemptNumber: Int,
        elapsedMs: Long,
        epochMs: Long,
        trigger: BootTrigger,
        unlocked: Boolean,
        wroteAdb: Boolean,
        wroteWifi: Boolean,
        verifiedAdb: Boolean,
        verifiedWifi: Boolean
    ): AttemptOutcome {
        val reason = when {
            !unlocked -> BootFailureReason.DEFERRED_UNTIL_UNLOCK
            !wroteAdb || !wroteWifi -> BootFailureReason.SETTINGS_WRITE_REJECTED
            else -> BootFailureReason.VERIFICATION_FAILED_TIMEOUT
        }
        val detail = "Settings write/verify incomplete " +
            "(wroteAdb=$wroteAdb, wroteWifi=$wroteWifi, " +
            "verifiedAdb=$verifiedAdb, verifiedWifi=$verifiedWifi, unlocked=$unlocked)."
        return AttemptOutcome.RetryableFailure(
            entry = BootAttemptEntry(
                attemptNumber = attemptNumber,
                elapsedMs = elapsedMs,
                timestampEpochMs = epochMs,
                trigger = trigger,
                userUnlocked = unlocked,
                wifiConnected = true,
                hasWriteSecureSettings = true,
                wroteAdbEnabled = wroteAdb,
                wroteAdbWifiEnabled = wroteWifi,
                verifiedAdbWifiEnabled = verifiedWifi,
                outcomeDetail = detail
            ),
            timeoutReason = reason,
            timeoutDetail = detail
        )
    }
}

private sealed interface AttemptOutcome {
    val entry: BootAttemptEntry

    fun terminalStatus(
        trigger: BootTrigger,
        unlocked: Boolean,
        configuredLauncher: HostLaunchMethod,
        attemptNumber: Int,
        attempts: List<BootAttemptEntry>,
        startElapsed: Long,
        nowEpoch: Long,
        elapsedSinceBootRun: Long,
        maxRetryWindowMs: Long
    ): BootStatus?

    data class Succeeded(
        override val entry: BootAttemptEntry,
        val launcherResult: LauncherBootResult,
        val launcherDetail: String
    ) : AttemptOutcome {
        override fun terminalStatus(
            trigger: BootTrigger,
            unlocked: Boolean,
            configuredLauncher: HostLaunchMethod,
            attemptNumber: Int,
            attempts: List<BootAttemptEntry>,
            startElapsed: Long,
            nowEpoch: Long,
            elapsedSinceBootRun: Long,
            maxRetryWindowMs: Long
        ): BootStatus = BootStatus(
            phase = BootPhase.SUCCEEDED,
            lastTrigger = trigger,
            userUnlocked = unlocked,
            wirelessDebuggingRestored = true,
            recoveryDurationMs = elapsedSinceBootRun,
            failureReason = BootFailureReason.NONE,
            failureDetail = null,
            configuredLauncher = configuredLauncher,
            launcherResult = launcherResult,
            launcherDetail = launcherDetail,
            attemptCount = attemptNumber,
            attempts = attempts,
            startedAtElapsedMs = startElapsed,
            updatedAtEpochMs = nowEpoch
        )
    }

    data class ImmediateFailure(
        override val entry: BootAttemptEntry,
        val reason: BootFailureReason,
        val detail: String,
        val launcherResult: LauncherBootResult = LauncherBootResult.NOT_APPLICABLE,
        val launcherDetail: String? = null
    ) : AttemptOutcome {
        override fun terminalStatus(
            trigger: BootTrigger,
            unlocked: Boolean,
            configuredLauncher: HostLaunchMethod,
            attemptNumber: Int,
            attempts: List<BootAttemptEntry>,
            startElapsed: Long,
            nowEpoch: Long,
            elapsedSinceBootRun: Long,
            maxRetryWindowMs: Long
        ): BootStatus = buildFailureStatus(
            trigger = trigger,
            unlocked = unlocked,
            configuredLauncher = configuredLauncher,
            attemptNumber = attemptNumber,
            attempts = attempts,
            startElapsed = startElapsed,
            nowEpoch = nowEpoch,
            elapsedSinceBootRun = elapsedSinceBootRun,
            reason = reason,
            detail = detail,
            launcherResult = launcherResult,
            launcherDetail = launcherDetail
        )
    }

    data class RetryableFailure(
        override val entry: BootAttemptEntry,
        val timeoutReason: BootFailureReason,
        val timeoutDetail: String
    ) : AttemptOutcome {
        override fun terminalStatus(
            trigger: BootTrigger,
            unlocked: Boolean,
            configuredLauncher: HostLaunchMethod,
            attemptNumber: Int,
            attempts: List<BootAttemptEntry>,
            startElapsed: Long,
            nowEpoch: Long,
            elapsedSinceBootRun: Long,
            maxRetryWindowMs: Long
        ): BootStatus? = if (elapsedSinceBootRun >= maxRetryWindowMs) {
            buildFailureStatus(
                trigger = trigger,
                unlocked = unlocked,
                configuredLauncher = configuredLauncher,
                attemptNumber = attemptNumber,
                attempts = attempts,
                startElapsed = startElapsed,
                nowEpoch = nowEpoch,
                elapsedSinceBootRun = elapsedSinceBootRun,
                reason = timeoutReason,
                detail = timeoutDetail
            )
        } else {
            null
        }
    }
}

private fun buildFailureStatus(
    trigger: BootTrigger,
    unlocked: Boolean,
    configuredLauncher: HostLaunchMethod,
    attemptNumber: Int,
    attempts: List<BootAttemptEntry>,
    startElapsed: Long,
    nowEpoch: Long,
    elapsedSinceBootRun: Long,
    reason: BootFailureReason,
    detail: String,
    launcherResult: LauncherBootResult = LauncherBootResult.NOT_APPLICABLE,
    launcherDetail: String? = null
): BootStatus {
    val resolvedLauncherResult = when {
        !unlocked -> LauncherBootResult.DEFERRED_UNTIL_UNLOCK
        else -> launcherResult
    }
    return BootStatus(
        phase = BootPhase.FAILED,
        lastTrigger = trigger,
        userUnlocked = unlocked,
        wirelessDebuggingRestored = false,
        recoveryDurationMs = elapsedSinceBootRun,
        failureReason = reason,
        failureDetail = detail,
        configuredLauncher = configuredLauncher,
        launcherResult = resolvedLauncherResult,
        launcherDetail = launcherDetail,
        attemptCount = attemptNumber,
        attempts = attempts,
        startedAtElapsedMs = startElapsed,
        updatedAtEpochMs = nowEpoch
    )
}
