package com.mastersoft.velocast.launcher.shizuku

import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.VeloCastDiscoveryRecord
import com.mastersoft.velocast.server.HostServerLaunchConfig
import com.mastersoft.velocast.server.LaunchedServerEndpoint
import com.mastersoft.velocast.server.ServerLauncher
import java.io.Closeable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Typed exception raised when [ShizukuLauncher] cannot start or bind the server. */
class ShizukuLauncherException(val state: ShizukuState, message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/** Outcome status of waiting for Shizuku after boot and launching the server. */
enum class ShizukuBootStatus {
    STARTED,
    NOT_INSTALLED,
    PERMISSION_NEEDED,
    TIMED_OUT,
    START_FAILED
}

/** Structured result of post-boot Shizuku binder wait and server launch (`S09`). */
data class ShizukuBootOutcome(
    val status: ShizukuBootStatus,
    val endpoint: LaunchedServerEndpoint? = null,
    val attempts: Int,
    val elapsedMs: Long,
    val detail: String
)

/**
 * [ServerLauncher] implementation backed by Shizuku `UserService` ([ServerUserService]).
 *
 * Tracks [ShizukuState] (`NotInstalled`, `NotRunning`, `PermissionNeeded`, `Ready`), observes
 * binder received/dead and permission events, delivers `PAIRING_SECRET` exclusively through the
 * UserService binder, and advertises the running endpoint via [ServerAdvertiser].
 */
class ShizukuLauncher(
    private val facade: ShizukuFacade,
    private val hostPackageName: String,
    private val serviceClassName: String = ServerUserService::class.java.name,
    private val versionCode: Int = 1,
    private val debuggable: Boolean = false,
    private val requestCode: Int = DEFAULT_PERMISSION_REQUEST_CODE,
    private val bindTimeoutMs: Long = DEFAULT_BIND_TIMEOUT_MS,
    private val advertiser: ServerAdvertiser = NoOpServerAdvertiser,
    private val deviceIdProvider: () -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleepFn: suspend (Long) -> Unit = { ms -> delay(ms) }
) : ServerLauncher,
    Closeable {
    private val lifecycleMutex = Mutex()
    private val bindingLock = Any()

    private val _state = MutableStateFlow(computeShizukuState(facade))
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private val _activeEndpoint = MutableStateFlow<LaunchedServerEndpoint?>(null)
    val activeEndpoint: StateFlow<LaunchedServerEndpoint?> = _activeEndpoint.asStateFlow()

    val isAdvertising: StateFlow<Boolean>
        get() = advertiser.isAdvertising

    private var activeBinding: ActiveShizukuBinding? = null
    private var closed = false

    private val binderReceivedSubscription: AutoCloseable
    private val binderDeadSubscription: AutoCloseable
    private val permissionResultSubscription: AutoCloseable

    init {
        binderReceivedSubscription = facade.addBinderReceivedListenerSticky { refreshState() }
        binderDeadSubscription = facade.addBinderDeadListener {
            advertiser.stopAdvertising()
            synchronized(bindingLock) { activeBinding = null }
            _activeEndpoint.value = null
            refreshState()
        }
        permissionResultSubscription = facade.addRequestPermissionResultListener { code, granted ->
            if (code == requestCode) {
                if (!granted && facade.pingBinder() && !facade.isPreV11()) {
                    _state.value = ShizukuState.PermissionNeeded
                } else {
                    refreshState()
                }
            }
        }
        refreshState()
    }

    /** Re-evaluates [ShizukuState] from [ShizukuFacade] without throwing on binder absence. */
    fun refreshState(): ShizukuState {
        val next = computeShizukuState(facade)
        _state.value = next
        return next
    }

    /**
     * Requests Shizuku permission when [state] is [ShizukuState.PermissionNeeded].
     * Returns `true` if already [ShizukuState.Ready] or permission dialog was dispatched, `false`
     * when Shizuku is [ShizukuState.NotInstalled] or [ShizukuState.NotRunning].
     */
    fun requestPermission(): Boolean = when (refreshState()) {
        ShizukuState.Ready -> true

        ShizukuState.PermissionNeeded -> {
            facade.requestPermission(requestCode)
            true
        }

        ShizukuState.NotInstalled,
        ShizukuState.NotRunning -> false
    }

    override suspend fun start(
        config: HostServerLaunchConfig,
        pairingSecretProvider: () -> ByteArray
    ): LaunchedServerEndpoint = lifecycleMutex.withLock {
        val currentState = refreshState()
        if (currentState != ShizukuState.Ready) {
            throw ShizukuLauncherException(
                state = currentState,
                message = "Cannot start server via Shizuku while state is $currentState"
            )
        }
        val binding = ensureUserServiceBound()
        val endpoint = invokeStartOnBinding(
            binding = binding,
            config = config,
            pairingSecretProvider = pairingSecretProvider,
            onFailure = { clearAndUnbind(binding) },
            stateProvider = { refreshState() }
        )
        _activeEndpoint.value = endpoint
        advertiseEndpointIfConfigured(advertiser, deviceIdProvider(), endpoint.port)
        endpoint
    }

    override suspend fun stop() = lifecycleMutex.withLock {
        advertiser.stopAdvertising()
        val binding = synchronized(bindingLock) {
            activeBinding.also { activeBinding = null }
        }
        _activeEndpoint.value = null
        if (binding != null) {
            try {
                binding.service.stopServer()
            } catch (_: android.os.RemoteException) {
                // Binder may already be dead.
            } catch (_: IllegalStateException) {
                // Ignore already-stopped service.
            }
            binding.handle.unbind(remove = true)
        }
    }

    override suspend fun isRunning(): Boolean {
        val binding = synchronized(bindingLock) { activeBinding } ?: return false
        return try {
            binding.service.isServerRunning()
        } catch (_: android.os.RemoteException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
    }

    /** Queries `RUNNING`/`STOPPED` status line over the active [ServerUserServiceProxy] binder. */
    fun queryStatusLine(): String? {
        val binding = synchronized(bindingLock) { activeBinding } ?: return null
        return try {
            binding.service.queryStatusLine()
        } catch (_: android.os.RemoteException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
    }

    /**
     * Waits after boot for the Shizuku binder up to [timeoutMs] with capped exponential back-off,
     * starting the server as soon as [ShizukuState.Ready] is reached.
     */
    suspend fun waitForBinderAndStart(
        config: HostServerLaunchConfig = HostServerLaunchConfig(),
        pairingSecretProvider: () -> ByteArray,
        timeoutMs: Long = DEFAULT_BOOT_WAIT_TIMEOUT_MS,
        initialBackoffMs: Long = DEFAULT_BOOT_INITIAL_BACKOFF_MS,
        maxBackoffMs: Long = DEFAULT_BOOT_MAX_BACKOFF_MS
    ): ShizukuBootOutcome {
        require(timeoutMs > 0L) { "timeoutMs must be positive" }
        require(initialBackoffMs > 0L) { "initialBackoffMs must be positive" }
        require(maxBackoffMs >= initialBackoffMs) { "maxBackoffMs must be >= initialBackoffMs" }

        val startedAtMs = clock()
        var attempts = 0
        var backoffMs = initialBackoffMs
        var terminalOutcome: ShizukuBootOutcome? = null

        while (terminalOutcome == null) {
            attempts += 1
            val elapsedMs = (clock() - startedAtMs).coerceAtLeast(0L)
            terminalOutcome = evaluateBootWaitStep(
                currentState = refreshState(),
                attempts = attempts,
                elapsedMs = elapsedMs,
                timeoutMs = timeoutMs,
                onReady = {
                    executeBootStart(
                        attempts = attempts,
                        startedAtMs = startedAtMs,
                        clock = clock,
                        startAction = { start(config, pairingSecretProvider) }
                    )
                }
            )
            if (terminalOutcome == null) {
                sleepFn(minOf(backoffMs, timeoutMs - elapsedMs))
                backoffMs = (backoffMs * BACKOFF_MULTIPLIER).coerceAtMost(maxBackoffMs)
            }
        }
        return terminalOutcome
    }

    override fun close() {
        synchronized(bindingLock) {
            if (closed) return
            closed = true
            activeBinding?.handle?.unbind(remove = false)
            activeBinding = null
        }
        advertiser.close()
        _activeEndpoint.value = null
        binderReceivedSubscription.close()
        binderDeadSubscription.close()
        permissionResultSubscription.close()
    }

    private suspend fun ensureUserServiceBound(): ActiveShizukuBinding {
        synchronized(bindingLock) {
            val existing = activeBinding
            if (existing != null) return existing
        }
        val deferred = CompletableDeferred<ServerUserServiceProxy>()
        lateinit var handle: UserServiceBindingHandle
        handle = facade.bindUserService(
            packageName = hostPackageName,
            className = serviceClassName,
            tag = USER_SERVICE_TAG,
            processNameSuffix = USER_SERVICE_PROCESS_SUFFIX,
            versionCode = versionCode,
            debuggable = debuggable,
            daemon = true,
            listener = object : UserServiceConnectionListener {
                override fun onConnected(service: ServerUserServiceProxy) {
                    deferred.complete(service)
                }

                override fun onDisconnected() {
                    synchronized(bindingLock) {
                        if (activeBinding?.handle === handle) {
                            activeBinding = null
                            _activeEndpoint.value = null
                            advertiser.stopAdvertising()
                        }
                    }
                    if (!deferred.isCompleted) {
                        deferred.completeExceptionally(
                            IllegalStateException("Shizuku UserService disconnected before ready")
                        )
                    }
                }
            }
        )
        val service = awaitBoundUserService(
            deferred = deferred,
            handle = handle,
            bindTimeoutMs = bindTimeoutMs,
            stateProvider = { refreshState() }
        )
        val created = ActiveShizukuBinding(service = service, handle = handle)
        synchronized(bindingLock) {
            activeBinding = created
        }
        return created
    }

    private fun clearAndUnbind(binding: ActiveShizukuBinding) {
        synchronized(bindingLock) {
            if (activeBinding === binding) {
                activeBinding = null
            }
        }
        _activeEndpoint.value = null
        advertiser.stopAdvertising()
        binding.handle.unbind(remove = true)
    }

    companion object {
        const val DEFAULT_PERMISSION_REQUEST_CODE = 0x5643
        const val DEFAULT_BIND_TIMEOUT_MS = 10_000L
        const val DEFAULT_BOOT_WAIT_TIMEOUT_MS = 120_000L
        const val DEFAULT_BOOT_INITIAL_BACKOFF_MS = 1_000L
        const val DEFAULT_BOOT_MAX_BACKOFF_MS = 15_000L
        private const val BACKOFF_MULTIPLIER = 2L
        internal const val LAUNCH_METHOD_SHIZUKU = "shizuku"
        private const val USER_SERVICE_TAG = "velocast-server"
        private const val USER_SERVICE_PROCESS_SUFFIX = "velocast_server"
    }
}

private data class ActiveShizukuBinding(
    val service: ServerUserServiceProxy,
    val handle: UserServiceBindingHandle
)

private fun computeShizukuState(facade: ShizukuFacade): ShizukuState = if (facade.pingBinder()) {
    when {
        facade.isPreV11() -> ShizukuState.NotRunning
        facade.isPermissionGranted() -> ShizukuState.Ready
        else -> ShizukuState.PermissionNeeded
    }
} else if (facade.isInstalled()) {
    ShizukuState.NotRunning
} else {
    ShizukuState.NotInstalled
}

private suspend fun evaluateBootWaitStep(
    currentState: ShizukuState,
    attempts: Int,
    elapsedMs: Long,
    timeoutMs: Long,
    onReady: suspend () -> ShizukuBootOutcome
): ShizukuBootOutcome? = when (currentState) {
    ShizukuState.NotInstalled -> ShizukuBootOutcome(
        status = ShizukuBootStatus.NOT_INSTALLED,
        attempts = attempts,
        elapsedMs = elapsedMs,
        detail = "Shizuku is not installed; use ADB or install Shizuku."
    )

    ShizukuState.PermissionNeeded -> ShizukuBootOutcome(
        status = ShizukuBootStatus.PERMISSION_NEEDED,
        attempts = attempts,
        elapsedMs = elapsedMs,
        detail = "Shizuku is running, but VeloCast Host needs Shizuku permission."
    )

    ShizukuState.Ready -> onReady()

    ShizukuState.NotRunning -> if (elapsedMs >= timeoutMs) {
        ShizukuBootOutcome(
            status = ShizukuBootStatus.TIMED_OUT,
            attempts = attempts,
            elapsedMs = elapsedMs,
            detail = "Timed out after ${elapsedMs}ms waiting for Shizuku binder."
        )
    } else {
        null
    }
}

private suspend fun executeBootStart(
    attempts: Int,
    startedAtMs: Long,
    clock: () -> Long,
    startAction: suspend () -> LaunchedServerEndpoint
): ShizukuBootOutcome = try {
    val endpoint = startAction()
    val elapsedMs = (clock() - startedAtMs).coerceAtLeast(0L)
    ShizukuBootOutcome(
        status = ShizukuBootStatus.STARTED,
        endpoint = endpoint,
        attempts = attempts,
        elapsedMs = elapsedMs,
        detail = "Started server via Shizuku on port ${endpoint.port} " +
            "in ${elapsedMs}ms (attempts=$attempts)."
    )
} catch (e: ShizukuLauncherException) {
    val elapsedMs = (clock() - startedAtMs).coerceAtLeast(0L)
    ShizukuBootOutcome(
        status = ShizukuBootStatus.START_FAILED,
        attempts = attempts,
        elapsedMs = elapsedMs,
        detail = e.message ?: "Shizuku server launch failed"
    )
}

private suspend fun awaitBoundUserService(
    deferred: CompletableDeferred<ServerUserServiceProxy>,
    handle: UserServiceBindingHandle,
    bindTimeoutMs: Long,
    stateProvider: () -> ShizukuState
): ServerUserServiceProxy {
    val service = try {
        withTimeoutOrNull(bindTimeoutMs) { deferred.await() }
    } catch (e: IllegalStateException) {
        handle.unbind(remove = true)
        throw ShizukuLauncherException(
            state = stateProvider(),
            message = e.message ?: "Shizuku UserService failed while connecting",
            cause = e
        )
    }
    if (service == null) {
        handle.unbind(remove = true)
        throw ShizukuLauncherException(
            state = stateProvider(),
            message = "Timed out after ${bindTimeoutMs}ms binding Shizuku UserService"
        )
    }
    return service
}

private fun invokeStartOnBinding(
    binding: ActiveShizukuBinding,
    config: HostServerLaunchConfig,
    pairingSecretProvider: () -> ByteArray,
    onFailure: () -> Unit,
    stateProvider: () -> ShizukuState
): LaunchedServerEndpoint {
    val secret = pairingSecretProvider()
    val failure: ShizukuLauncherException
    try {
        if (secret.size != ProtocolV2.SECRET_SIZE) {
            throw ShizukuLauncherException(
                state = ShizukuState.Ready,
                message = "PAIRING_SECRET must be ${ProtocolV2.SECRET_SIZE} bytes"
            )
        }
        val boundPort = binding.service.startServer(
            bindAddress = config.bindAddress,
            port = config.port,
            pairingSecret = secret,
            logLevelOrdinal = config.logLevel.ordinal,
            bitrateModeOrdinal = config.bitrateMode.ordinal,
            sendBufferBytes = config.sendBufferBytes
        )
        val pid = runCatchingBinderInt { binding.service.getPid() }
        val uid = runCatchingBinderInt { binding.service.getUid() }
        return LaunchedServerEndpoint(
            bindAddress = config.bindAddress,
            port = boundPort,
            pid = pid,
            uid = uid,
            launchMethod = ShizukuLauncher.LAUNCH_METHOD_SHIZUKU
        )
    } catch (e: ShizukuLauncherException) {
        failure = e
    } catch (e: IllegalArgumentException) {
        failure = ShizukuLauncherException(
            state = stateProvider(),
            message = e.message ?: "Invalid Shizuku server arguments",
            cause = e
        )
    } catch (e: IllegalStateException) {
        failure = ShizukuLauncherException(
            state = stateProvider(),
            message = e.message ?: "Shizuku UserService failed to start server",
            cause = e
        )
    } catch (e: android.os.RemoteException) {
        failure = ShizukuLauncherException(
            state = stateProvider(),
            message = "Shizuku UserService binder error: ${e.message}",
            cause = e
        )
    } finally {
        secret.fill(0)
    }
    onFailure()
    throw failure
}

private inline fun runCatchingBinderInt(block: () -> Int): Int? = try {
    block()
} catch (_: android.os.RemoteException) {
    null
} catch (_: IllegalStateException) {
    null
}

private fun advertiseEndpointIfConfigured(
    advertiser: ServerAdvertiser,
    rawDeviceId: String?,
    port: Int
) {
    val deviceId = rawDeviceId?.trim()?.takeIf {
        it.isNotEmpty() && VeloCastDiscoveryRecord.isValidDeviceId(it)
    } ?: return
    advertiser.startAdvertising(
        port = port,
        record = VeloCastDiscoveryRecord(
            deviceId = deviceId,
            protocolVersion = ProtocolV2.VERSION,
            launchMethod = ShizukuLauncher.LAUNCH_METHOD_SHIZUKU
        )
    )
}
