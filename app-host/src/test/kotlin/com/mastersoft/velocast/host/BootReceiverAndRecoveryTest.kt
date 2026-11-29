package com.mastersoft.velocast.host

import android.content.SharedPreferences
import com.mastersoft.velocast.host.boot.BootAttemptEntry
import com.mastersoft.velocast.host.boot.BootClock
import com.mastersoft.velocast.host.boot.BootFailureReason
import com.mastersoft.velocast.host.boot.BootLauncherStarter
import com.mastersoft.velocast.host.boot.BootPhase
import com.mastersoft.velocast.host.boot.BootRecoveryCoordinator
import com.mastersoft.velocast.host.boot.BootStatus
import com.mastersoft.velocast.host.boot.BootTrigger
import com.mastersoft.velocast.host.boot.InMemoryBootStatusStore
import com.mastersoft.velocast.host.boot.LauncherBootResult
import com.mastersoft.velocast.host.boot.PostUnlockKeepAliveStarter
import com.mastersoft.velocast.host.boot.SharedPreferencesBootStatusStore
import com.mastersoft.velocast.host.boot.UserUnlockProbe
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.SettingReadResult
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.InMemoryHostStatusStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BootReceiverAndRecoveryTest {

    @Test
    fun `boot recovery enables adb and adb_wifi once wifi connects and records attempt log`() =
        runTest {
            val reader = FakeSettingsReader().apply {
                writeSecureSettingsGranted = true
                wifiConnected = false
                globalInts[ChecklistEngine.SETTING_ADB_ENABLED] = SettingReadResult.Found(1)
                globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(0)
            }
            val store = InMemoryBootStatusStore(
                initialMethod = HostLaunchMethod.ADB_WIFI,
                initialPort = 27183
            )
            val launcherStarter = RecordingLauncherStarter()
            val postUnlockPorts = mutableListOf<Int>()
            val coordinator = createCoordinator(
                reader = reader,
                store = store,
                unlocked = { true },
                launcherStarter = launcherStarter,
                postUnlockStarter = PostUnlockKeepAliveStarter { postUnlockPorts += it }
            )

            val job = launch { coordinator.handleBootTrigger(BootTrigger.BOOT_COMPLETED) }
            runCurrent()
            // Attempt 1 at 0ms (Wi-Fi off) -> sleeps 1s; Attempt 2 at 1s -> sleeps 2s
            assertEquals(BootPhase.IN_PROGRESS, store.load().phase)
            assertEquals(1, store.load().attemptCount)

            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(2, store.load().attemptCount)

            // Wi-Fi comes up before attempt 3 at +3,000ms (1s + 2s)
            reader.wifiConnected = true
            advanceTimeBy(2_000L)
            runCurrent()
            job.join()

            val finalStatus = store.load()
            assertEquals(BootPhase.SUCCEEDED, finalStatus.phase)
            assertTrue(finalStatus.wirelessDebuggingRestored)
            assertEquals(3_000L, finalStatus.recoveryDurationMs)
            assertEquals(BootFailureReason.NONE, finalStatus.failureReason)
            assertEquals(3, finalStatus.attemptCount)
            assertEquals(3, finalStatus.attempts.size)
            assertFalse(finalStatus.attempts[0].wifiConnected)
            assertTrue(finalStatus.attempts[2].verifiedAdbWifiEnabled)
            assertEquals(
                listOf(
                    ChecklistEngine.SETTING_ADB_ENABLED to 1,
                    ChecklistEngine.SETTING_ADB_WIFI_ENABLED to 1
                ),
                reader.writeIntCalls
            )
            assertEquals(LauncherBootResult.NOT_APPLICABLE, finalStatus.launcherResult)
            assertEquals(listOf(27183), postUnlockPorts)
        }

    @Test
    fun `missing WRITE_SECURE_SETTINGS fails immediately without retrying 10 minutes`() = runTest {
        val reader = FakeSettingsReader().apply {
            writeSecureSettingsGranted = false
            wifiConnected = true
        }
        val store = InMemoryBootStatusStore()
        val coordinator = createCoordinator(
            reader = reader,
            store = store,
            unlocked = { true },
            launcherStarter = RecordingLauncherStarter()
        )

        val result = coordinator.handleBootTrigger(BootTrigger.BOOT_COMPLETED)
        assertEquals(BootPhase.FAILED, result.phase)
        assertFalse(result.wirelessDebuggingRestored)
        assertEquals(BootFailureReason.MISSING_WRITE_SECURE_SETTINGS, result.failureReason)
        assertEquals(1, result.attemptCount)
        assertEquals(0L, result.recoveryDurationMs)
        assertTrue(reader.writeIntCalls.isEmpty())
    }

    @Test
    fun `retries with capped exponential backoff for 10 minutes then records Wi-Fi timeout`() =
        runTest {
            val reader = FakeSettingsReader().apply {
                writeSecureSettingsGranted = true
                wifiConnected = false
            }
            val store = InMemoryBootStatusStore()
            val coordinator = createCoordinator(
                reader = reader,
                store = store,
                unlocked = { true },
                launcherStarter = RecordingLauncherStarter()
            )

            val result = coordinator.handleBootTrigger(BootTrigger.BOOT_COMPLETED)
            assertEquals(BootPhase.FAILED, result.phase)
            assertFalse(result.wirelessDebuggingRestored)
            assertEquals(BootFailureReason.WIFI_NOT_CONNECTED_TIMEOUT, result.failureReason)
            assertEquals(BootRecoveryCoordinator.MAX_RETRY_WINDOW_MS, result.recoveryDurationMs)
            // Schedule: 0, 1s, 3s, 7s, 15s, 31s, 61s, ..., 600s -> 25 attempts
            assertEquals(25, result.attemptCount)
            assertEquals(0L, result.attempts.first().elapsedMs)
            assertEquals(1_000L, result.attempts[1].elapsedMs)
            assertEquals(3_000L, result.attempts[2].elapsedMs)
            assertEquals(7_000L, result.attempts[3].elapsedMs)
            assertEquals(15_000L, result.attempts[4].elapsedMs)
            assertEquals(31_000L, result.attempts[5].elapsedMs)
            assertEquals(
                BootRecoveryCoordinator.MAX_RETRY_WINDOW_MS,
                result.attempts.last().elapsedMs
            )
        }

    @Test
    fun `settings write verification failure retries and reports why it did not come back`() =
        runTest {
            val reader = FakeSettingsReader().apply {
                writeSecureSettingsGranted = true
                wifiConnected = true
                mutateOnSuccessfulWrite = false
                globalInts[ChecklistEngine.SETTING_ADB_ENABLED] = SettingReadResult.Found(1)
                globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(0)
            }
            val store = InMemoryBootStatusStore()
            val coordinator = createCoordinator(
                reader = reader,
                store = store,
                unlocked = { true },
                launcherStarter = RecordingLauncherStarter()
            )

            val result = coordinator.handleBootTrigger(BootTrigger.BOOT_COMPLETED)
            assertEquals(BootPhase.FAILED, result.phase)
            assertFalse(result.wirelessDebuggingRestored)
            assertEquals(BootFailureReason.VERIFICATION_FAILED_TIMEOUT, result.failureReason)
            assertEquals(BootRecoveryCoordinator.MAX_RETRY_WINDOW_MS, result.recoveryDurationMs)
            assertTrue(result.attempts.last().wroteAdbWifiEnabled)
            assertFalse(result.attempts.last().verifiedAdbWifiEnabled)
        }

    @Test
    fun `direct boot locked event defers configured launcher until BOOT_COMPLETED unlock`() =
        runTest {
            val reader = FakeSettingsReader().apply {
                writeSecureSettingsGranted = true
                wifiConnected = true
                globalInts[ChecklistEngine.SETTING_ADB_ENABLED] = SettingReadResult.Found(1)
                globalInts[ChecklistEngine.SETTING_ADB_WIFI_ENABLED] = SettingReadResult.Found(0)
            }
            val store = InMemoryBootStatusStore(
                initialMethod = HostLaunchMethod.SHIZUKU,
                initialPort = 27183
            )
            var isUnlocked = false
            val launcherStarter = RecordingLauncherStarter(
                result = LauncherBootResult.STARTED to "Started after unlock"
            )
            val postUnlockPorts = mutableListOf<Int>()
            val coordinator = createCoordinator(
                reader = reader,
                store = store,
                unlocked = { isUnlocked },
                launcherStarter = launcherStarter,
                postUnlockStarter = PostUnlockKeepAliveStarter { postUnlockPorts += it }
            )

            // Before first unlock: LOCKED_BOOT_COMPLETED restores wireless debugging
            // but defers launcher & CE keep-alive until unlock.
            val lockedResult = coordinator.handleBootTrigger(BootTrigger.LOCKED_BOOT_COMPLETED)
            assertEquals(BootPhase.SUCCEEDED, lockedResult.phase)
            assertTrue(lockedResult.wirelessDebuggingRestored)
            assertFalse(lockedResult.userUnlocked)
            assertEquals(LauncherBootResult.DEFERRED_UNTIL_UNLOCK, lockedResult.launcherResult)
            assertTrue(launcherStarter.calls.isEmpty())
            assertTrue(postUnlockPorts.isEmpty())

            // After first unlock: BOOT_COMPLETED starts configured launcher and post-unlock keep-alive.
            isUnlocked = true
            advanceTimeBy(4_500L)
            val unlockedResult = coordinator.handleBootTrigger(BootTrigger.BOOT_COMPLETED)
            assertEquals(BootPhase.SUCCEEDED, unlockedResult.phase)
            assertTrue(unlockedResult.userUnlocked)
            assertEquals(0L, unlockedResult.recoveryDurationMs)
            assertEquals(LauncherBootResult.STARTED, unlockedResult.launcherResult)
            assertEquals(listOf(HostLaunchMethod.SHIZUKU to 27183), launcherStarter.calls)
            assertEquals(listOf(27183), postUnlockPorts)
        }

    @Test
    fun `BOOT_COMPLETED supersedes sleeping LOCKED_BOOT_COMPLETED immediately on unlock`() =
        runTest {
            val reader = FakeSettingsReader().apply {
                writeSecureSettingsGranted = true
                wifiConnected = false
            }
            val store = InMemoryBootStatusStore()
            var isUnlocked = false
            val coordinator = createCoordinator(
                reader = reader,
                store = store,
                unlocked = { isUnlocked },
                launcherStarter = RecordingLauncherStarter()
            )

            val lockedJob = launch {
                coordinator.handleBootTrigger(BootTrigger.LOCKED_BOOT_COMPLETED)
            }
            runCurrent()
            assertEquals(BootPhase.IN_PROGRESS, store.load().phase)
            assertEquals(1, store.load().attemptCount)

            // User unlocks and Wi-Fi connects before the retry sleep finishes.
            isUnlocked = true
            reader.wifiConnected = true
            advanceTimeBy(500L)
            val unlockedResult = coordinator.handleBootTrigger(BootTrigger.BOOT_COMPLETED)
            lockedJob.join()

            assertEquals(BootPhase.SUCCEEDED, unlockedResult.phase)
            assertEquals(BootTrigger.BOOT_COMPLETED, unlockedResult.lastTrigger)
            assertEquals(500L, unlockedResult.recoveryDurationMs)
            assertEquals(2, unlockedResult.attemptCount)
        }

    @Test
    fun `HostStatusRepository reflects BootStatus from BootStatusStore`() = runTest {
        val reader = FakeSettingsReader().apply { configureAllReady() }
        val bootStore = InMemoryBootStatusStore()
        val coordinator = createCoordinator(
            reader = reader,
            store = bootStore,
            unlocked = { true },
            launcherStarter = RecordingLauncherStarter()
        )
        coordinator.handleBootTrigger(BootTrigger.BOOT_COMPLETED)

        val repository = HostStatusRepository(
            engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
            settingsReader = reader,
            serverStatusClient = FakeServerStatusClient(),
            statusStore = InMemoryHostStatusStore(),
            regressionNotifier = FakeRegressionNotifier(),
            bootStatusStore = bootStore,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        assertEquals(BootPhase.SUCCEEDED, repository.status.value.bootStatus.phase)
        repository.updateConfig(27184, HostLaunchMethod.ROOT)
        assertEquals(HostLaunchMethod.ROOT to 27184, bootStore.loadConfiguredLauncher())
        val refreshed = repository.refresh()
        assertTrue(refreshed.bootStatus.wirelessDebuggingRestored)
    }

    @Test
    fun `SharedPreferencesBootStatusStore round-trips BootStatus and launcher config`() {
        val prefs = InMemorySharedPreferences()
        val store = SharedPreferencesBootStatusStore(prefs)

        store.saveConfiguredLauncher(HostLaunchMethod.SHIZUKU, 27189)
        assertEquals(HostLaunchMethod.SHIZUKU to 27189, store.loadConfiguredLauncher())

        val status = BootStatus(
            phase = BootPhase.FAILED,
            lastTrigger = BootTrigger.LOCKED_BOOT_COMPLETED,
            userUnlocked = false,
            wirelessDebuggingRestored = false,
            recoveryDurationMs = 12_345L,
            failureReason = BootFailureReason.WIFI_NOT_CONNECTED_TIMEOUT,
            failureDetail = "Timed out waiting for Wi-Fi",
            configuredLauncher = HostLaunchMethod.SHIZUKU,
            launcherResult = LauncherBootResult.DEFERRED_UNTIL_UNLOCK,
            launcherDetail = "Locked",
            attemptCount = 2,
            attempts = listOf(
                BootAttemptEntry(
                    attemptNumber = 1,
                    elapsedMs = 0L,
                    timestampEpochMs = 1_700_000_000_000L,
                    trigger = BootTrigger.LOCKED_BOOT_COMPLETED,
                    userUnlocked = false,
                    wifiConnected = false,
                    hasWriteSecureSettings = true,
                    wroteAdbEnabled = false,
                    wroteAdbWifiEnabled = false,
                    verifiedAdbWifiEnabled = false,
                    outcomeDetail = "Waiting\tfor\nWi-Fi"
                )
            ),
            startedAtElapsedMs = 5_000L,
            updatedAtEpochMs = 1_700_000_012_345L
        )
        store.save(status)
        val loaded = store.load()
        assertEquals(status.phase, loaded.phase)
        assertEquals(status.lastTrigger, loaded.lastTrigger)
        assertEquals(status.userUnlocked, loaded.userUnlocked)
        assertEquals(status.wirelessDebuggingRestored, loaded.wirelessDebuggingRestored)
        assertEquals(status.recoveryDurationMs, loaded.recoveryDurationMs)
        assertEquals(status.failureReason, loaded.failureReason)
        assertEquals(status.failureDetail, loaded.failureDetail)
        assertEquals(status.configuredLauncher, loaded.configuredLauncher)
        assertEquals(status.launcherResult, loaded.launcherResult)
        assertEquals(1, loaded.attempts.size)
        assertEquals("Waiting for Wi-Fi", loaded.attempts.single().outcomeDetail)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)

        override fun getString(key: String?, defValue: String?): String? =
            data[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(
            key: String?,
            defValues: MutableSet<String>?
        ): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue

        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            data[key] as? Float ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            data[key] as? Boolean ?: defValue

        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = InMemoryEditor(data)

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
    }

    private class InMemoryEditor(private val target: LinkedHashMap<String, Any?>) :
        SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private var cleared = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putStringSet(
            key: String?,
            values: MutableSet<String>?
        ): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = values?.toSet()
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = null
        }

        override fun clear(): SharedPreferences.Editor = apply { cleared = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (cleared) target.clear()
            for ((k, v) in pending) {
                if (v == null) target.remove(k) else target[k] = v
            }
        }
    }

    private fun TestScope.createCoordinator(
        reader: FakeSettingsReader,
        store: InMemoryBootStatusStore,
        unlocked: () -> Boolean,
        launcherStarter: BootLauncherStarter,
        postUnlockStarter: PostUnlockKeepAliveStarter = PostUnlockKeepAliveStarter {}
    ): BootRecoveryCoordinator {
        val clock = object : BootClock {
            override fun elapsedRealtimeMs(): Long = testScheduler.currentTime

            override fun currentTimeEpochMs(): Long = 1_700_000_000_000L + testScheduler.currentTime
        }
        return BootRecoveryCoordinator(
            settingsReader = reader,
            bootStatusStore = store,
            userUnlockProbe = object : UserUnlockProbe {
                override fun isUserUnlocked(): Boolean = unlocked()
            },
            launcherStarter = launcherStarter,
            postUnlockStarter = postUnlockStarter,
            clock = clock,
            sleepFn = { ms -> delay(ms) }
        )
    }

    private class RecordingLauncherStarter(
        private val result: Pair<LauncherBootResult, String> =
            LauncherBootResult.NOT_APPLICABLE to "ADB route"
    ) : BootLauncherStarter {
        val calls = mutableListOf<Pair<HostLaunchMethod, Int>>()

        override suspend fun startLauncher(
            method: HostLaunchMethod,
            port: Int
        ): Pair<LauncherBootResult, String> {
            calls += method to port
            return result
        }
    }
}
