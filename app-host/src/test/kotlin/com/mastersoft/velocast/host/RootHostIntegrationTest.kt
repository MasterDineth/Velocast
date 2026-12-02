package com.mastersoft.velocast.host

import com.mastersoft.velocast.host.boot.BootClock
import com.mastersoft.velocast.host.boot.BootPhase
import com.mastersoft.velocast.host.boot.BootRecoveryCoordinator
import com.mastersoft.velocast.host.boot.BootTrigger
import com.mastersoft.velocast.host.boot.InMemoryBootStatusStore
import com.mastersoft.velocast.host.boot.LauncherBootResult
import com.mastersoft.velocast.host.boot.RootBootScriptUpdater
import com.mastersoft.velocast.host.boot.ShizukuBootLauncherStarter
import com.mastersoft.velocast.host.boot.UserUnlockProbe
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.InMemoryHostStatusStore
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.launcher.root.PersistentRootShell
import com.mastersoft.velocast.launcher.root.RootLaunchTarget
import com.mastersoft.velocast.launcher.root.RootLauncher
import com.mastersoft.velocast.launcher.root.RootPaths
import com.mastersoft.velocast.launcher.root.RootServerStatus
import com.mastersoft.velocast.launcher.root.RootServerStatusQuery
import com.mastersoft.velocast.launcher.root.RootShellResult
import com.mastersoft.velocast.launcher.root.RootSupervisorState
import com.mastersoft.velocast.launcher.shizuku.ShizukuFacade
import com.mastersoft.velocast.launcher.shizuku.ShizukuLauncher
import com.mastersoft.velocast.launcher.shizuku.UserServiceBindingHandle
import com.mastersoft.velocast.launcher.shizuku.UserServiceConnectionListener
import com.mastersoft.velocast.protocol.SessionSecrets
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RootHostIntegrationTest {

    @Test
    fun `HostStatusRepository surfaces Optional Advanced warning flags and crash loop reason`() =
        runTest {
            val reader = FakeSettingsReader().apply { configureAllReady() }
            val rootLauncher = RootLauncher(
                shell = FakeShell(),
                targetProvider = { RootLaunchTarget.PushedJar() },
                supervisorScope = this,
                ownsSupervisorScope = false
            )
            val repository = HostStatusRepository(
                engine = ChecklistEngine(reader, FakeGuideIntentFactory()),
                settingsReader = reader,
                serverStatusClient = FakeServerStatusClient(),
                statusStore = InMemoryHostStatusStore(),
                regressionNotifier = FakeRegressionNotifier(),
                rootLauncher = rootLauncher,
                ioDispatcher = UnconfinedTestDispatcher(testScheduler)
            )
            try {
                val refreshed = repository.refresh()
                assertTrue(refreshed.rootLauncherMetadata.isOptional)
                assertTrue(refreshed.rootLauncherMetadata.isAdvanced)
                assertTrue(refreshed.rootLauncherMetadata.requiresSecurityWarning)

                val crashState = RootSupervisorState.StoppedAfterCrashLoop(
                    failureCount = 5,
                    windowMs = 300_000L,
                    reason = "Stopped after 5 failures within 300s: exit 1"
                )
                repository.updateRootSupervisorState(crashState, autoStartEnabled = true)
                assertEquals(crashState, repository.status.value.rootSupervisorState)
                assertTrue(repository.status.value.isRootAutoStartEnabled)
            } finally {
                rootLauncher.close()
            }
        }

    @Test
    fun `RootBootScriptUpdater regenerates Magisk script on app update only when installed`() =
        runTest {
            val shell = FakeShell(bootScriptExists = false)
            val rootLauncher = RootLauncher(
                shell = shell,
                targetProvider = { RootLaunchTarget.InstalledApk("/data/app/new.apk") },
                supervisorScope = this,
                ownsSupervisorScope = false
            )
            val secret = SessionSecrets.generate()
            try {
                val skipped = RootBootScriptUpdater.onAppUpdated(
                    rootLauncher = rootLauncher,
                    port = 27183,
                    pairingSecretProvider = { secret.copyOf() }
                )
                assertEquals(Result.success(false), skipped)

                shell.bootScriptExists = true
                val updated = RootBootScriptUpdater.onAppUpdated(
                    rootLauncher = rootLauncher,
                    port = 27189,
                    pairingSecretProvider = { secret.copyOf() }
                )
                assertEquals(Result.success(true), updated)
                assertTrue(shell.lastScript.orEmpty().contains("PORT=\"27189\""))
            } finally {
                secret.fill(0)
                rootLauncher.close()
            }
        }

    @Test
    fun `BootRecoveryCoordinator sees running Root server without spawning su`() = runTest {
        val reader = FakeSettingsReader().apply { configureAllReady() }
        val bootStore = InMemoryBootStatusStore(
            initialMethod = HostLaunchMethod.ROOT,
            initialPort = 27183
        )
        val shell = FakeShell()
        val rootLauncher = RootLauncher(
            shell = shell,
            targetProvider = { RootLaunchTarget.PushedJar() },
            supervisorScope = this,
            ownsSupervisorScope = false
        )
        val shizukuLauncher = ShizukuLauncher(
            facade = StubShizukuFacade(),
            hostPackageName = "com.mastersoft.velocast.host"
        )
        val secret = SessionSecrets.generate()
        try {
            val starter = ShizukuBootLauncherStarter(
                serverStatusClient = FakeServerStatusClient(
                    ServerProcessState.Running(
                        port = 27183,
                        method = HostLaunchMethod.ROOT,
                        activeSession = false,
                        pid = 3210
                    )
                ),
                shizukuLauncher = shizukuLauncher,
                pairingSecretProvider = { secret.copyOf() },
                rootLauncher = rootLauncher
            )
            val status = createCoordinator(reader, bootStore, starter)
                .handleBootTrigger(BootTrigger.BOOT_COMPLETED)

            assertEquals(BootPhase.SUCCEEDED, status.phase)
            assertEquals(LauncherBootResult.STARTED, status.launcherResult)
            assertTrue(status.launcherDetail?.contains("already running") == true)
            assertEquals(0, shell.execCount)
        } finally {
            secret.fill(0)
            shizukuLauncher.close()
            rootLauncher.close()
        }
    }

    @Test
    fun `BootRecoveryCoordinator starts RootLauncher when stopped after boot`() = runTest {
        val reader = FakeSettingsReader().apply { configureAllReady() }
        val bootStore = InMemoryBootStatusStore(
            initialMethod = HostLaunchMethod.ROOT,
            initialPort = 27183
        )
        var running = false
        val shell = FakeShell(onStart = { running = true })
        val rootLauncher = RootLauncher(
            shell = shell,
            targetProvider = { RootLaunchTarget.InstalledApk("/data/app/host.apk") },
            statusQuery = RootServerStatusQuery { port ->
                if (running) {
                    RootServerStatus(isRunning = true, port = port, pid = 5555, method = "root")
                } else {
                    RootServerStatus(isRunning = false)
                }
            },
            clock = { testScheduler.currentTime },
            sleepFn = { delay(it) },
            supervisorScope = this,
            ownsSupervisorScope = false
        )
        rootLauncher.setSupervisionEnabled(false)
        val shizukuLauncher = ShizukuLauncher(
            facade = StubShizukuFacade(),
            hostPackageName = "com.mastersoft.velocast.host"
        )
        val secret = SessionSecrets.generate()
        try {
            val starter = ShizukuBootLauncherStarter(
                serverStatusClient = FakeServerStatusClient(ServerProcessState.Stopped),
                shizukuLauncher = shizukuLauncher,
                pairingSecretProvider = { secret.copyOf() },
                rootLauncher = rootLauncher
            )
            val status = createCoordinator(reader, bootStore, starter)
                .handleBootTrigger(BootTrigger.BOOT_COMPLETED)

            assertEquals(BootPhase.SUCCEEDED, status.phase)
            assertEquals(LauncherBootResult.STARTED, status.launcherResult)
            assertTrue(status.launcherDetail?.contains("port 27183") == true)
            assertFalse(shell.execCount == 0)
        } finally {
            secret.fill(0)
            shizukuLauncher.close()
            rootLauncher.close()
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

    private class FakeShell(
        var bootScriptExists: Boolean = false,
        private val onStart: () -> Unit = {}
    ) : PersistentRootShell {
        var execCount = 0
        var lastScript: String? = null

        override suspend fun isRootGranted(): Boolean = true

        override fun isAlive(): Boolean = true

        override suspend fun exec(commands: List<String>): RootShellResult {
            execCount += 1
            val joined = commands.joinToString("\n")
            return when {
                joined.contains("echo 'PRESENT'") -> {
                    RootShellResult(
                        0,
                        stdout = listOf(if (bootScriptExists) "PRESENT" else "ABSENT")
                    )
                }

                joined.contains("VELOCAST_MAGISK_EOF_") -> {
                    bootScriptExists = true
                    lastScript = joined
                    RootShellResult(0)
                }

                joined.contains("STARTED:") -> {
                    onStart()
                    RootShellResult(0, stdout = listOf("STARTED:5555"))
                }

                else -> RootShellResult(0)
            }
        }

        override fun close() = Unit
    }

    private class StubShizukuFacade : ShizukuFacade {
        override fun isInstalled(): Boolean = false
        override fun pingBinder(): Boolean = false
        override fun isPreV11(): Boolean = false
        override fun isPermissionGranted(): Boolean = false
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
        ): UserServiceBindingHandle = object : UserServiceBindingHandle {
            override fun unbind(remove: Boolean) = Unit
        }
    }
}
