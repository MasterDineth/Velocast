package com.mastersoft.velocast.host.ui.viewmodel

import android.content.Context
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.host.DaemonController
import com.mastersoft.velocast.host.HostPreferences
import com.mastersoft.velocast.host.HostSecretStore
import com.mastersoft.velocast.host.keepalive.KeepAliveService
import com.mastersoft.velocast.host.status.HostAppServices
import com.mastersoft.velocast.host.status.HostDeviceIdStore
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostStatus
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.LocalSocketServerStatusClient
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.host.status.ServerStatusClient
import com.mastersoft.velocast.launcher.shizuku.ShizukuGuidance
import com.mastersoft.velocast.launcher.shizuku.ShizukuLauncher
import com.mastersoft.velocast.launcher.shizuku.ShizukuLauncherException
import com.mastersoft.velocast.launcher.shizuku.ShizukuState
import com.mastersoft.velocast.protocol.KeyStore
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SecretRedactor
import com.mastersoft.velocast.server.HostServerLaunchConfig
import java.io.IOException
import java.security.GeneralSecurityException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Production [HostLauncherGateway] for ADB, Shizuku, and Root launch modes. */
class AndroidHostLauncherGateway(
    context: Context,
    private val repository: HostStatusRepository,
    private val shizukuLauncher: ShizukuLauncher,
    private val redactor: SecretRedactor = SecretRedactor()
) : HostLauncherGateway {
    private val appContext = context.applicationContext

    override suspend fun selectLaunchMethod(method: HostLaunchMethod, port: Int) {
        withContext(Dispatchers.IO) {
            repository.updateConfig(port, method)
            repository.refresh(port)
        }
    }

    override suspend fun performShizukuAction(port: Int): ShizukuActionOutcome {
        val status = repository.status.value
        val runningViaShizuku = (status.serverState as? ServerProcessState.Running)
            ?.method == HostLaunchMethod.SHIZUKU
        if (runningViaShizuku) {
            withContext(Dispatchers.IO) { shizukuLauncher.stop() }
            repository.refresh(port)
            return ShizukuActionOutcome.None
        }
        return when (shizukuLauncher.refreshState()) {
            ShizukuState.NotInstalled -> ShizukuActionOutcome.OpenUrl(ShizukuGuidance.DOWNLOAD_URL)

            ShizukuState.NotRunning -> shizukuNotRunningOutcome(appContext)

            ShizukuState.PermissionNeeded -> {
                shizukuLauncher.requestPermission()
                ShizukuActionOutcome.PermissionRequested
            }

            ShizukuState.Ready -> startShizukuAndRefresh(
                appContext = appContext,
                repository = repository,
                shizukuLauncher = shizukuLauncher,
                port = port,
                redactor = redactor
            )
        }
    }

    override suspend fun checkRootAccess(): Boolean = withContext(Dispatchers.IO) {
        DaemonController.checkRootAccess(appContext)
    }

    override suspend fun toggleRootServer(port: Int): Result<Unit> {
        val stopping = repository.status.value.serverState is ServerProcessState.Running
        val result = withContext(Dispatchers.IO) {
            if (!DaemonController.checkRootAccess(appContext)) {
                Result.failure(IllegalStateException("Root permission denied"))
            } else if (stopping) {
                DaemonController.stopDaemon(appContext)
            } else {
                DaemonController.startDaemon(appContext, port)
            }
        }
        if (result.isSuccess && !stopping) {
            repository.updateConfig(port, HostLaunchMethod.ROOT)
        }
        repository.refresh(port)
        return result
    }

    override suspend fun setRootAutoStart(enabled: Boolean, port: Int): Result<Unit> {
        val result = withContext(Dispatchers.IO) {
            if (!DaemonController.checkRootAccess(appContext)) {
                Result.failure(IllegalStateException("Root permission required"))
            } else {
                DaemonController.setAutoStartEnabled(appContext, enabled, port)
            }
        }
        if (result.isSuccess) {
            if (enabled) {
                repository.updateConfig(port, HostLaunchMethod.ROOT)
            }
            repository.updateRootSupervisorState(
                state = HostAppServices.rootLauncher(appContext).supervisorState.value,
                autoStartEnabled = enabled
            )
        }
        return result
    }
}

/** Production [HostTrustAndDiagnosticsGateway] for paired viewers, diagnostics, and reset. */
class AndroidHostTrustAndDiagnosticsGateway(
    context: Context,
    private val repository: HostStatusRepository,
    private val shizukuLauncher: ShizukuLauncher,
    private val prefs: HostPreferences,
    private val redactor: SecretRedactor = SecretRedactor(),
    private val serverStatusClient: ServerStatusClient = LocalSocketServerStatusClient(),
    private val secretStoreProvider: () -> KeyStore = {
        HostSecretStore(context.applicationContext)
    }
) : HostTrustAndDiagnosticsGateway {
    private val appContext = context.applicationContext
    private val deviceIdStore = HostDeviceIdStore(appContext)

    override fun hasPairedViewer(): Boolean = try {
        secretStoreProvider().hasSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: IOException) {
        false
    }

    override fun deviceId(): String = deviceIdStore.getOrCreateDeviceId()

    override suspend fun revokePairedViewer(): Result<Unit> = withContext(Dispatchers.IO) {
        val outcome = try {
            secretStoreProvider().deleteSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
            HostAppServices.pairingWindowController.closeWindow()
            prefs.accessRevoked = true
            prefs.pairedAtEpochMs = null
            prefs.pairedViewerName = null
            repository.recordPairingUpdated(
                hasPairedViewer = false,
                viewerName = null,
                pairedAtEpochMs = null
            )
            serverStatusClient.requestStop(repository.status.value.port)
            shizukuLauncher.stop()
            if (repository.status.value.method == HostLaunchMethod.ROOT) {
                DaemonController.stopDaemon(appContext)
            }
            Result.success(Unit)
        } catch (e: GeneralSecurityException) {
            Result.failure(e)
        } catch (e: IOException) {
            Result.failure(e)
        }
        repository.refresh()
        outcome
    }

    override suspend fun readRedactedDiagnostics(
        includeRootLogs: Boolean
    ): List<DiagnosticLogEntry> = withContext(Dispatchers.IO) {
        buildRedactedDiagnosticEntries(
            appContext = appContext,
            status = repository.status.value,
            includeRootLogs = includeRootLogs,
            redactor = redactor
        )
    }

    override suspend fun clearLogs(): Result<Unit> = withContext(Dispatchers.IO) {
        DaemonController.clearLogs(appContext)
    }

    override suspend fun resetAll(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            secretStoreProvider().clear()
            HostAppServices.pairingWindowController.closeWindow()
            prefs.clearAll()
            prefs.accessRevoked = true
            serverStatusClient.requestStop(repository.status.value.port)
            KeepAliveService.stop(appContext)
            shizukuLauncher.stop()
            if (DaemonController.checkRootAccess(appContext)) {
                DaemonController.stopDaemon(appContext)
                DaemonController.setAutoStartEnabled(appContext, false, ProtocolV2.DEFAULT_PORT)
            }
            repository.updateConfig(ProtocolV2.DEFAULT_PORT, HostLaunchMethod.ADB_WIFI)
            repository.refresh(ProtocolV2.DEFAULT_PORT)
            Result.success(Unit)
        } catch (e: GeneralSecurityException) {
            Result.failure(e)
        } catch (e: IOException) {
            Result.failure(e)
        } catch (e: IllegalStateException) {
            Result.failure(e)
        }
    }
}

private fun shizukuNotRunningOutcome(appContext: Context): ShizukuActionOutcome {
    val launchIntent = ShizukuGuidance.createLaunchShizukuIntent(appContext)
    return if (launchIntent != null) {
        ShizukuActionOutcome.LaunchIntent(launchIntent, ShizukuGuidance.SETUP_GUIDE_URL)
    } else {
        ShizukuActionOutcome.OpenUrl(ShizukuGuidance.SETUP_GUIDE_URL)
    }
}

private suspend fun startShizukuAndRefresh(
    appContext: Context,
    repository: HostStatusRepository,
    shizukuLauncher: ShizukuLauncher,
    port: Int,
    redactor: SecretRedactor
): ShizukuActionOutcome {
    val outcome = withContext(Dispatchers.IO) {
        var secret: ByteArray? = null
        try {
            secret = HostSecretStore(appContext).getSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
            if (secret == null) {
                ShizukuActionOutcome.MissingPairingSecret
            } else {
                shizukuLauncher.start(
                    config = HostServerLaunchConfig(port = port),
                    pairingSecretProvider = { secret.copyOf() }
                )
                repository.updateConfig(port, HostLaunchMethod.SHIZUKU)
                ShizukuActionOutcome.None
            }
        } catch (e: KeyStoreSecurityException) {
            ShizukuActionOutcome.Failed(redactor.redact(e.message ?: "Keystore error"))
        } catch (e: ShizukuLauncherException) {
            ShizukuActionOutcome.Failed(redactor.redact(e.message ?: "Shizuku start failed"))
        } finally {
            secret?.fill(0)
        }
    }
    repository.refresh(port)
    return outcome
}

private suspend fun buildRedactedDiagnosticEntries(
    appContext: Context,
    status: HostStatus,
    includeRootLogs: Boolean,
    redactor: SecretRedactor
): List<DiagnosticLogEntry> {
    val entries = ArrayList<DiagnosticLogEntry>()
    val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    val nowLabel = timeFormat.format(Date(status.updatedAtEpochMs.takeIf { it > 0L } ?: 0L))

    entries.add(
        DiagnosticLogEntry(
            id = "status_readiness",
            timestamp = nowLabel,
            level = if (status.readiness.name == "NEEDS_ATTENTION") {
                LogLevel.Warning
            } else {
                LogLevel.Info
            },
            message = redactor.redact(
                "Readiness=${status.readiness} method=${status.method} " +
                    "server=${status.serverState} shizuku=${status.shizukuState}"
            )
        )
    )
    status.bootStatus.attempts.forEachIndexed { idx, attempt ->
        entries.add(
            DiagnosticLogEntry(
                id = "boot_$idx",
                timestamp = timeFormat.format(Date(attempt.timestampEpochMs)),
                level = if (attempt.verifiedAdbWifiEnabled) LogLevel.Info else LogLevel.Warning,
                message = redactor.redact(
                    "Boot #${attempt.attemptNumber} ${attempt.trigger}: ${attempt.outcomeDetail}"
                )
            )
        )
    }
    val keepAliveSummary = HostAppServices.keepAliveMetricsRecorder.summarize()
    if (keepAliveSummary.sampleCount > 0) {
        entries.add(
            DiagnosticLogEntry(
                id = "keepalive_summary",
                timestamp = nowLabel,
                level = LogLevel.Info,
                message = redactor.redact(
                    "KeepAlive samples=${keepAliveSummary.sampleCount} " +
                        "peakTemp=${keepAliveSummary.peakBatteryTempTenthsC}dC " +
                        "maxThermal=${keepAliveSummary.maxThermalStatus}"
                )
            )
        )
    }
    if (includeRootLogs) {
        appendRootLogEntries(appContext, nowLabel, redactor, entries)
    }
    return entries
}

private suspend fun appendRootLogEntries(
    appContext: Context,
    timestampLabel: String,
    redactor: SecretRedactor,
    entries: MutableList<DiagnosticLogEntry>
) {
    DaemonController.readRecentLogs(appContext).lineSequence()
        .filter { it.isNotBlank() }
        .forEachIndexed { idx, line ->
            entries.add(
                DiagnosticLogEntry(
                    id = "root_$idx",
                    timestamp = timestampLabel,
                    level = LogLevel.Info,
                    message = redactor.redact(line)
                )
            )
        }
}
