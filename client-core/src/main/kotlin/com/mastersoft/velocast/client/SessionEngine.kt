package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.ProtocolException
import com.mastersoft.velocast.protocol.ProtocolV2
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Single-owner state machine driving discovery, server launch, mutual authentication, liveness
 * monitoring, pause/resume, and exponential-backoff reconnection.
 */
class SessionEngine(
    private val serverLauncher: ServerLauncher,
    private val transport: StreamTransport,
    private val parentScope: CoroutineScope,
    private val config: SessionConfig = SessionConfig(),
    private val clock: SessionClock = SystemSessionClock,
    private val surfaceController: SurfaceController = NoOpSurfaceController,
    private val frameConsumer: SessionFrameConsumer = NoOpSessionFrameConsumer,
    private val nonceGenerator: () -> ByteArray = defaultNonceGenerator,
    private val lifecycleHooks: SessionLifecycleHooks = NoOpSessionLifecycleHooks,
    private val unlockPinStore: UnlockPinStore? = null,
    private val unlockTimings: UnlockTimings = UnlockTimings(),
    private val onUnlockDiagnostics: (String) -> Unit = {}
) : SessionEngineHandle {
    private val lifecycleMutex = Mutex()
    private val pauseMutex = Mutex()
    private val stateHolder = SessionStateHolder()
    private val closed = AtomicBoolean(false)

    override val state: StateFlow<SessionState> = stateHolder.flow

    override val isSessionEncrypted: Boolean
        get() {
            val current = stateHolder.current as? SessionState.Streaming
            return transport.isSessionEncrypted &&
                current != null &&
                (current.negotiatedFeatures and Features.SECURE_CHANNEL) != 0
        }

    @Volatile
    private var sessionJob: Job? = null

    /** Starts connecting if currently [SessionState.Idle] or [SessionState.Failed]. */
    override fun connect() {
        val current = stateHolder.current
        val canStart =
            !closed.get() &&
                parentScope.isActive &&
                (current is SessionState.Idle || current is SessionState.Failed) &&
                sessionJob?.isActive != true
        if (!canStart) return

        if (current is SessionState.Failed) {
            stateHolder.set(SessionState.Idle)
        }
        stateHolder.clearPausedFlags()
        sessionJob = parentScope.launch {
            SessionRunner(
                sessionScope = this,
                stateHolder = stateHolder,
                serverLauncher = serverLauncher,
                transport = transport,
                config = config,
                clock = clock,
                frameConsumer = frameConsumer,
                nonceGenerator = nonceGenerator,
                lifecycleHooks = lifecycleHooks,
                unlockConfig = UnlockEngineConfig(
                    pinStore = unlockPinStore,
                    timings = unlockTimings,
                    onDiagnostics = onUnlockDiagnostics
                )
            ).run()
        }
    }

    /** Moves the session to [SessionState.Paused], notifies the server, and releases the surface. */
    override suspend fun pause() {
        pauseMutex.withLock {
            val streaming = stateHolder.current as? SessionState.Streaming ?: return
            lifecycleHooks.onBeforePause()
            surfaceController.releaseSurface()
            stateHolder.set(
                SessionState.Paused(
                    endpoint = streaming.endpoint,
                    negotiatedVersion = streaming.negotiatedVersion,
                    negotiatedFeatures = streaming.negotiatedFeatures,
                    deviceInfo = streaming.deviceInfo,
                    videoSize = streaming.videoSize,
                    surfaceReleased = true
                )
            )
            try {
                transport.writeControl(ControlCommand.Pause)
            } catch (_: IOException) {
                stateHolder.markPausedLinkLost()
                withContext(NonCancellable) { transport.close() }
            }
        }
    }

    /** Returns from [SessionState.Paused] to [SessionState.Streaming] or rediscovers if link died. */
    override suspend fun resume() {
        pauseMutex.withLock {
            val paused = stateHolder.current as? SessionState.Paused ?: return
            if (stateHolder.isPausedLinkLost) {
                stateHolder.triggerPausedResume()
                return
            }
            try {
                transport.writeControl(ControlCommand.Resume)
                transport.writeControl(ControlCommand.KeyframeRequest)
                val audioStatus = if ((paused.negotiatedFeatures and Features.AUDIO_OPUS) != 0) {
                    AudioPlaybackStatus.Waiting
                } else {
                    AudioPlaybackStatus.Disabled
                }
                stateHolder.set(
                    SessionState.Streaming(
                        endpoint = paused.endpoint,
                        negotiatedVersion = paused.negotiatedVersion,
                        negotiatedFeatures = paused.negotiatedFeatures,
                        deviceInfo = paused.deviceInfo,
                        videoSize = paused.videoSize,
                        unlockAttemptState = stateHolder.lastUnlockAttemptState,
                        audioStatus = audioStatus
                    )
                )
                lifecycleHooks.onAfterResume()
            } catch (_: IOException) {
                stateHolder.markPausedLinkLost()
                withContext(NonCancellable) { transport.close() }
                stateHolder.triggerPausedResume()
            }
        }
    }

    /** Sends an in-session control packet while [SessionState.Streaming]. */
    override suspend fun sendControl(command: ControlCommand) {
        if (stateHolder.current !is SessionState.Streaming) {
            throw IOException("Cannot send $command while state is ${stateHolder.current}")
        }
        transport.writeControl(command)
    }

    /** Requests display wake (`KEYCODE_WAKEUP`, never a `POWER` toggle) while streaming. */
    suspend fun wake() {
        sendControl(ControlCommand.Action(DeviceAction.WAKE))
    }

    /** Requests physical panel power off/on while keeping screen capture active. */
    suspend fun setDisplayPower(on: Boolean) {
        sendControl(
            ControlCommand.Action(
                if (on) DeviceAction.DISPLAY_POWER_ON else DeviceAction.DISPLAY_POWER_OFF
            )
        )
    }

    /** Updates the current streaming state's audio status and mute flag (`S18B`). */
    internal fun updateAudioState(status: AudioPlaybackStatus, muted: Boolean) {
        stateHolder.updateStreaming { current ->
            current.copy(audioStatus = status, isAudioMuted = muted)
        }
    }

    /** Skips the remaining backoff delay while [SessionState.Reconnecting]. */
    override fun retryNow() {
        stateHolder.triggerRetryNow()
    }

    /** Gracefully stops the active session, sends `BYE` if streaming, and returns to [SessionState.Idle]. */
    override suspend fun disconnect() {
        lifecycleMutex.withLock {
            val current = stateHolder.current
            if (current is SessionState.Streaming || current is SessionState.Paused) {
                lifecycleHooks.onBeforeDisconnect()
                try {
                    transport.writeControl(ControlCommand.Bye(null))
                } catch (_: IOException) {
                    // Best-effort BYE before closing.
                }
            }
            val active = sessionJob
            sessionJob = null
            stateHolder.cancelWaiters()
            active?.cancel()
            withContext(NonCancellable) {
                active?.join()
                transport.close()
                serverLauncher.stop()
            }
            lifecycleHooks.onSessionEnded()
            stateHolder.clearPausedFlags()
            stateHolder.set(SessionState.Idle)
        }
    }

    /** Transitions an active session into [SessionState.Failed] after an unrecoverable error. */
    suspend fun failWith(error: SessionError) {
        lifecycleMutex.withLock {
            val active = sessionJob
            sessionJob = null
            stateHolder.cancelWaiters()
            active?.cancel()
            withContext(NonCancellable) {
                active?.join()
                transport.close()
                serverLauncher.stop()
            }
            lifecycleHooks.onSessionEnded()
            stateHolder.clearPausedFlags()
            stateHolder.set(SessionState.Failed(error))
        }
    }

    /** Cancels all engine-owned coroutines immediately. */
    override fun close() {
        closed.set(true)
        stateHolder.cancelWaiters()
        sessionJob?.cancel()
        sessionJob = null
    }

    private companion object {
        val secureRandom = SecureRandom()
        val defaultNonceGenerator: () -> ByteArray = {
            ByteArray(ProtocolV2.NONCE_SIZE).also { secureRandom.nextBytes(it) }
        }
    }
}

internal class SessionStateHolder {
    private val mutableState = MutableStateFlow<SessionState>(SessionState.Idle)
    val flow: StateFlow<SessionState> = mutableState.asStateFlow()
    val current: SessionState get() = mutableState.value

    private val retrySignal = AtomicReference<CompletableDeferred<Unit>?>(null)
    private val pausedResumeSignal = AtomicReference<CompletableDeferred<Unit>?>(null)

    @Volatile
    var lastUnlockAttemptState: UnlockAttemptState = UnlockAttemptState.Idle

    @Volatile
    var isPausedLinkLost: Boolean = false
        private set

    @Volatile
    private var resumeRequested: Boolean = false

    fun set(newState: SessionState) {
        mutableState.value = newState
    }

    fun updateStreaming(transform: (SessionState.Streaming) -> SessionState.Streaming) {
        val value = mutableState.value
        if (value is SessionState.Streaming) {
            mutableState.value = transform(value)
        }
    }

    fun updatePaused(transform: (SessionState.Paused) -> SessionState.Paused) {
        val value = mutableState.value
        if (value is SessionState.Paused) {
            mutableState.value = transform(value)
        }
    }

    fun markPausedLinkLost() {
        isPausedLinkLost = true
    }

    fun clearPausedFlags() {
        isPausedLinkLost = false
        resumeRequested = false
    }

    fun triggerPausedResume() {
        resumeRequested = true
        pausedResumeSignal.getAndSet(null)?.complete(Unit)
    }

    fun triggerRetryNow() {
        retrySignal.getAndSet(null)?.complete(Unit)
    }

    fun cancelWaiters() {
        retrySignal.getAndSet(null)?.cancel()
        pausedResumeSignal.getAndSet(null)?.cancel()
    }

    suspend fun awaitResumeFromPause() {
        val deferred = CompletableDeferred<Unit>()
        pausedResumeSignal.set(deferred)
        try {
            if (!resumeRequested) {
                deferred.await()
            }
        } finally {
            pausedResumeSignal.compareAndSet(deferred, null)
        }
    }

    suspend fun waitBackoffDelay(delayMs: Long) {
        val deferred = CompletableDeferred<Unit>()
        retrySignal.set(deferred)
        try {
            withTimeoutOrNull(delayMs) { deferred.await() }
        } finally {
            retrySignal.compareAndSet(deferred, null)
        }
    }
}

private class ActiveSessionSetup(
    val endpoint: ServerEndpoint,
    val handshake: HandshakeResult,
    val connectionJob: Job
) {
    suspend fun closeConnection(transport: StreamTransport) {
        withContext(NonCancellable) {
            transport.close()
            connectionJob.cancel()
            connectionJob.join()
        }
    }
}

private data class UnlockEngineConfig(
    val pinStore: UnlockPinStore? = null,
    val timings: UnlockTimings = UnlockTimings(),
    val onDiagnostics: (String) -> Unit = {}
)

private class SessionRunner(
    private val sessionScope: CoroutineScope,
    private val stateHolder: SessionStateHolder,
    private val serverLauncher: ServerLauncher,
    private val transport: StreamTransport,
    private val config: SessionConfig,
    private val clock: SessionClock,
    private val frameConsumer: SessionFrameConsumer,
    private val nonceGenerator: () -> ByteArray,
    private val lifecycleHooks: SessionLifecycleHooks,
    private val unlockConfig: UnlockEngineConfig = UnlockEngineConfig()
) {
    private val directFallbackHelper = DirectFallbackHelper(serverLauncher, lifecycleHooks)

    suspend fun run() {
        stateHolder.lastUnlockAttemptState = UnlockAttemptState.Idle
        val unlockSequencer = UnlockSequencer(
            timings = unlockConfig.timings,
            onDiagnostics = unlockConfig.onDiagnostics
        )
        val unlockHelper = ActiveUnlockHelper(
            targetId = config.targetId,
            pinStore = unlockConfig.pinStore,
            sequencer = unlockSequencer,
            onDiagnostics = unlockConfig.onDiagnostics
        )
        var activeSetup = establishInitialSession()
        while (activeSetup != null) {
            stateHolder.clearPausedFlags()
            val negotiated = activeSetup.handshake.negotiatedFeatures
            val initialAudioStatus = if ((negotiated and Features.AUDIO_OPUS) != 0) {
                AudioPlaybackStatus.Waiting
            } else {
                AudioPlaybackStatus.Disabled
            }
            stateHolder.set(
                SessionState.Streaming(
                    endpoint = activeSetup.endpoint,
                    negotiatedVersion = activeSetup.handshake.negotiatedVersion,
                    negotiatedFeatures = negotiated,
                    unlockAttemptState = unlockHelper.currentState,
                    audioStatus = initialAudioStatus
                )
            )
            lifecycleHooks.onSessionNegotiated(negotiated)
            val endReason = ActiveSessionMonitor(
                stateHolder = stateHolder,
                transport = transport,
                config = config,
                clock = clock,
                frameConsumer = frameConsumer,
                unlockBinding = ActiveUnlockSessionBinding(
                    helper = unlockHelper,
                    transport = transport,
                    negotiatedFeatures = activeSetup.handshake.negotiatedFeatures,
                    stateHolder = stateHolder
                )
            ).run()
            activeSetup.closeConnection(transport)
            activeSetup = handleSessionEnd(activeSetup.endpoint, endReason)
        }
        lifecycleHooks.onSessionEnded()
    }

    private suspend fun establishInitialSession(): ActiveSessionSetup? {
        val endpoint = launchServer() ?: return null
        lifecycleHooks.onDataChannelSelected(endpoint.dataChannelMode, endpoint.dataChannelReason)
        stateHolder.set(SessionState.Handshaking(endpoint, attempt = 1))
        return when (val outcome = connectAndHandshake(endpoint)) {
            is HandshakeOutcome.Success -> outcome.setup

            is HandshakeOutcome.Fatal -> {
                stateHolder.set(SessionState.Failed(outcome.error))
                null
            }

            is HandshakeOutcome.Transient -> {
                val fallback = directFallbackHelper.tryConnectFallback(
                    failedEndpoint = endpoint,
                    cause = outcome.error,
                    attempt = 1,
                    stateHolder = stateHolder,
                    connectFn = ::connectAndHandshake
                )
                when (fallback) {
                    is FallbackConnectOutcome.Connected -> fallback.setup

                    is FallbackConnectOutcome.Fatal -> {
                        stateHolder.set(SessionState.Failed(fallback.error))
                        null
                    }

                    is FallbackConnectOutcome.Retry ->
                        reconnect(fallback.endpoint, fallback.error)
                }
            }
        }
    }

    private suspend fun handleSessionEnd(
        endpoint: ServerEndpoint,
        endReason: SessionEndReason
    ): ActiveSessionSetup? = when (endReason) {
        SessionEndReason.CleanBye -> {
            stateHolder.set(SessionState.Idle)
            null
        }

        is SessionEndReason.TerminalFailure -> {
            stateHolder.set(SessionState.Failed(endReason.error))
            null
        }

        is SessionEndReason.RecoverableLoss -> {
            lifecycleHooks.onConnectionLost()
            if (stateHolder.current is SessionState.Paused) {
                handlePausedLinkLoss()
            } else {
                reconnect(endpoint, endReason.error)
            }
        }
    }

    private suspend fun handlePausedLinkLoss(): ActiveSessionSetup? {
        stateHolder.markPausedLinkLost()
        stateHolder.awaitResumeFromPause()
        stateHolder.clearPausedFlags()
        return establishInitialSession()
    }

    private suspend fun reconnect(
        initialEndpoint: ServerEndpoint,
        initialError: SessionError
    ): ActiveSessionSetup? {
        val startMs = clock.monotonicMillis()
        var currentEndpoint = initialEndpoint
        var lastError = initialError
        var attempt = 1
        var connected: ActiveSessionSetup? = null
        var done = false

        while (!done) {
            val elapsedMs = clock.monotonicMillis() - startMs
            val delayMs = config.reconnect.delayForAttempt(attempt)
            val exhausted =
                elapsedMs >= config.reconnect.maxDurationMs ||
                    elapsedMs + delayMs > config.reconnect.maxDurationMs
            if (exhausted) {
                stateHolder.set(SessionState.Failed(lastError))
                done = true
            } else {
                stateHolder.set(
                    SessionState.Reconnecting(
                        attempt = attempt,
                        nextRetryDelayMs = delayMs,
                        elapsedMs = elapsedMs,
                        maxDurationMs = config.reconnect.maxDurationMs,
                        lastError = lastError,
                        relaunchingServer = false
                    )
                )
                stateHolder.waitBackoffDelay(delayMs)

                when (val result = attemptReconnectCycle(currentEndpoint, attempt)) {
                    is ReconnectOutcome.Connected -> {
                        connected = result.setup
                        done = true
                    }

                    is ReconnectOutcome.Fatal -> {
                        stateHolder.set(SessionState.Failed(result.error))
                        done = true
                    }

                    is ReconnectOutcome.Retry -> {
                        currentEndpoint = result.endpoint
                        lastError = result.error
                        attempt += 1
                    }
                }
            }
        }
        return connected
    }

    private suspend fun attemptReconnectCycle(
        cachedEndpoint: ServerEndpoint,
        attempt: Int
    ): ReconnectOutcome {
        stateHolder.set(SessionState.Handshaking(cachedEndpoint, attempt))
        return when (val firstTry = connectAndHandshake(cachedEndpoint)) {
            is HandshakeOutcome.Success -> ReconnectOutcome.Connected(firstTry.setup)
            is HandshakeOutcome.Fatal -> ReconnectOutcome.Fatal(firstTry.error)
            is HandshakeOutcome.Transient -> relaunchAndHandshake(cachedEndpoint, attempt)
        }
    }

    private suspend fun relaunchAndHandshake(
        fallbackEndpoint: ServerEndpoint,
        attempt: Int
    ): ReconnectOutcome = try {
        val newEndpoint = launchServerOrThrow()
        lifecycleHooks.onDataChannelSelected(
            newEndpoint.dataChannelMode,
            newEndpoint.dataChannelReason
        )
        stateHolder.set(SessionState.Handshaking(newEndpoint, attempt))
        when (val secondTry = connectAndHandshake(newEndpoint)) {
            is HandshakeOutcome.Success -> ReconnectOutcome.Connected(secondTry.setup)

            is HandshakeOutcome.Fatal -> ReconnectOutcome.Fatal(secondTry.error)

            is HandshakeOutcome.Transient -> {
                val fallback = directFallbackHelper.tryConnectFallback(
                    failedEndpoint = newEndpoint,
                    cause = secondTry.error,
                    attempt = attempt,
                    stateHolder = stateHolder,
                    connectFn = ::connectAndHandshake
                )
                when (fallback) {
                    is FallbackConnectOutcome.Connected -> ReconnectOutcome.Connected(
                        fallback.setup
                    )

                    is FallbackConnectOutcome.Fatal -> ReconnectOutcome.Fatal(fallback.error)

                    is FallbackConnectOutcome.Retry ->
                        ReconnectOutcome.Retry(fallback.endpoint, fallback.error)
                }
            }
        }
    } catch (e: SessionErrorException) {
        if (e.error.isRetryable) {
            ReconnectOutcome.Retry(fallbackEndpoint, e.error)
        } else {
            ReconnectOutcome.Fatal(e.error)
        }
    } catch (e: IOException) {
        ReconnectOutcome.Retry(
            fallbackEndpoint,
            SessionError.ServerStartFailed(e.message)
        )
    }

    private suspend fun launchServer(): ServerEndpoint? = try {
        launchServerOrThrow()
    } catch (e: SessionErrorException) {
        stateHolder.set(SessionState.Failed(e.error))
        null
    } catch (e: IOException) {
        stateHolder.set(SessionState.Failed(SessionError.ServerStartFailed(e.message)))
        null
    }

    private suspend fun launchServerOrThrow(): ServerEndpoint {
        stateHolder.set(SessionState.Discovering(config.targetId))
        return serverLauncher.start { phase ->
            val next = when (phase) {
                LaunchPhase.DISCOVERING -> SessionState.Discovering(config.targetId)
                LaunchPhase.CONNECTING -> SessionState.Connecting(config.targetId)
                LaunchPhase.STARTING_SERVER -> SessionState.StartingServer(config.targetId)
            }
            stateHolder.set(next)
        }
    }

    private suspend fun connectAndHandshake(endpoint: ServerEndpoint): HandshakeOutcome {
        val connectionJob = Job(sessionScope.coroutineContext[Job])
        val connectionScope = CoroutineScope(sessionScope.coroutineContext + connectionJob)
        return try {
            transport.connect(endpoint, config.socketReadTimeoutMs, connectionScope)
            val result = SessionHandshakeRunner.execute(
                transport = transport,
                endpoint = endpoint,
                config = config,
                nonceGenerator = nonceGenerator
            )
            HandshakeOutcome.Success(ActiveSessionSetup(endpoint, result, connectionJob))
        } catch (e: SessionErrorException) {
            cleanupFailedConnection(connectionJob)
            if (e.error.isRetryable) {
                HandshakeOutcome.Transient(e.error)
            } else {
                HandshakeOutcome.Fatal(e.error)
            }
        } catch (e: ProtocolException) {
            cleanupFailedConnection(connectionJob)
            HandshakeOutcome.Fatal(SessionError.fromErrorCode(e.code, e.message))
        } catch (e: IOException) {
            cleanupFailedConnection(connectionJob)
            HandshakeOutcome.Transient(SessionError.LinkLost(e.message))
        } catch (e: CancellationException) {
            cleanupFailedConnection(connectionJob)
            throw e
        }
    }

    private suspend fun cleanupFailedConnection(connectionJob: Job) {
        withContext(NonCancellable) {
            transport.close()
            connectionJob.cancel()
            connectionJob.join()
        }
    }

    private sealed interface ReconnectOutcome {
        data class Connected(val setup: ActiveSessionSetup) : ReconnectOutcome
        data class Fatal(val error: SessionError) : ReconnectOutcome
        data class Retry(val endpoint: ServerEndpoint, val error: SessionError) : ReconnectOutcome
    }
}

private sealed interface HandshakeOutcome {
    data class Success(val setup: ActiveSessionSetup) : HandshakeOutcome
    data class Fatal(val error: SessionError) : HandshakeOutcome
    data class Transient(val error: SessionError) : HandshakeOutcome
}

private sealed interface FallbackConnectOutcome {
    data class Connected(val setup: ActiveSessionSetup) : FallbackConnectOutcome
    data class Fatal(val error: SessionError) : FallbackConnectOutcome
    data class Retry(val endpoint: ServerEndpoint, val error: SessionError) : FallbackConnectOutcome
}

private sealed interface FallbackResult {
    data class Endpoint(val endpoint: ServerEndpoint) : FallbackResult
    data class Retry(val error: SessionError) : FallbackResult
    data class Fatal(val error: SessionError) : FallbackResult
    data object None : FallbackResult
}

private class DirectFallbackHelper(
    private val serverLauncher: ServerLauncher,
    private val lifecycleHooks: SessionLifecycleHooks
) {
    suspend fun tryConnectFallback(
        failedEndpoint: ServerEndpoint,
        cause: SessionError,
        attempt: Int,
        stateHolder: SessionStateHolder,
        connectFn: suspend (ServerEndpoint) -> HandshakeOutcome
    ): FallbackConnectOutcome = when (val fallback = tryFallback(failedEndpoint, cause)) {
        is FallbackResult.Endpoint -> {
            val tunnelEndpoint = fallback.endpoint
            lifecycleHooks.onDataChannelSelected(
                tunnelEndpoint.dataChannelMode,
                tunnelEndpoint.dataChannelReason
            )
            stateHolder.set(SessionState.Handshaking(tunnelEndpoint, attempt))
            when (val outcome = connectFn(tunnelEndpoint)) {
                is HandshakeOutcome.Success -> FallbackConnectOutcome.Connected(outcome.setup)

                is HandshakeOutcome.Fatal -> FallbackConnectOutcome.Fatal(outcome.error)

                is HandshakeOutcome.Transient ->
                    FallbackConnectOutcome.Retry(tunnelEndpoint, outcome.error)
            }
        }

        is FallbackResult.Fatal -> FallbackConnectOutcome.Fatal(fallback.error)

        is FallbackResult.Retry -> FallbackConnectOutcome.Retry(failedEndpoint, fallback.error)

        FallbackResult.None -> FallbackConnectOutcome.Retry(failedEndpoint, cause)
    }

    private suspend fun tryFallback(
        failedEndpoint: ServerEndpoint,
        cause: SessionError
    ): FallbackResult {
        if (failedEndpoint.dataChannelMode != DataChannelMode.DIRECT_TCP) {
            return FallbackResult.None
        }
        return try {
            val next = serverLauncher.fallbackAfterDirectConnectFailure(failedEndpoint, cause)
            if (next != null) FallbackResult.Endpoint(next) else FallbackResult.None
        } catch (e: SessionErrorException) {
            if (e.error.isRetryable) {
                FallbackResult.Retry(e.error)
            } else {
                FallbackResult.Fatal(e.error)
            }
        } catch (_: IOException) {
            FallbackResult.None
        }
    }
}
