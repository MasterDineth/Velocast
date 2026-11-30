package com.mastersoft.velocast.host

import com.mastersoft.velocast.host.boot.BootClock
import com.mastersoft.velocast.host.boot.BootFailureReason
import com.mastersoft.velocast.host.boot.BootPhase
import com.mastersoft.velocast.host.boot.BootRecoveryCoordinator
import com.mastersoft.velocast.host.boot.BootTrigger
import com.mastersoft.velocast.host.boot.InMemoryBootStatusStore
import com.mastersoft.velocast.host.boot.LauncherBootResult
import com.mastersoft.velocast.host.boot.ShizukuBootLauncherStarter
import com.mastersoft.velocast.host.boot.UserUnlockProbe
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.InMemoryHostStatusStore
import com.mastersoft.velocast.host.status.ShizukuServerStatusClient
import com.mastersoft.velocast.launcher.shizuku.ServerAdvertiser
import com.mastersoft.velocast.launcher.shizuku.ServerUserServiceProxy
import com.mastersoft.velocast.launcher.shizuku.ShizukuFacade
import com.mastersoft.velocast.launcher.shizuku.ShizukuLauncher
import com.mastersoft.velocast.launcher.shizuku.ShizukuNextAction
import com.mastersoft.velocast.launcher.shizuku.ShizukuState
import com.mastersoft.velocast.launcher.shizuku.UserServiceBindingHandle
import com.mastersoft.velocast.launcher.shizuku.UserServiceConnectionListener
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.protocol.VeloCastDiscoveryRecord
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShizukuHostIntegrationTest {

    @Test
    fun `HostStatusRepository reports Shizuku state and action without blocking ADB readiness`() =
        runTest {
            val reader = FakeSettingsReader().apply { configureAllReady() }
            val facade = FakeShizukuFacade(installed = false, binderAlive = false)
            val shizukuLauncher = ShizukuLauncher(
                facade = facade,
                hostPackageName = "com.mastersoft.velocast.host"
            )
            val repository = HostStatusRepository(
                engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
                settingsReader = reader,
                serverStatusClient = ShizukuServerStatusClient(
                    statusLineProvider = { shizukuLauncher.queryStatusLine() },
                    ioDispatcher = UnconfinedTestDispatcher(testScheduler)
                ),
                statusStore = InMemoryHostStatusStore(),
                regressionNotifier = FakeRegressionNotifier(),
                shizukuLauncher = shizukuLauncher,
                ioDispatcher = UnconfinedTestDispatcher(testScheduler)
            )
            try {
                val notInstalled = repository.refresh()
                assertEquals(HostReadiness.READY, notInstalled.readiness)
                assertEquals(ShizukuState.NotInstalled, notInstalled.shizukuState)
                assertEquals(ShizukuNextAction.INSTALL_SHIZUKU, notInstalled.shizukuNextAction)

                facade.installed = true
                val notRunning = repository.refresh()
                assertEquals(HostReadiness.READY, notRunning.readiness)
                assertEquals(ShizukuState.NotRunning, notRunning.shizukuState)
                assertEquals(ShizukuNextAction.START_SHIZUKU, notRunning.shizukuNextAction)

                facade.binderAlive = true
                val permNeeded = repository.refresh()
                assertEquals(HostReadiness.READY, permNeeded.readiness)
                assertEquals(ShizukuState.PermissionNeeded, permNeeded.shizukuState)
                assertEquals(ShizukuNextAction.REQUEST_PERMISSION, permNeeded.shizukuNextAction)

                facade.permissionGranted = true
                val ready = repository.refresh()
                assertEquals(HostReadiness.READY, ready.readiness)
                assertEquals(ShizukuState.Ready, ready.shizukuState)
                assertEquals(ShizukuNextAction.NONE, ready.shizukuNextAction)
            } finally {
                shizukuLauncher.close()
            }
        }

    @Test
    fun `post boot waits for Shizuku binder with backoff starts server and logs result`() =
        runTest {
            val reader = FakeSettingsReader().apply { configureAllReady() }
            val bootStore = InMemoryBootStatusStore(
                initialMethod = HostLaunchMethod.SHIZUKU,
                initialPort = 27183
            )
            val facade = FakeShizukuFacade(
                installed = true,
                binderAlive = false,
                permissionGranted = true
            )
            val advertiser = FakeServerAdvertiser()
            var waitPolls = 0
            val shizukuLauncher = ShizukuLauncher(
                facade = facade,
                hostPackageName = "com.mastersoft.velocast.host",
                advertiser = advertiser,
                deviceIdProvider = { "host-boot-01" },
                clock = { testScheduler.currentTime },
                sleepFn = { ms ->
                    waitPolls += 1
                    if (waitPolls == 2) {
                        facade.binderAlive = true
                    }
                    delay(ms)
                }
            )
            val secret = SessionSecrets.generate()
            try {
                val starter = ShizukuBootLauncherStarter(
                    serverStatusClient = ShizukuServerStatusClient(
                        statusLineProvider = { shizukuLauncher.queryStatusLine() },
                        ioDispatcher = UnconfinedTestDispatcher(testScheduler)
                    ),
                    shizukuLauncher = shizukuLauncher,
                    pairingSecretProvider = { secret.copyOf() },
                    waitTimeoutMs = 15_000L,
                    initialBackoffMs = 1_000L,
                    maxBackoffMs = 4_000L
                )
                val coordinator = createCoordinator(reader, bootStore, starter)
                val status = coordinator.handleBootTrigger(BootTrigger.BOOT_COMPLETED)

                assertEquals(BootPhase.SUCCEEDED, status.phase)
                assertEquals(HostLaunchMethod.SHIZUKU, status.configuredLauncher)
                assertEquals(LauncherBootResult.STARTED, status.launcherResult)
                assertTrue(status.launcherDetail?.contains("port 27183") == true)
                assertTrue(status.attempts.last().outcomeDetail.contains("STARTED"))
                assertTrue(advertiser.isAdvertising.value)
                assertTrue(shizukuLauncher.isRunning())
            } finally {
                secret.fill(0)
                shizukuLauncher.close()
            }
        }

    @Test
    fun `post boot surfaces missing pairing secret for Shizuku`() = runTest {
        val reader = FakeSettingsReader().apply { configureAllReady() }
        val bootStore = InMemoryBootStatusStore(
            initialMethod = HostLaunchMethod.SHIZUKU,
            initialPort = 27183
        )
        val facade = FakeShizukuFacade(installed = true, binderAlive = false)
        val shizukuLauncher = ShizukuLauncher(
            facade = facade,
            hostPackageName = "com.mastersoft.velocast.host",
            clock = { testScheduler.currentTime },
            sleepFn = { delay(it) }
        )
        try {
            val missingSecretStarter = ShizukuBootLauncherStarter(
                serverStatusClient = FakeServerStatusClient(),
                shizukuLauncher = shizukuLauncher,
                pairingSecretProvider = { null }
            )
            val missingSecretStatus = createCoordinator(reader, bootStore, missingSecretStarter)
                .handleBootTrigger(BootTrigger.BOOT_COMPLETED)
            assertEquals(LauncherBootResult.FAILED, missingSecretStatus.launcherResult)
            assertTrue(
                missingSecretStatus.launcherDetail?.contains("No pairing secret") == true
            )
        } finally {
            shizukuLauncher.close()
        }
    }

    @Test
    fun `post boot surfaces Shizuku binder timeout even without WRITE_SECURE_SETTINGS`() = runTest {
        val reader = FakeSettingsReader().apply {
            configureAllReady()
            writeSecureSettingsGranted = false
        }
        val bootStore = InMemoryBootStatusStore(
            initialMethod = HostLaunchMethod.SHIZUKU,
            initialPort = 27183
        )
        val facade = FakeShizukuFacade(installed = true, binderAlive = false)
        val shizukuLauncher = ShizukuLauncher(
            facade = facade,
            hostPackageName = "com.mastersoft.velocast.host",
            clock = { testScheduler.currentTime },
            sleepFn = { delay(it) }
        )
        val secret = SessionSecrets.generate()
        try {
            val timeoutStarter = ShizukuBootLauncherStarter(
                serverStatusClient = FakeServerStatusClient(),
                shizukuLauncher = shizukuLauncher,
                pairingSecretProvider = { secret.copyOf() },
                waitTimeoutMs = 5_000L,
                initialBackoffMs = 1_000L,
                maxBackoffMs = 2_000L
            )
            val timeoutStatus = createCoordinator(reader, bootStore, timeoutStarter)
                .handleBootTrigger(BootTrigger.BOOT_COMPLETED)
            assertEquals(BootPhase.FAILED, timeoutStatus.phase)
            assertEquals(
                BootFailureReason.MISSING_WRITE_SECURE_SETTINGS,
                timeoutStatus.failureReason
            )
            assertEquals(LauncherBootResult.FAILED, timeoutStatus.launcherResult)
            assertTrue(timeoutStatus.launcherDetail?.contains("Timed out") == true)
            assertTrue(timeoutStatus.attempts.last().outcomeDetail.contains("Timed out"))
            assertFalse(shizukuLauncher.isRunning())
        } finally {
            secret.fill(0)
            shizukuLauncher.close()
        }
    }

    private fun TestScope.createCoordinator(
        reader: FakeSettingsReader,
        store: InMemoryBootStatusStore,
        starter: ShizukuBootLauncherStarter
    ): BootRecoveryCoordinator {
        val clock = object : BootClock {
            override fun elapsedRealtimeMs(): Long = testScheduler.currentTime
            override fun currentTimeEpochMs(): Long = 1_700_000_000_000L + testScheduler.currentTime
        }
        return BootRecoveryCoordinator(
            settingsReader = reader,
            bootStatusStore = store,
            userUnlockProbe = object : UserUnlockProbe {
                override fun isUserUnlocked(): Boolean = true
            },
            launcherStarter = starter,
            clock = clock,
            sleepFn = { delay(it) }
        )
    }

    private class FakeServerAdvertiser : ServerAdvertiser {
        private val _isAdvertising = MutableStateFlow(false)
        private val _currentRecord = MutableStateFlow<VeloCastDiscoveryRecord?>(null)
        override val isAdvertising = _isAdvertising
        override val currentRecord = _currentRecord

        override fun startAdvertising(port: Int, record: VeloCastDiscoveryRecord) {
            _currentRecord.value = record
            _isAdvertising.value = true
        }

        override fun stopAdvertising() {
            _isAdvertising.value = false
            _currentRecord.value = null
        }
    }

    private class FakeShizukuFacade(
        var installed: Boolean = false,
        var binderAlive: Boolean = false,
        var permissionGranted: Boolean = false
    ) : ShizukuFacade {
        private val proxy = object : ServerUserServiceProxy {
            private var running = false
            private var boundPort = 0

            override fun startServer(
                bindAddress: String,
                port: Int,
                pairingSecret: ByteArray,
                logLevelOrdinal: Int,
                bitrateModeOrdinal: Int,
                sendBufferBytes: Int
            ): Int {
                boundPort = if (port == 0) 27183 else port
                running = true
                return boundPort
            }

            override fun stopServer() {
                running = false
            }

            override fun isServerRunning(): Boolean = running

            override fun queryStatusLine(): String = if (running) {
                "RUNNING port=$boundPort method=shizuku active=0 pid=1234"
            } else {
                "STOPPED"
            }

            override fun getPid(): Int = 1234

            override fun getUid(): Int = 2000

            override fun destroy() {
                stopServer()
            }
        }

        override fun isInstalled(): Boolean = installed
        override fun pingBinder(): Boolean = binderAlive
        override fun isPreV11(): Boolean = false
        override fun isPermissionGranted(): Boolean = binderAlive && permissionGranted
        override fun requestPermission(requestCode: Int) = Unit
        override fun addBinderReceivedListenerSticky(listener: () -> Unit): AutoCloseable =
            AutoCloseable {}
        override fun addBinderDeadListener(listener: () -> Unit): AutoCloseable = AutoCloseable {}
        override fun addRequestPermissionResultListener(
            listener: (Int, Boolean) -> Unit
        ): AutoCloseable = AutoCloseable {}

        override fun bindUserService(
            packageName: String,
            className: String,
            tag: String,
            processNameSuffix: String,
            versionCode: Int,
            debuggable: Boolean,
            daemon: Boolean,
            listener: UserServiceConnectionListener
        ): UserServiceBindingHandle {
            listener.onConnected(proxy)
            return object : UserServiceBindingHandle {
                override fun unbind(remove: Boolean) {
                    if (remove) proxy.destroy()
                    listener.onDisconnected()
                }
            }
        }
    }
}
