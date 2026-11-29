package com.mastersoft.velocast.launcher.shizuku

import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.protocol.VeloCastDiscoveryRecord
import com.mastersoft.velocast.server.HostServerLaunchConfig
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShizukuLauncherStateMachineTest {

    @Test
    fun `state transitions cover NotInstalled NotRunning PermissionNeeded Ready and binder dead`() {
        val facade = FakeShizukuFacade(
            installed = false,
            binderAlive = false,
            permissionGranted = false
        )
        val launcher = ShizukuLauncher(
            facade = facade,
            hostPackageName = "com.mastersoft.velocast.host"
        )
        try {
            assertEquals(ShizukuState.NotInstalled, launcher.state.value)
            assertEquals(ShizukuNextAction.INSTALL_SHIZUKU, launcher.state.value.nextAction())
            assertFalse(launcher.requestPermission())

            facade.installed = true
            assertEquals(ShizukuState.NotRunning, launcher.refreshState())
            assertEquals(ShizukuNextAction.START_SHIZUKU, launcher.state.value.nextAction())
            assertFalse(launcher.requestPermission())

            facade.binderAlive = true
            facade.emitBinderReceived()
            assertEquals(ShizukuState.PermissionNeeded, launcher.state.value)
            assertEquals(ShizukuNextAction.REQUEST_PERMISSION, launcher.state.value.nextAction())

            assertTrue(launcher.requestPermission())
            assertEquals(
                listOf(ShizukuLauncher.DEFAULT_PERMISSION_REQUEST_CODE),
                facade.permissionRequests
            )

            facade.emitPermissionResult(
                ShizukuLauncher.DEFAULT_PERMISSION_REQUEST_CODE,
                granted = false
            )
            assertEquals(ShizukuState.PermissionNeeded, launcher.state.value)

            facade.permissionGranted = true
            facade.emitPermissionResult(
                ShizukuLauncher.DEFAULT_PERMISSION_REQUEST_CODE,
                granted = true
            )
            assertEquals(ShizukuState.Ready, launcher.state.value)
            assertEquals(ShizukuNextAction.NONE, launcher.state.value.nextAction())

            facade.binderAlive = false
            facade.emitBinderDead()
            assertEquals(ShizukuState.NotRunning, launcher.state.value)

            facade.installed = false
            assertEquals(ShizukuState.NotInstalled, launcher.refreshState())
        } finally {
            launcher.close()
        }
    }

    @Test
    fun `pre-v11 Shizuku is treated safely as NotRunning`() {
        val facade = FakeShizukuFacade(
            installed = true,
            binderAlive = true,
            preV11 = true,
            permissionGranted = true
        )
        val launcher = ShizukuLauncher(
            facade = facade,
            hostPackageName = "com.mastersoft.velocast.host"
        )
        try {
            assertEquals(ShizukuState.NotRunning, launcher.state.value)
            assertFalse(launcher.requestPermission())
        } finally {
            launcher.close()
        }
    }

    @Test
    fun `start delivers secret through binder advertises mDNS and cleans up on stop or death`() =
        runTest {
            val facade = FakeShizukuFacade(
                installed = true,
                binderAlive = true,
                permissionGranted = true
            )
            val advertiser = FakeServerAdvertiser()
            val launcher = ShizukuLauncher(
                facade = facade,
                hostPackageName = "com.mastersoft.velocast.host",
                advertiser = advertiser,
                deviceIdProvider = { "host-device-01" }
            )
            val secret = SessionSecrets.generate()
            val expectedSecret = secret.copyOf()
            try {
                val endpoint = launcher.start(
                    config = HostServerLaunchConfig(port = 27189, bindAddress = "0.0.0.0"),
                    pairingSecretProvider = { secret }
                )
                assertEquals(27189, endpoint.port)
                assertEquals("shizuku", endpoint.launchMethod)
                assertEquals(2000, endpoint.uid)
                assertTrue(launcher.isRunning())
                assertEquals(
                    "RUNNING port=27189 method=shizuku active=0 pid=4242",
                    launcher.queryStatusLine()
                )
                assertTrue(secret.all { it == 0.toByte() })
                assertArrayEquals(expectedSecret, facade.serviceProxy.lastSecretReceived)

                assertTrue(advertiser.isAdvertising.value)
                assertEquals(27189, advertiser.advertisedPort)
                assertEquals("host-device-01", advertiser.currentRecord.value?.deviceId)
                assertEquals(ProtocolV2.VERSION, advertiser.currentRecord.value?.protocolVersion)

                launcher.stop()
                assertFalse(launcher.isRunning())
                assertNull(launcher.activeEndpoint.value)
                assertFalse(advertiser.isAdvertising.value)
                assertTrue(facade.serviceProxy.stoppedCount >= 1)
                assertEquals(listOf(true), facade.unbindRemoveFlags)

                // Start again, then simulate binder death
                val secret2 = expectedSecret.copyOf()
                launcher.start(
                    config = HostServerLaunchConfig(port = 27190),
                    pairingSecretProvider = { secret2 }
                )
                assertTrue(advertiser.isAdvertising.value)
                facade.binderAlive = false
                facade.emitBinderDead()

                assertEquals(ShizukuState.NotRunning, launcher.state.value)
                assertNull(launcher.activeEndpoint.value)
                assertFalse(advertiser.isAdvertising.value)
            } finally {
                expectedSecret.fill(0)
                launcher.close()
            }
        }

    @Test
    fun `start fails with typed ShizukuLauncherException when not Ready`() = runTest {
        val facade = FakeShizukuFacade(
            installed = true,
            binderAlive = false,
            permissionGranted = false
        )
        val launcher = ShizukuLauncher(
            facade = facade,
            hostPackageName = "com.mastersoft.velocast.host"
        )
        try {
            try {
                launcher.start(pairingSecretProvider = { SessionSecrets.generate() })
                fail("Expected ShizukuLauncherException")
            } catch (e: ShizukuLauncherException) {
                assertEquals(ShizukuState.NotRunning, e.state)
            }
        } finally {
            launcher.close()
        }
    }

    @Test
    fun `waitForBinderAndStart retries with backoff after boot and starts once binder arrives`() =
        runTest {
            val facade = FakeShizukuFacade(
                installed = true,
                binderAlive = false,
                permissionGranted = true
            )
            val advertiser = FakeServerAdvertiser()
            var sleepCalls = 0
            val launcher = ShizukuLauncher(
                facade = facade,
                hostPackageName = "com.mastersoft.velocast.host",
                advertiser = advertiser,
                deviceIdProvider = { "boot-device-09" },
                clock = { testScheduler.currentTime },
                sleepFn = { ms ->
                    sleepCalls += 1
                    if (sleepCalls == 3) {
                        facade.binderAlive = true
                    }
                    delay(ms)
                }
            )
            val secret = SessionSecrets.generate()
            try {
                val outcome = launcher.waitForBinderAndStart(
                    config = HostServerLaunchConfig(port = 27183),
                    pairingSecretProvider = { secret },
                    timeoutMs = 30_000L,
                    initialBackoffMs = 1_000L,
                    maxBackoffMs = 4_000L
                )
                assertEquals(ShizukuBootStatus.STARTED, outcome.status)
                assertEquals(4, outcome.attempts)
                assertEquals(7_000L, outcome.elapsedMs) // 1s + 2s + 4s
                assertEquals(27183, outcome.endpoint?.port)
                assertTrue(advertiser.isAdvertising.value)
            } finally {
                secret.fill(0)
                launcher.close()
            }
        }

    @Test
    fun `waitForBinderAndStart surfaces timeout permission needed and not installed cleanly`() =
        runTest {
            val notRunningFacade = FakeShizukuFacade(installed = true, binderAlive = false)
            val timeoutLauncher = ShizukuLauncher(
                facade = notRunningFacade,
                hostPackageName = "com.mastersoft.velocast.host",
                clock = { testScheduler.currentTime },
                sleepFn = { delay(it) }
            )
            try {
                val timedOut = timeoutLauncher.waitForBinderAndStart(
                    pairingSecretProvider = { SessionSecrets.generate() },
                    timeoutMs = 10_000L,
                    initialBackoffMs = 2_000L,
                    maxBackoffMs = 4_000L
                )
                assertEquals(ShizukuBootStatus.TIMED_OUT, timedOut.status)
                assertEquals(10_000L, timedOut.elapsedMs)
                assertNull(timedOut.endpoint)
            } finally {
                timeoutLauncher.close()
            }

            val permFacade = FakeShizukuFacade(
                installed = true,
                binderAlive = true,
                permissionGranted = false
            )
            val permLauncher = ShizukuLauncher(
                facade = permFacade,
                hostPackageName = "com.mastersoft.velocast.host",
                clock = { testScheduler.currentTime }
            )
            try {
                val permOutcome = permLauncher.waitForBinderAndStart(
                    pairingSecretProvider = { SessionSecrets.generate() }
                )
                assertEquals(ShizukuBootStatus.PERMISSION_NEEDED, permOutcome.status)
                assertEquals(1, permOutcome.attempts)
            } finally {
                permLauncher.close()
            }
        }

    private class FakeServerAdvertiser : ServerAdvertiser {
        private val _isAdvertising = MutableStateFlow(false)
        private val _currentRecord = MutableStateFlow<VeloCastDiscoveryRecord?>(null)

        override val isAdvertising = _isAdvertising
        override val currentRecord = _currentRecord
        var advertisedPort: Int? = null

        override fun startAdvertising(
            port: Int,
            record: com.mastersoft.velocast.protocol.VeloCastDiscoveryRecord
        ) {
            advertisedPort = port
            _currentRecord.value = record
            _isAdvertising.value = true
        }

        override fun stopAdvertising() {
            _isAdvertising.value = false
            _currentRecord.value = null
        }
    }

    private class FakeServerUserServiceProxy : ServerUserServiceProxy {
        var running = false
        var activePort = 0
        var stoppedCount = 0
        var lastSecretReceived: ByteArray? = null

        override fun startServer(
            bindAddress: String,
            port: Int,
            pairingSecret: ByteArray,
            logLevelOrdinal: Int,
            bitrateModeOrdinal: Int,
            sendBufferBytes: Int
        ): Int {
            lastSecretReceived = pairingSecret.copyOf()
            activePort = if (port == 0) 27199 else port
            running = true
            return activePort
        }

        override fun stopServer() {
            stoppedCount += 1
            running = false
        }

        override fun isServerRunning(): Boolean = running

        override fun queryStatusLine(): String = if (running) {
            "RUNNING port=$activePort method=shizuku active=0 pid=4242"
        } else {
            "STOPPED"
        }

        override fun getPid(): Int = 4242

        override fun getUid(): Int = 2000

        override fun destroy() {
            stopServer()
        }
    }

    private class FakeShizukuFacade(
        var installed: Boolean = false,
        var binderAlive: Boolean = false,
        var preV11: Boolean = false,
        var permissionGranted: Boolean = false
    ) : ShizukuFacade {
        val permissionRequests = mutableListOf<Int>()
        val unbindRemoveFlags = mutableListOf<Boolean>()
        val serviceProxy = FakeServerUserServiceProxy()

        private val receivedListeners = CopyOnWriteArrayList<() -> Unit>()
        private val deadListeners = CopyOnWriteArrayList<() -> Unit>()
        private val permissionListeners = CopyOnWriteArrayList<(Int, Boolean) -> Unit>()

        override fun isInstalled(): Boolean = installed

        override fun pingBinder(): Boolean = binderAlive

        override fun isPreV11(): Boolean = preV11

        override fun isPermissionGranted(): Boolean = binderAlive && !preV11 && permissionGranted

        override fun requestPermission(requestCode: Int) {
            permissionRequests += requestCode
        }

        override fun addBinderReceivedListenerSticky(listener: () -> Unit): AutoCloseable {
            receivedListeners += listener
            if (binderAlive) listener()
            return AutoCloseable { receivedListeners.remove(listener) }
        }

        override fun addBinderDeadListener(listener: () -> Unit): AutoCloseable {
            deadListeners += listener
            return AutoCloseable { deadListeners.remove(listener) }
        }

        override fun addRequestPermissionResultListener(
            listener: (requestCode: Int, granted: Boolean) -> Unit
        ): AutoCloseable {
            permissionListeners += listener
            return AutoCloseable { permissionListeners.remove(listener) }
        }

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
            listener.onConnected(serviceProxy)
            return object : UserServiceBindingHandle {
                override fun unbind(remove: Boolean) {
                    unbindRemoveFlags += remove
                    if (remove) {
                        serviceProxy.destroy()
                    }
                    listener.onDisconnected()
                }
            }
        }

        fun emitBinderReceived() {
            for (l in receivedListeners) l()
        }

        fun emitBinderDead() {
            for (l in deadListeners) l()
        }

        fun emitPermissionResult(requestCode: Int, granted: Boolean) {
            for (l in permissionListeners) l(requestCode, granted)
        }
    }
}
