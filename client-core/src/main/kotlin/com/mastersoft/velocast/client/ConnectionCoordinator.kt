package com.mastersoft.velocast.client

import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Readiness status of a saved old phone (RQ-12). */
enum class DeviceReadiness {
    READY,
    NEEDS_ATTENTION,
    OFFLINE
}

/** A paired [Device] paired with its evaluated [DeviceReadiness]. */
data class DeviceCandidate(val device: Device, val readiness: DeviceReadiness)

/** Entry point that requested a connection. */
enum class ConnectionLaunchSource {
    APP_LAUNCH,
    APP_SHORTCUT,
    QUICK_SETTINGS_TILE,
    NOTIFICATION_ACTION,
    USER_SELECTION
}

/** Evaluates [DeviceReadiness] for saved devices. */
fun interface DeviceReadinessProvider {
    fun readinessOf(device: Device): DeviceReadiness
}

/** Default readiness heuristic based on saved [Device] metadata. */
object DefaultDeviceReadinessProvider : DeviceReadinessProvider {
    override fun readinessOf(device: Device): DeviceReadiness = when {
        device.method == LaunchMethod.ADB_WIFI && device.lastAddress.isNullOrBlank() ->
            DeviceReadiness.OFFLINE

        device.method == LaunchMethod.SHIZUKU && device.lastAddress.isNullOrBlank() ->
            DeviceReadiness.OFFLINE

        device.method == LaunchMethod.ROOT && device.lastAddress.isNullOrBlank() ->
            DeviceReadiness.OFFLINE

        device.secretRef == null &&
            (device.method == LaunchMethod.SHIZUKU || device.method == LaunchMethod.ROOT) ->
            DeviceReadiness.NEEDS_ATTENTION

        else -> DeviceReadiness.READY
    }
}

/** Persists the last successfully connected device ID for auto-connect. */
interface LastUsedDeviceStore {
    fun getLastUsedDeviceId(): String?
    fun setLastUsedDeviceId(deviceId: String?)
}

class InMemoryLastUsedDeviceStore(initialId: String? = null) : LastUsedDeviceStore {
    @Volatile
    private var id: String? = initialId

    override fun getLastUsedDeviceId(): String? = id

    override fun setLastUsedDeviceId(deviceId: String?) {
        id = deviceId
    }
}

/** Creates a [SessionEngineHandle] bound to a specific [Device]. */
fun interface SessionEngineFactory {
    fun create(device: Device, reconnectConfig: ReconnectConfig): SessionEngineHandle
}

/** High-level connection coordinator state observed by viewer UI, tiles, and notifications. */
sealed interface CoordinatorState {
    data object Idle : CoordinatorState

    data object NoDevices : CoordinatorState

    data class ChoosingDevice(
        val candidates: List<DeviceCandidate>,
        val suggestedDeviceId: String?,
        val launchSource: ConnectionLaunchSource
    ) : CoordinatorState

    data class Active(
        val device: Device,
        val sessionState: SessionState,
        val launchSource: ConnectionLaunchSource,
        val reconnectElapsedMs: Long = 0L,
        val reconnectMaxDurationMs: Long = ReconnectConfig.DEFAULT_MAX_DURATION_MS
    ) : CoordinatorState
}

/**
 * Process-scoped coordinator owning the active [SessionEngineHandle] across Activity
 * configuration changes, handling auto-connect / multi-device chooser selection, and integrating
 * reconnect window tracking with clean user-initiated [disconnect].
 */
class ConnectionCoordinator(
    private val deviceStore: DeviceStore,
    private val engineFactory: SessionEngineFactory,
    private val scope: CoroutineScope,
    private val clock: SessionClock = SystemSessionClock,
    private val reconnectConfig: ReconnectConfig = ReconnectConfig(),
    private val readinessProvider: DeviceReadinessProvider = DefaultDeviceReadinessProvider,
    private val lastUsedDeviceStore: LastUsedDeviceStore = InMemoryLastUsedDeviceStore(),
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lifecycleMutex = Mutex()
    private val mutableState = MutableStateFlow<CoordinatorState>(CoordinatorState.Idle)
    val state: StateFlow<CoordinatorState> = mutableState.asStateFlow()

    @Volatile
    var activeEngine: SessionEngineHandle? = null
        private set

    @Volatile
    private var activeDeviceId: String? = null

    @Volatile
    private var userDisconnected: Boolean = false

    private var observerJob: Job? = null
    private val retrySignal = AtomicReference<CompletableDeferred<Unit>?>(null)

    /**
     * Connects automatically when a single device or single ready device (or last-used device when
     * [preferLastUsed] is true) can be chosen unambiguously; otherwise emits
     * [CoordinatorState.ChoosingDevice] or [CoordinatorState.NoDevices].
     *
     * If a session is already alive (including across Activity recreation), leaves it untouched.
     */
    fun autoConnect(
        launchSource: ConnectionLaunchSource = ConnectionLaunchSource.APP_LAUNCH,
        preferLastUsed: Boolean = false
    ) {
        if (CoordinatorDeviceSelector.isSessionAlive(activeEngine)) return
        val devices = deviceStore.list()
        if (devices.isEmpty()) {
            mutableState.value = CoordinatorState.NoDevices
        } else {
            val target = CoordinatorDeviceSelector.selectAutoConnectDevice(
                devices = devices,
                preferLastUsed = preferLastUsed,
                readinessProvider = readinessProvider,
                lastUsedDeviceId = lastUsedDeviceStore.getLastUsedDeviceId()
            )
            if (target != null) {
                startDevice(target, launchSource)
            } else {
                mutableState.value = CoordinatorDeviceSelector.buildChoosingState(
                    devices = devices,
                    readinessProvider = readinessProvider,
                    lastUsedDeviceId = lastUsedDeviceStore.getLastUsedDeviceId(),
                    launchSource = launchSource
                )
            }
        }
    }

    /** Connects explicitly to [deviceId] (e.g. from the device chooser or a dynamic shortcut). */
    fun connectDevice(
        deviceId: String,
        launchSource: ConnectionLaunchSource = ConnectionLaunchSource.USER_SELECTION
    ) {
        if (CoordinatorDeviceSelector.isSessionAlive(activeEngine) && activeDeviceId == deviceId) {
            return
        }
        val device = deviceStore.get(deviceId)
        if (device == null) {
            mutableState.value = if (deviceStore.list().isEmpty()) {
                CoordinatorState.NoDevices
            } else {
                CoordinatorState.Idle
            }
        } else {
            startDevice(device, launchSource)
        }
    }

    /** Triggers an immediate reconnect attempt when reconnecting. */
    fun retryNow() {
        retrySignal.getAndSet(null)?.complete(Unit)
        activeEngine?.retryNow()
    }

    /** Stops the active session and all reconnect attempts cleanly. */
    suspend fun disconnect() {
        lifecycleMutex.withLock {
            userDisconnected = true
            retrySignal.getAndSet(null)?.cancel()
            val prevObserver = observerJob
            observerJob = null
            prevObserver?.cancel()
            val engine = activeEngine
            activeEngine = null
            activeDeviceId = null
            engine?.disconnect()
            closeEngineQuietly(engine)
            prevObserver?.join()
            mutableState.value = CoordinatorState.Idle
        }
    }

    fun close() {
        userDisconnected = true
        retrySignal.getAndSet(null)?.cancel()
        observerJob?.cancel()
        observerJob = null
        activeEngine?.close()
        activeEngine = null
        activeDeviceId = null
        mutableState.value = CoordinatorState.Idle
    }

    private fun startDevice(device: Device, launchSource: ConnectionLaunchSource) {
        scope.launch {
            lifecycleMutex.withLock {
                stopPreviousEngineLocked()
                userDisconnected = false
                val engine = engineFactory.create(device, reconnectConfig)
                activeEngine = engine
                activeDeviceId = device.id
                mutableState.value = CoordinatorState.Active(
                    device = device,
                    sessionState = engine.state.value,
                    launchSource = launchSource,
                    reconnectElapsedMs = 0L,
                    reconnectMaxDurationMs = reconnectConfig.maxDurationMs
                )
                observerJob = scope.launch {
                    observeAndReconnect(device, engine, launchSource)
                }
                engine.connect()
            }
        }
    }

    private suspend fun stopPreviousEngineLocked() {
        retrySignal.getAndSet(null)?.cancel()
        val prevObserver = observerJob
        observerJob = null
        prevObserver?.cancel()
        val prevEngine = activeEngine
        activeEngine = null
        activeDeviceId = null
        prevEngine?.disconnect()
        closeEngineQuietly(prevEngine)
        prevObserver?.join()
    }

    private suspend fun closeEngineQuietly(engine: SessionEngineHandle?) {
        if (engine == null) return
        withContext(ioDispatcher) {
            try {
                engine.close()
            } catch (_: IOException) {
                // Best-effort close during teardown.
            } catch (_: RuntimeException) {
                // Best-effort close during teardown.
            }
        }
    }

    private suspend fun observeAndReconnect(
        device: Device,
        engine: SessionEngineHandle,
        launchSource: ConnectionLaunchSource
    ) {
        val tracker = CoordinatorReconnectTracker(clock, reconnectConfig)
        engine.state.collect { sessionState ->
            if (!userDisconnected && activeEngine === engine) {
                val retryStep = tracker.onSessionState(
                    device = device,
                    sessionState = sessionState,
                    launchSource = launchSource,
                    lastUsedDeviceStore = lastUsedDeviceStore,
                    deviceStore = deviceStore,
                    emitState = { mutableState.value = it }
                )
                if (retryStep != null) {
                    waitCoordinatorDelay(retryStep.delayMs)
                    if (!userDisconnected && activeEngine === engine) {
                        engine.connect()
                    }
                }
            }
        }
    }

    private suspend fun waitCoordinatorDelay(delayMs: Long) {
        val deferred = CompletableDeferred<Unit>()
        retrySignal.set(deferred)
        try {
            coroutineScope {
                val delayJob = launch {
                    delayFn(delayMs)
                    deferred.complete(Unit)
                }
                deferred.await()
                delayJob.cancel()
            }
        } finally {
            retrySignal.compareAndSet(deferred, null)
        }
    }
}

private object CoordinatorDeviceSelector {
    fun isSessionAlive(engine: SessionEngineHandle?): Boolean {
        val current = engine?.state?.value ?: return false
        return current !is SessionState.Idle && current !is SessionState.Failed
    }

    fun selectAutoConnectDevice(
        devices: List<Device>,
        preferLastUsed: Boolean,
        readinessProvider: DeviceReadinessProvider,
        lastUsedDeviceId: String?
    ): Device? {
        if (devices.size == 1) return devices.first()
        val candidates = devices.map { DeviceCandidate(it, readinessProvider.readinessOf(it)) }
        val ready = candidates.filter { it.readiness == DeviceReadiness.READY }
        val lastDevice = if (preferLastUsed && lastUsedDeviceId != null) {
            candidates.firstOrNull {
                it.device.id == lastUsedDeviceId && it.readiness != DeviceReadiness.OFFLINE
            }?.device
        } else {
            null
        }
        return lastDevice ?: if (ready.size == 1) ready.first().device else null
    }

    fun buildChoosingState(
        devices: List<Device>,
        readinessProvider: DeviceReadinessProvider,
        lastUsedDeviceId: String?,
        launchSource: ConnectionLaunchSource
    ): CoordinatorState.ChoosingDevice {
        val candidates = devices.map { DeviceCandidate(it, readinessProvider.readinessOf(it)) }
        val suggested = lastUsedDeviceId?.takeIf { id -> devices.any { it.id == id } }
            ?: devices.firstOrNull { it.lastSeen > 0L }?.id
        return CoordinatorState.ChoosingDevice(candidates, suggested, launchSource)
    }
}

private class CoordinatorReconnectTracker(
    private val clock: SessionClock,
    private val reconnectConfig: ReconnectConfig
) {
    private var windowStartMs: Long? = null
    private var attempt: Int = 0

    data class RetryStep(
        val delayMs: Long,
        val elapsed: Long,
        val reconnectingState: SessionState.Reconnecting
    )

    fun onSessionState(
        device: Device,
        sessionState: SessionState,
        launchSource: ConnectionLaunchSource,
        lastUsedDeviceStore: LastUsedDeviceStore,
        deviceStore: DeviceStore,
        emitState: (CoordinatorState) -> Unit
    ): RetryStep? {
        var pendingRetry: RetryStep? = null
        when (sessionState) {
            is SessionState.Streaming -> {
                reset()
                lastUsedDeviceStore.setLastUsedDeviceId(device.id)
                deviceStore.touchLastSeen(device.id, clock.wallClockMillis())
                emitActive(device, sessionState, launchSource, 0L, emitState)
            }

            is SessionState.Reconnecting -> {
                val elapsed = onReconnecting(sessionState.elapsedMs)
                emitActive(device, sessionState, launchSource, elapsed, emitState)
            }

            is SessionState.Failed -> {
                val step = nextRetryOnFailure(sessionState.error)
                if (step == null) {
                    emitActive(device, sessionState, launchSource, elapsedMs(), emitState)
                } else {
                    emitActive(
                        device,
                        step.reconnectingState,
                        launchSource,
                        step.elapsed,
                        emitState
                    )
                    pendingRetry = step
                }
            }

            is SessionState.Idle -> Unit

            else -> emitActive(device, sessionState, launchSource, elapsedMs(), emitState)
        }
        return pendingRetry
    }

    private fun emitActive(
        device: Device,
        sessionState: SessionState,
        launchSource: ConnectionLaunchSource,
        elapsedMs: Long,
        emitState: (CoordinatorState) -> Unit
    ) {
        emitState(
            CoordinatorState.Active(
                device = device,
                sessionState = sessionState,
                launchSource = launchSource,
                reconnectElapsedMs = elapsedMs,
                reconnectMaxDurationMs = reconnectConfig.maxDurationMs
            )
        )
    }

    private fun reset() {
        windowStartMs = null
        attempt = 0
    }

    private fun onReconnecting(engineElapsedMs: Long): Long {
        if (windowStartMs == null) {
            windowStartMs = clock.monotonicMillis() - engineElapsedMs
        }
        return elapsedMs()
    }

    private fun elapsedMs(): Long {
        val start = windowStartMs ?: return 0L
        return (clock.monotonicMillis() - start).coerceAtLeast(0L)
    }

    private fun nextRetryOnFailure(error: SessionError): RetryStep? {
        if (!error.isRetryable) return null
        val start = windowStartMs ?: clock.monotonicMillis().also { windowStartMs = it }
        val elapsed = (clock.monotonicMillis() - start).coerceAtLeast(0L)
        val nextAttempt = attempt + 1
        val delayMs = reconnectConfig.delayForAttempt(nextAttempt)
        val exhausted =
            elapsed >= reconnectConfig.maxDurationMs ||
                elapsed + delayMs > reconnectConfig.maxDurationMs
        return if (exhausted) {
            null
        } else {
            attempt = nextAttempt
            RetryStep(
                delayMs = delayMs,
                elapsed = elapsed,
                reconnectingState = SessionState.Reconnecting(
                    attempt = nextAttempt,
                    nextRetryDelayMs = delayMs,
                    elapsedMs = elapsed,
                    maxDurationMs = reconnectConfig.maxDurationMs,
                    lastError = error,
                    relaunchingServer = false
                )
            )
        }
    }
}
