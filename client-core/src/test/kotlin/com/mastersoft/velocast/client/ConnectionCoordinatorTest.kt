package com.mastersoft.velocast.client

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private class MutableFakeClock(
    private var nowMs: Long = 1_000L,
    private var wallMs: Long = 1_700_000_000_000L
) : SessionClock {
    fun advanceBy(deltaMs: Long) {
        nowMs += deltaMs
        wallMs += deltaMs
    }

    override fun monotonicMillis(): Long = nowMs

    override fun wallClockMillis(): Long = wallMs
}

private class FakeSessionEngineHandle : SessionEngineHandle {
    private val mutableState = MutableStateFlow<SessionState>(SessionState.Idle)
    override val state: StateFlow<SessionState> = mutableState.asStateFlow()

    override var isSessionEncrypted: Boolean = false
    var connectCalls: Int = 0
        private set
    var disconnectCalls: Int = 0
        private set
    var closeCalls: Int = 0
        private set
    var retryNowCalls: Int = 0
        private set

    fun emit(newState: SessionState) {
        mutableState.value = newState
    }

    override fun connect() {
        connectCalls += 1
        mutableState.value = SessionState.Connecting()
    }

    override suspend fun pause() = Unit

    override suspend fun resume() = Unit

    override fun retryNow() {
        retryNowCalls += 1
    }

    override suspend fun sendControl(command: ControlCommand) = Unit

    override suspend fun disconnect() {
        disconnectCalls += 1
        mutableState.value = SessionState.Idle
    }

    override fun close() {
        closeCalls += 1
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionCoordinatorTest {

    private fun testDevice(
        id: String,
        name: String = "Phone $id",
        address: String? = "192.168.1.10",
        method: LaunchMethod = LaunchMethod.ADB_WIFI,
        lastSeen: Long = 0L
    ) = Device(
        id = id,
        displayName = name,
        lastAddress = address,
        method = method,
        lastSeen = lastSeen
    )

    @Test
    fun `empty device store emits NoDevices`() = runTest {
        val store = InMemoryDeviceStore()
        val coordinator = ConnectionCoordinator(
            deviceStore = store,
            engineFactory = { _, _ -> FakeSessionEngineHandle() },
            scope = backgroundScope
        )
        coordinator.autoConnect(ConnectionLaunchSource.APP_LAUNCH)
        assertEquals(CoordinatorState.NoDevices, coordinator.state.value)
    }

    @Test
    fun `single device auto-connects and stays alive across config changes`() = runTest {
        val store = InMemoryDeviceStore().apply { upsert(testDevice("dev-1")) }
        val creations = AtomicInteger(0)
        val createdEngine = FakeSessionEngineHandle()
        val coordinator = ConnectionCoordinator(
            deviceStore = store,
            engineFactory = { _, _ ->
                creations.incrementAndGet()
                createdEngine
            },
            scope = backgroundScope
        )

        coordinator.autoConnect(ConnectionLaunchSource.APP_LAUNCH)
        runCurrent()

        assertEquals(1, creations.get())
        assertEquals(1, createdEngine.connectCalls)
        assertSame(createdEngine, coordinator.activeEngine)

        // Simulate Activity recreation / configuration change re-invoking autoConnect.
        coordinator.autoConnect(ConnectionLaunchSource.APP_LAUNCH)
        runCurrent()

        assertEquals(1, creations.get())
        assertEquals(1, createdEngine.connectCalls)
        val active = coordinator.state.value as CoordinatorState.Active
        assertEquals("dev-1", active.device.id)
    }

    @Test
    fun `multiple devices pick only ready one or show chooser and honor preferLastUsed`() =
        runTest {
            val d1 = testDevice("dev-1", name = "Pixel Old", lastSeen = 100L)
            val d2 = testDevice("dev-2", name = "Galaxy Old", address = null, lastSeen = 200L)
            val store = InMemoryDeviceStore().apply {
                upsert(d1)
                upsert(d2)
            }
            val engines = mutableMapOf<String, FakeSessionEngineHandle>()
            val lastUsedStore = InMemoryLastUsedDeviceStore("dev-2")

            val coordinator = ConnectionCoordinator(
                deviceStore = store,
                engineFactory = { device, _ ->
                    FakeSessionEngineHandle().also { engines[device.id] = it }
                },
                scope = backgroundScope,
                lastUsedDeviceStore = lastUsedStore
            )

            // d2 has null address so only d1 is READY -> picks the only ready device.
            coordinator.autoConnect(
                ConnectionLaunchSource.QUICK_SETTINGS_TILE,
                preferLastUsed = true
            )
            runCurrent()
            assertEquals("dev-1", (coordinator.state.value as CoordinatorState.Active).device.id)
            coordinator.disconnect()

            // Make both devices READY: default auto-connect shows chooser, preferLastUsed picks last used.
            store.upsert(d2.copy(lastAddress = "192.168.1.20"))
            coordinator.autoConnect(ConnectionLaunchSource.APP_LAUNCH, preferLastUsed = false)
            runCurrent()
            val choosing = coordinator.state.value as CoordinatorState.ChoosingDevice
            assertEquals(2, choosing.candidates.size)
            assertEquals("dev-2", choosing.suggestedDeviceId)
            assertTrue(choosing.candidates.all { it.readiness == DeviceReadiness.READY })

            coordinator.autoConnect(ConnectionLaunchSource.APP_SHORTCUT, preferLastUsed = true)
            runCurrent()
            val active = coordinator.state.value as CoordinatorState.Active
            assertEquals("dev-2", active.device.id)
            assertEquals(ConnectionLaunchSource.APP_SHORTCUT, active.launchSource)
        }

    @Test
    fun `reconnect integration retries within configured window and stops on user disconnect`() =
        runTest {
            val store = InMemoryDeviceStore().apply { upsert(testDevice("dev-1")) }
            val clock = MutableFakeClock(10_000L)
            val engines = mutableListOf<FakeSessionEngineHandle>()
            val delays = mutableListOf<Long>()
            val coordinator = ConnectionCoordinator(
                deviceStore = store,
                engineFactory = { _, _ ->
                    FakeSessionEngineHandle().also { engines += it }
                },
                scope = this,
                clock = clock,
                reconnectConfig = ReconnectConfig(
                    initialDelayMs = 1_000L,
                    maxDelayMs = 4_000L,
                    maxDurationMs = 5_000L
                ),
                delayFn = { ms ->
                    delays += ms
                    clock.advanceBy(ms)
                },
                ioDispatcher = StandardTestDispatcher(testScheduler)
            )

            coordinator.connectDevice("dev-1", ConnectionLaunchSource.NOTIFICATION_ACTION)
            runCurrent()
            val firstEngine = engines.single()
            assertEquals(1, firstEngine.connectCalls)

            // First retryable failure triggers backoff retry #1 (1000 ms).
            firstEngine.emit(SessionState.Failed(SessionError.LinkLost("wifi dropped")))
            advanceUntilIdle()
            assertEquals(listOf(1_000L), delays)
            assertEquals(2, firstEngine.connectCalls)

            // Second retryable failure triggers backoff retry #2 (2000 ms).
            firstEngine.emit(SessionState.Failed(SessionError.LinkLost("still offline")))
            advanceUntilIdle()
            assertEquals(listOf(1_000L, 2_000L), delays)
            assertEquals(3, firstEngine.connectCalls)

            // Third failure would require 4000 ms (total 7000 > 5000 window) -> stops in Failed.
            firstEngine.emit(SessionState.Failed(SessionError.LinkLost("window expired")))
            advanceUntilIdle()
            assertEquals(3, firstEngine.connectCalls)
            val expiredState = coordinator.state.value as CoordinatorState.Active
            assertTrue(expiredState.sessionState is SessionState.Failed)

            // Reconnect succeeds when streaming, resetting window; user disconnect stops cleanly.
            coordinator.connectDevice("dev-1")
            runCurrent()
            assertEquals(1, firstEngine.disconnectCalls)
            assertEquals(1, firstEngine.closeCalls)

            val secondEngine = engines[1]
            secondEngine.emit(
                SessionState.Streaming(
                    endpoint = defaultTestEndpoint(),
                    negotiatedVersion = 2,
                    negotiatedFeatures = SessionConfig.DEFAULT_WANTED_FEATURES
                )
            )
            runCurrent()
            assertEquals(clock.wallClockMillis(), store.get("dev-1")?.lastSeen)

            coordinator.disconnect()
            assertEquals(CoordinatorState.Idle, coordinator.state.value)
            assertNull(coordinator.activeEngine)
            assertEquals(1, secondEngine.disconnectCalls)
            assertEquals(1, secondEngine.closeCalls)
        }

    @Test
    fun `non-retryable failure does not retry and retryNow wakes pending backoff`() = runTest {
        val d1 = testDevice("dev-1")
        val store = InMemoryDeviceStore().apply { upsert(d1) }
        val clock = MutableFakeClock(20_000L)
        val engine = FakeSessionEngineHandle()
        val coordinator = ConnectionCoordinator(
            deviceStore = store,
            engineFactory = { _, _ -> engine },
            scope = this,
            clock = clock,
            reconnectConfig = ReconnectConfig(
                initialDelayMs = 10_000L,
                maxDelayMs = 15_000L,
                maxDurationMs = 60_000L
            ),
            delayFn = { ms -> kotlinx.coroutines.delay(ms) }
        )

        coordinator.connectDevice("dev-1")
        runCurrent()
        assertEquals(1, engine.connectCalls)

        // Retryable failure starts backoff wait; retryNow() wakes it before 10_000 ms elapses.
        engine.emit(SessionState.Failed(SessionError.LinkLost("brief drop")))
        runCurrent()
        val reconnectingActive = coordinator.state.value as CoordinatorState.Active
        assertTrue(reconnectingActive.sessionState is SessionState.Reconnecting)
        coordinator.retryNow()
        runCurrent()
        assertEquals(1, engine.retryNowCalls)
        assertEquals(2, engine.connectCalls)

        // Non-retryable failure stops immediately without entering Reconnecting.
        engine.emit(SessionState.Failed(SessionError.AuthExpired("expired")))
        runCurrent()
        val failedState = coordinator.state.value as CoordinatorState.Active
        assertTrue(failedState.sessionState is SessionState.Failed)
        assertEquals(2, engine.connectCalls)

        coordinator.disconnect()
    }

    @Test
    fun `streaming persists wallClockMillis rather than monotonicMillis in lastSeen`() = runTest {
        val store = InMemoryDeviceStore().apply { upsert(testDevice("dev-1")) }
        val clock = MutableFakeClock(nowMs = 10_000L, wallMs = 1_700_000_000_000L)
        val engine = FakeSessionEngineHandle()
        val coordinator = ConnectionCoordinator(
            deviceStore = store,
            engineFactory = { _, _ -> engine },
            scope = this,
            clock = clock
        )

        coordinator.connectDevice("dev-1")
        runCurrent()
        engine.emit(
            SessionState.Streaming(
                endpoint = defaultTestEndpoint(),
                negotiatedVersion = 2,
                negotiatedFeatures = SessionConfig.DEFAULT_WANTED_FEATURES
            )
        )
        runCurrent()

        val lastSeen = store.get("dev-1")?.lastSeen
        assertEquals(1_700_000_000_000L, lastSeen)
        assertTrue(lastSeen != clock.monotonicMillis())
        coordinator.disconnect()
    }

    @Test
    fun `disconnect closes engine on IO dispatcher and ignores close exceptions`() = runTest {
        val store = InMemoryDeviceStore().apply { upsert(testDevice("dev-1")) }
        var closeThreadName: String? = null
        val throwingEngine = object : SessionEngineHandle by FakeSessionEngineHandle() {
            override fun close() {
                closeThreadName = Thread.currentThread().name
                throw java.io.IOException("socket already closed")
            }
        }
        val coordinator = ConnectionCoordinator(
            deviceStore = store,
            engineFactory = { _, _ -> throwingEngine },
            scope = this
        )

        coordinator.connectDevice("dev-1")
        runCurrent()
        coordinator.disconnect()

        assertEquals(CoordinatorState.Idle, coordinator.state.value)
        assertNull(coordinator.activeEngine)
        assertTrue(
            "Expected close() on IO dispatcher, got $closeThreadName",
            closeThreadName?.contains("DefaultDispatcher-worker") == true
        )
    }
}
