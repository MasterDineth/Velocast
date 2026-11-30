package com.mastersoft.velocast.launcher.root

import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.server.HostServerLaunchConfig
import com.mastersoft.velocast.server.LaunchedServerEndpoint
import com.mastersoft.velocast.server.ServerLauncher
import java.io.Closeable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * UI capability and warning flags exposed by [RootLauncher] so `:app-host` can always label the
 * root launcher as **Optional** and **Advanced** and present a security warning (`SEC-04`).
 */
data class RootLauncherMetadata(
    val isOptional: Boolean = true,
    val isAdvanced: Boolean = true,
    val requiresSecurityWarning: Boolean = true
)

/** Typed exception raised when [RootLauncher] cannot start or manage the root server. */
class RootLauncherException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/**
 * Optional, supervised [ServerLauncher] using a persistent root shell (`libsu`), `flock`
 * single-instance locking under `/data/adb/velocast` (`0700`/`0600`), exact `/proc/<pid>/cmdline`
 * argv verification before killing, stdin-only `PAIRING_SECRET` delivery, and status queries over
 * the shared local status channel without `/proc` scans or `su` polling (`FUN-10`, `SEC-06`,
 * `SEC-07`, `PERF-06`).
 */
class RootLauncher(
    private val shell: PersistentRootShell = LibsuPersistentRootShell(),
    private val targetProvider: () -> RootLaunchTarget?,
    private val statusQuery: RootServerStatusQuery = LocalSocketRootServerStatusQuery(),
    private val supervisionPolicy: RootSupervisionPolicy = RootSupervisionPolicy(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleepFn: suspend (Long) -> Unit = { ms -> delay(ms) },
    private val supervisorScope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val ownsSupervisorScope: Boolean = true,
    private val startReadyTimeoutMs: Long = DEFAULT_START_READY_TIMEOUT_MS,
    private val startReadyPollMs: Long = DEFAULT_START_READY_POLL_MS
) : ServerLauncher,
    Closeable {

    val uiMetadata: RootLauncherMetadata = RootLauncherMetadata()

    private val lifecycleMutex = Mutex()
    private val jobLock = Any()
    private val supervisor = RootSupervisor(
        policy = supervisionPolicy,
        clock = clock,
        sleepFn = sleepFn
    )

    val supervisorState: StateFlow<RootSupervisorState> = supervisor.state

    val bootScripts: RootBootScriptManager = RootBootScriptManager(shell, lifecycleMutex)

    private val _activeEndpoint = MutableStateFlow<LaunchedServerEndpoint?>(null)
    val activeEndpoint: StateFlow<LaunchedServerEndpoint?> = _activeEndpoint.asStateFlow()

    @Volatile
    private var lastPort: Int = ProtocolV2.DEFAULT_PORT

    @Volatile
    private var supervisionEnabled: Boolean = true

    private var supervisorJob: Job? = null

    suspend fun isRootAvailable(): Boolean = shell.isRootGranted()

    override suspend fun start(
        config: HostServerLaunchConfig,
        pairingSecretProvider: () -> ByteArray
    ): LaunchedServerEndpoint {
        cancelSupervisionJob(jobLock, supervisorJob) { supervisorJob = null }
        return lifecycleMutex.withLock {
            supervisor.reset()
            supervisor.markStarting(attempt = 1)
            try {
                val endpoint = launchVerifiedServer(
                    shell = shell,
                    targetProvider = targetProvider,
                    statusQuery = statusQuery,
                    clock = clock,
                    sleepFn = sleepFn,
                    startReadyTimeoutMs = startReadyTimeoutMs,
                    startReadyPollMs = startReadyPollMs,
                    config = config,
                    pairingSecretProvider = pairingSecretProvider
                )
                _activeEndpoint.value = endpoint
                lastPort = endpoint.port
                if (supervisionEnabled) {
                    val job = launchSupervisionLoop(
                        supervisor = supervisor,
                        scope = supervisorScope,
                        initialEndpoint = endpoint,
                        statusQuery = statusQuery,
                        lifecycleMutex = lifecycleMutex,
                        restartAction = {
                            val restarted = launchVerifiedServer(
                                shell = shell,
                                targetProvider = targetProvider,
                                statusQuery = statusQuery,
                                clock = clock,
                                sleepFn = sleepFn,
                                startReadyTimeoutMs = startReadyTimeoutMs,
                                startReadyPollMs = startReadyPollMs,
                                config = config,
                                pairingSecretProvider = pairingSecretProvider
                            )
                            _activeEndpoint.value = restarted
                            lastPort = restarted.port
                            restarted
                        }
                    )
                    synchronized(jobLock) { supervisorJob = job }
                } else {
                    supervisor.markRunning(endpoint)
                }
                endpoint
            } catch (e: RootLauncherException) {
                supervisor.markFailed(e.message ?: "Root server start failed")
                throw e
            }
        }
    }

    override suspend fun stop() {
        cancelSupervisionJob(jobLock, supervisorJob) { supervisorJob = null }
        lifecycleMutex.withLock {
            stopVerifiedProcess(shell, sleepFn, expectedPort = null)
            _activeEndpoint.value = null
            supervisor.reset()
        }
    }

    override suspend fun isRunning(): Boolean = isRunning(lastPort)

    /** Queries the running server via the shared local status channel without spawning `su`. */
    suspend fun isRunning(port: Int): Boolean {
        lastPort = port
        return statusQuery.queryStatus(port).isRunning
    }

    /** Disables or enables automatic crash supervision for tests or controlled shutdown. */
    fun setSupervisionEnabled(enabled: Boolean) {
        supervisionEnabled = enabled
        if (!enabled) {
            synchronized(jobLock) {
                supervisorJob?.cancel()
                supervisorJob = null
            }
        }
    }

    override fun close() {
        synchronized(jobLock) {
            supervisorJob?.cancel()
            supervisorJob = null
        }
        if (ownsSupervisorScope) {
            supervisorScope.cancel()
        }
        shell.close()
    }

    suspend fun readRecentLogs(maxLines: Int = DEFAULT_LOG_TAIL_LINES): String =
        lifecycleMutex.withLock {
            RootLogOps.readRecentLogs(shell, maxLines)
        }

    suspend fun clearLogs(): Result<Unit> = lifecycleMutex.withLock {
        RootLogOps.clearLogs(shell)
    }

    companion object {
        const val DEFAULT_START_READY_TIMEOUT_MS = 5_000L
        const val DEFAULT_START_READY_POLL_MS = 200L
        internal const val STOP_GRACE_MS = 200L
        private const val DEFAULT_LOG_TAIL_LINES = 80
    }
}
