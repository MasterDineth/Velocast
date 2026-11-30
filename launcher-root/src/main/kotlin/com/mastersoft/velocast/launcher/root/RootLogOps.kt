package com.mastersoft.velocast.launcher.root

import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SecretRedactor
import com.mastersoft.velocast.server.HostServerLaunchConfig
import com.mastersoft.velocast.server.LaunchedServerEndpoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Root-privileged log reading and clearing helpers under `/data/adb/velocast`. */
object RootLogOps {
    private const val DEFAULT_LOG_TAIL_LINES = 80

    suspend fun readRecentLogs(
        shell: PersistentRootShell,
        maxLines: Int = DEFAULT_LOG_TAIL_LINES
    ): String {
        if (!shell.isRootGranted()) return ""
        val res = shell.exec(listOf(RootMaintenanceCommandBuilder.buildReadLogsCommand(maxLines)))
        return if (res.isSuccess) SecretRedactor.redact(res.combinedOutput) else ""
    }

    suspend fun clearLogs(shell: PersistentRootShell): Result<Unit> {
        if (!shell.isRootGranted()) {
            return Result.failure(RootLauncherException("Root access not granted"))
        }
        val res = shell.exec(listOf(RootMaintenanceCommandBuilder.buildClearLogsCommand()))
        return if (res.isSuccess) {
            Result.success(Unit)
        } else {
            Result.failure(RootLauncherException("Failed to clear logs: ${res.combinedOutput}"))
        }
    }
}

internal suspend fun cancelSupervisionJob(lock: Any, job: Job?, clearRef: () -> Unit) {
    val existing = synchronized(lock) {
        job.also { clearRef() }
    }
    existing?.cancelAndJoin()
}

internal suspend fun launchVerifiedServer(
    shell: PersistentRootShell,
    targetProvider: () -> RootLaunchTarget?,
    statusQuery: RootServerStatusQuery,
    clock: () -> Long,
    sleepFn: suspend (Long) -> Unit,
    startReadyTimeoutMs: Long,
    startReadyPollMs: Long,
    config: HostServerLaunchConfig,
    pairingSecretProvider: () -> ByteArray
): LaunchedServerEndpoint {
    val target = requireRootAndTarget(shell, targetProvider)
    stopVerifiedProcess(shell, sleepFn, expectedPort = null)
    val secretHex = readValidatedSecretHex(pairingSecretProvider)
    val startCmd = RootServerCommandBuilder.buildStartScript(target, config, secretHex)
    val launchRes = shell.exec(listOf(startCmd))
    if (!launchRes.isSuccess) {
        throw RootLauncherException(
            "Failed to launch root server: ${launchRes.combinedOutput}"
        )
    }
    val launchedPid = parseStartedPid(launchRes.stdout)
    val readyStatus = awaitReadyStatus(
        port = config.port,
        statusQuery = statusQuery,
        clock = clock,
        sleepFn = sleepFn,
        timeoutMs = startReadyTimeoutMs,
        pollMs = startReadyPollMs
    ) ?: throw RootLauncherException(
        "Root server did not become ready on port ${config.port} within " +
            "${startReadyTimeoutMs}ms"
    )
    return LaunchedServerEndpoint(
        bindAddress = config.bindAddress,
        port = readyStatus.port ?: config.port,
        pid = readyStatus.pid ?: launchedPid,
        uid = 0,
        launchMethod = RootPaths.LAUNCH_METHOD_ROOT
    )
}

internal fun launchSupervisionLoop(
    supervisor: RootSupervisor,
    scope: CoroutineScope,
    initialEndpoint: LaunchedServerEndpoint,
    statusQuery: RootServerStatusQuery,
    lifecycleMutex: Mutex,
    restartAction: suspend () -> LaunchedServerEndpoint
): Job = supervisor.launchSupervision(
    scope = scope,
    initialEndpoint = initialEndpoint,
    isAlive = { endpoint -> statusQuery.queryStatus(endpoint.port).isRunning },
    restartAction = { lifecycleMutex.withLock { restartAction() } }
)

private suspend fun requireRootAndTarget(
    shell: PersistentRootShell,
    targetProvider: () -> RootLaunchTarget?
): RootLaunchTarget {
    if (!shell.isRootGranted()) {
        throw RootLauncherException("Root permission denied")
    }
    return targetProvider()
        ?: throw RootLauncherException("Could not resolve VeloCast server APK or jar path")
}

internal fun readValidatedSecretHex(pairingSecretProvider: () -> ByteArray): String {
    val secretBytes = pairingSecretProvider()
    return try {
        if (secretBytes.size != ProtocolV2.SECRET_SIZE) {
            throw RootLauncherException(
                "PAIRING_SECRET must be ${ProtocolV2.SECRET_SIZE} bytes"
            )
        }
        RootServerCommandBuilder.toLowerHex(secretBytes)
    } finally {
        secretBytes.fill(0)
    }
}

private suspend fun awaitReadyStatus(
    port: Int,
    statusQuery: RootServerStatusQuery,
    clock: () -> Long,
    sleepFn: suspend (Long) -> Unit,
    timeoutMs: Long,
    pollMs: Long
): RootServerStatus? {
    val startedAt = clock()
    var result: RootServerStatus? = null
    var keepPolling = true
    while (keepPolling) {
        val status = statusQuery.queryStatus(port)
        if (status.isRunning) {
            result = status
            keepPolling = false
        } else {
            val elapsed = (clock() - startedAt).coerceAtLeast(0L)
            if (elapsed >= timeoutMs) {
                keepPolling = false
            } else {
                sleepFn(minOf(pollMs, timeoutMs - elapsed))
            }
        }
    }
    return result
}

internal suspend fun stopVerifiedProcess(
    shell: PersistentRootShell,
    sleepFn: suspend (Long) -> Unit,
    expectedPort: Int?
) {
    if (!shell.isRootGranted()) return
    val pidRes = shell.exec(listOf(RootServerCommandBuilder.buildReadPidCommand()))
    val pid = pidRes.stdout
        .firstOrNull { it.isNotBlank() }
        ?.trim()
        ?.toIntOrNull()
    if (pid != null && pid > 1) {
        val expected = ExpectedServerArgv(
            mainClass = RootPaths.MAIN_CLASS,
            stateDir = RootPaths.STATE_DIR,
            port = expectedPort
        )
        if (isVerifiedServerPid(shell, pid, expected)) {
            shell.exec(listOf(RootServerCommandBuilder.buildKillVerifiedPidCommand(pid, "TERM")))
            sleepFn(RootLauncher.STOP_GRACE_MS)
            if (isVerifiedServerPid(shell, pid, expected)) {
                shell.exec(
                    listOf(RootServerCommandBuilder.buildKillVerifiedPidCommand(pid, "KILL"))
                )
            }
        }
    }
    shell.exec(listOf(RootServerCommandBuilder.buildClearPidAndLockCommand()))
}

private suspend fun isVerifiedServerPid(
    shell: PersistentRootShell,
    pid: Int,
    expected: ExpectedServerArgv
): Boolean {
    val cmdlineRes = shell.exec(listOf(RootServerCommandBuilder.buildReadProcCmdlineCommand(pid)))
    if (!cmdlineRes.isSuccess) return false
    return ProcessMatcher.verifyPidLinesBeforeKill(pid, cmdlineRes.stdout, expected)
}

private fun parseStartedPid(lines: List<String>): Int? = lines
    .firstOrNull { it.startsWith("STARTED:") }
    ?.removePrefix("STARTED:")
    ?.trim()
    ?.toIntOrNull()
    ?.takeIf { it > 0 }
