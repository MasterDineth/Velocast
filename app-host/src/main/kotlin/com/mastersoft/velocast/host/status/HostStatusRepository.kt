package com.mastersoft.velocast.host.status

import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import com.mastersoft.velocast.host.HostPreferences
import com.mastersoft.velocast.host.HostSecretStore
import com.mastersoft.velocast.host.boot.AndroidUserUnlockProbe
import com.mastersoft.velocast.host.boot.BootRecoveryCoordinator
import com.mastersoft.velocast.host.boot.BootStatusStore
import com.mastersoft.velocast.host.boot.InMemoryBootStatusStore
import com.mastersoft.velocast.host.boot.PostUnlockKeepAliveStarter
import com.mastersoft.velocast.host.boot.SharedPreferencesBootStatusStore
import com.mastersoft.velocast.host.boot.ShizukuBootLauncherStarter
import com.mastersoft.velocast.host.checklist.AndroidGuideIntentFactory
import com.mastersoft.velocast.host.checklist.AndroidSettingsReader
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.FixResult
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.checklist.SettingsReader
import com.mastersoft.velocast.host.keepalive.KeepAliveMetricsRecorder
import com.mastersoft.velocast.host.keepalive.KeepAliveService
import com.mastersoft.velocast.host.notification.AndroidRegressionNotifier
import com.mastersoft.velocast.host.notification.RegressionNotifier
import com.mastersoft.velocast.host.pairing.AndroidPairingAuditLogger
import com.mastersoft.velocast.host.pairing.PairingCallHandler
import com.mastersoft.velocast.host.pairing.PairingHostHooks
import com.mastersoft.velocast.host.pairing.PairingWindowController
import com.mastersoft.velocast.launcher.root.LibsuPersistentRootShell
import com.mastersoft.velocast.launcher.root.LocalSocketRootServerStatusQuery
import com.mastersoft.velocast.launcher.root.RootLaunchTarget
import com.mastersoft.velocast.launcher.root.RootLauncher
import com.mastersoft.velocast.launcher.root.RootSupervisorState
import com.mastersoft.velocast.launcher.shizuku.AndroidNsdServiceAdvertiser
import com.mastersoft.velocast.launcher.shizuku.AndroidShizukuFacade
import com.mastersoft.velocast.launcher.shizuku.ShizukuLauncher
import com.mastersoft.velocast.launcher.shizuku.ShizukuState
import com.mastersoft.velocast.launcher.shizuku.nextAction
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Snapshot of the currently paired viewer read during [HostStatusRepository.refresh]. */
data class HostPairedViewerSnapshot(
    val hasPairedViewer: Boolean,
    val viewerName: String?,
    val pairedAtEpochMs: Long?
)

/**
 * Single source of truth for [HostStatus] inside `:app-host`.
 *
 * Exposes an immediately populated [StateFlow] from [HostStatusStore], evaluates the in-process
 * [ChecklistEngine], queries server state via [ServerStatusClient] (local socket / Binder without
 * spawning `su`), and triggers [RegressionNotifier] whenever a satisfied item regresses.
 */
class HostStatusRepository(
    val engine: ChecklistEngine,
    private val settingsReader: SettingsReader,
    private val serverStatusClient: ServerStatusClient,
    private val statusStore: HostStatusStore,
    private val regressionNotifier: RegressionNotifier,
    private val bootStatusStore: BootStatusStore = InMemoryBootStatusStore(),
    private val shizukuLauncher: ShizukuLauncher? = null,
    private val rootLauncher: RootLauncher? = null,
    private val pairedViewerProvider: (() -> HostPairedViewerSnapshot)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val refreshMutex = Mutex()
    private val _status = MutableStateFlow(
        (statusStore.load() ?: HostStatus()).copy(bootStatus = bootStatusStore.load())
    )
    val status: StateFlow<HostStatus> = _status.asStateFlow()

    suspend fun refresh(portOverride: Int? = null): HostStatus = refreshMutex.withLock {
        withContext(ioDispatcher) {
            val previous = _status.value
            val nowMs = clock()
            val targetPort = portOverride ?: previous.port
            val snapshot = engine.evaluateAll(nowMs)
            val newlyRegressed = snapshot.states
                .filter { (id, current) ->
                    previous.checklistStates[id] == ItemState.Done &&
                        current == ItemState.NeedsAction
                }
                .keys
            val retainedRegressed = previous.regressedItems.filterTo(LinkedHashSet()) { id ->
                snapshot.states[id] == ItemState.NeedsAction
            }
            val allRegressed = retainedRegressed + newlyRegressed

            val next = buildRefreshedStatus(
                previous = previous,
                snapshotStates = snapshot.states,
                allRegressed = allRegressed,
                targetPort = targetPort,
                nowMs = nowMs
            )

            _status.value = next
            statusStore.save(next)

            if (newlyRegressed.isNotEmpty()) {
                regressionNotifier.notifyRegressions(newlyRegressed, allRegressed)
            } else if (allRegressed.isEmpty() && previous.regressedItems.isNotEmpty()) {
                regressionNotifier.clearNotification()
            }

            next
        }
    }

    private suspend fun buildRefreshedStatus(
        previous: HostStatus,
        snapshotStates: Map<ChecklistItemId, ItemState>,
        allRegressed: Set<ChecklistItemId>,
        targetPort: Int,
        nowMs: Long
    ): HostStatus {
        val serverState = serverStatusClient.queryStatus(targetPort)
        val wifiState = settingsReader.readWifiState()
        val battery = settingsReader.readBatteryState()
        val resolvedMethod = if (serverState is ServerProcessState.Running &&
            serverState.method != HostLaunchMethod.NONE
        ) {
            serverState.method
        } else {
            previous.method
        }
        val shizukuState = shizukuLauncher?.refreshState() ?: previous.shizukuState
        val pairedSnapshot = pairedViewerProvider?.invoke()
        val lastSessionEpochMs = if (serverState is ServerProcessState.Running &&
            serverState.activeSession
        ) {
            nowMs
        } else {
            previous.lastSessionEpochMs
        }
        return previous.copy(
            readiness = engine.computeReadiness(snapshotStates),
            checklistStates = snapshotStates,
            regressedItems = allRegressed,
            address = wifiState.ipv4Address,
            port = targetPort,
            method = resolvedMethod,
            serverState = serverState,
            shizukuState = shizukuState,
            shizukuNextAction = shizukuState.nextAction(),
            isMdnsAdvertising = shizukuLauncher?.isAdvertising?.value ?: previous.isMdnsAdvertising,
            rootLauncherMetadata = rootLauncher?.uiMetadata ?: previous.rootLauncherMetadata,
            rootSupervisorState = rootLauncher?.supervisorState?.value
                ?: previous.rootSupervisorState,
            hasPairedViewer = pairedSnapshot?.hasPairedViewer ?: previous.hasPairedViewer,
            pairedViewerName = pairedSnapshot?.viewerName ?: previous.pairedViewerName
                .takeIf { pairedSnapshot == null },
            pairedAtEpochMs = pairedSnapshot?.pairedAtEpochMs ?: previous.pairedAtEpochMs
                .takeIf { pairedSnapshot == null },
            lastSessionEpochMs = lastSessionEpochMs,
            batteryPercent = battery?.levelPercent ?: previous.batteryPercent,
            isCharging = battery?.isCharging ?: false,
            bootStatus = bootStatusStore.load(),
            updatedAtEpochMs = nowMs
        )
    }

    suspend fun fixItem(id: ChecklistItemId): FixResult {
        val result = withContext(ioDispatcher) {
            engine.fixItem(id)
        }
        refresh()
        return result
    }

    fun recordSessionConnected(epochMs: Long = clock()) {
        val next = _status.value.copy(
            lastSessionEpochMs = epochMs,
            updatedAtEpochMs = epochMs
        )
        _status.value = next
        statusStore.save(next)
    }

    fun recordPairingUpdated(
        hasPairedViewer: Boolean,
        viewerName: String?,
        pairedAtEpochMs: Long?
    ) {
        val next = _status.value.copy(
            hasPairedViewer = hasPairedViewer,
            pairedViewerName = viewerName,
            pairedAtEpochMs = pairedAtEpochMs,
            updatedAtEpochMs = clock()
        )
        _status.value = next
        statusStore.save(next)
    }

    fun updateConfig(port: Int, method: HostLaunchMethod) {
        bootStatusStore.saveConfiguredLauncher(method, port)
        val next = _status.value.copy(
            port = port,
            method = method,
            bootStatus = bootStatusStore.load(),
            updatedAtEpochMs = clock()
        )
        _status.value = next
        statusStore.save(next)
    }

    fun updateShizukuState(
        state: ShizukuState,
        isAdvertising: Boolean = _status.value.isMdnsAdvertising
    ) {
        val next = _status.value.copy(
            shizukuState = state,
            shizukuNextAction = state.nextAction(),
            isMdnsAdvertising = isAdvertising,
            updatedAtEpochMs = clock()
        )
        _status.value = next
        statusStore.save(next)
    }

    fun updateRootSupervisorState(
        state: RootSupervisorState,
        autoStartEnabled: Boolean = _status.value.isRootAutoStartEnabled
    ) {
        val next = _status.value.copy(
            rootSupervisorState = state,
            isRootAutoStartEnabled = autoStartEnabled,
            updatedAtEpochMs = clock()
        )
        _status.value = next
        statusStore.save(next)
    }

    companion object {
        fun createDefault(
            context: Context,
            binderProvider: () -> IBinder? = { null },
            bootStatusStore: BootStatusStore =
                SharedPreferencesBootStatusStore.createDeviceProtected(context),
            shizukuLauncher: ShizukuLauncher? = null,
            rootLauncher: RootLauncher? = null
        ): HostStatusRepository {
            val appContext = context.applicationContext
            val settingsReader = AndroidSettingsReader(appContext)
            val guideFactory = AndroidGuideIntentFactory(appContext.packageName)
            val engine = ChecklistEngine(settingsReader, guideFactory)
            val shizukuStatusClient = if (shizukuLauncher != null) {
                ShizukuServerStatusClient(statusLineProvider = {
                    shizukuLauncher.queryStatusLine()
                })
            } else {
                BinderServerStatusClient(binderProvider)
            }
            val statusClient = CompositeServerStatusClient(
                primary = shizukuStatusClient,
                fallback = LocalSocketServerStatusClient()
            )
            val store = SharedPreferencesHostStatusStore(appContext)
            val notifier = AndroidRegressionNotifier(appContext) { itemId ->
                val item = engine.item(itemId)
                item.titleRes to item.reasonRes
            }
            return HostStatusRepository(
                engine = engine,
                settingsReader = settingsReader,
                serverStatusClient = statusClient,
                statusStore = store,
                regressionNotifier = notifier,
                bootStatusStore = bootStatusStore,
                shizukuLauncher = shizukuLauncher,
                rootLauncher = rootLauncher,
                pairedViewerProvider = { readPairedViewerSnapshot(appContext) }
            )
        }

        private fun readPairedViewerSnapshot(appContext: Context): HostPairedViewerSnapshot {
            val hasSecret = try {
                HostSecretStore(appContext).hasSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
            } catch (_: GeneralSecurityException) {
                false
            } catch (_: IOException) {
                false
            }
            val prefs = HostPreferences(appContext)
            return if (hasSecret) {
                HostPairedViewerSnapshot(
                    hasPairedViewer = true,
                    viewerName = prefs.pairedViewerName,
                    pairedAtEpochMs = prefs.pairedAtEpochMs
                )
            } else {
                HostPairedViewerSnapshot(
                    hasPairedViewer = false,
                    viewerName = null,
                    pairedAtEpochMs = null
                )
            }
        }
    }
}

/** Process-wide holder for `:app-host` services shared across activities, receivers, and workers. */
object HostAppServices {
    private const val TAG = "HostAppServices"
    private val lock = Any()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var repository: HostStatusRepository? = null

    @Volatile
    private var bootStore: BootStatusStore? = null

    @Volatile
    private var coordinator: BootRecoveryCoordinator? = null

    @Volatile
    private var shizuku: ShizukuLauncher? = null

    @Volatile
    private var root: RootLauncher? = null

    val pairingWindowController: PairingWindowController = PairingWindowController()

    val keepAliveMetricsRecorder: KeepAliveMetricsRecorder = KeepAliveMetricsRecorder()

    fun bootStatusStore(context: Context): BootStatusStore = bootStore ?: synchronized(lock) {
        bootStore ?: SharedPreferencesBootStatusStore.createDeviceProtected(context)
            .also { bootStore = it }
    }

    fun shizukuLauncher(context: Context): ShizukuLauncher = shizuku ?: synchronized(lock) {
        shizuku ?: createShizukuLauncher(context.applicationContext).also { shizuku = it }
    }

    fun rootLauncher(context: Context): RootLauncher = root ?: synchronized(lock) {
        root ?: createRootLauncher(context.applicationContext).also { root = it }
    }

    fun statusRepository(context: Context): HostStatusRepository =
        HostTestOverrides.statusRepository
            ?: repository
            ?: synchronized(lock) {
                HostTestOverrides.statusRepository
                    ?: repository
                    ?: HostStatusRepository.createDefault(
                        context = context,
                        bootStatusStore = bootStatusStore(context),
                        shizukuLauncher = shizukuLauncher(context),
                        rootLauncher = rootLauncher(context)
                    ).also { repository = it }
            }

    fun bootCoordinator(context: Context): BootRecoveryCoordinator =
        coordinator ?: synchronized(lock) {
            coordinator ?: createBootCoordinator(context.applicationContext)
                .also { coordinator = it }
        }

    fun pairingCallHandler(context: Context): PairingCallHandler {
        val appContext = context.applicationContext
        return PairingCallHandler(
            secretStore = HostSecretStore(appContext),
            pairingWindow = pairingWindowController,
            userUnlockProbe = AndroidUserUnlockProbe(appContext),
            auditLogger = AndroidPairingAuditLogger(),
            hooks = PairingHostHooks(
                onPairingStored = { viewerName, pairedAtEpochMs ->
                    val prefs = HostPreferences(appContext)
                    prefs.accessRevoked = false
                    prefs.pairedViewerName = viewerName
                    prefs.pairedAtEpochMs = pairedAtEpochMs
                    val repo = statusRepository(appContext)
                    repo.recordPairingUpdated(
                        hasPairedViewer = true,
                        viewerName = viewerName,
                        pairedAtEpochMs = pairedAtEpochMs
                    )
                    backgroundScope.launch { repo.refresh() }
                },
                onSessionRecorded = { epochMs ->
                    statusRepository(appContext).recordSessionConnected(epochMs)
                },
                isAccessRevoked = {
                    try {
                        HostPreferences(appContext).accessRevoked
                    } catch (_: IllegalStateException) {
                        false
                    }
                }
            )
        )
    }

    private fun createShizukuLauncher(appContext: Context): ShizukuLauncher {
        val versionCode = resolveAppVersionCode(appContext)
        val deviceIdStore = HostDeviceIdStore(appContext)
        return ShizukuLauncher(
            facade = AndroidShizukuFacade(appContext),
            hostPackageName = appContext.packageName,
            versionCode = versionCode,
            advertiser = AndroidNsdServiceAdvertiser(appContext),
            deviceIdProvider = { deviceIdStore.getOrCreateDeviceId() }
        )
    }

    private fun resolveAppVersionCode(appContext: Context): Int = try {
        @Suppress("DEPRECATION")
        appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            .longVersionCode
            .toInt()
    } catch (_: PackageManager.NameNotFoundException) {
        1
    }

    private fun createRootLauncher(appContext: Context): RootLauncher = RootLauncher(
        shell = LibsuPersistentRootShell(),
        targetProvider = {
            appContext.applicationInfo.sourceDir
                ?.takeIf { it.isNotBlank() }
                ?.let { RootLaunchTarget.InstalledApk(it) }
        },
        statusQuery = LocalSocketRootServerStatusQuery()
    )

    private fun createBootCoordinator(appContext: Context): BootRecoveryCoordinator {
        val settingsReader = AndroidSettingsReader(appContext)
        val launcher = shizukuLauncher(appContext)
        val rootLauncherInstance = rootLauncher(appContext)
        val statusClient = CompositeServerStatusClient(
            primary = ShizukuServerStatusClient(statusLineProvider = {
                launcher.queryStatusLine()
            }),
            fallback = LocalSocketServerStatusClient()
        )
        val launcherStarter = ShizukuBootLauncherStarter(
            serverStatusClient = statusClient,
            shizukuLauncher = launcher,
            rootLauncher = rootLauncherInstance,
            pairingSecretProvider = {
                HostSecretStore(appContext).getSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
            }
        )
        return BootRecoveryCoordinator(
            settingsReader = settingsReader,
            bootStatusStore = bootStatusStore(appContext),
            userUnlockProbe = AndroidUserUnlockProbe(appContext),
            launcherStarter = launcherStarter,
            postUnlockStarter = PostUnlockKeepAliveStarter { port ->
                backgroundScope.launch {
                    val refreshed = statusRepository(appContext).refresh(port)
                    val activeSession =
                        (refreshed.serverState as? ServerProcessState.Running)?.activeSession ==
                            true
                    if (refreshed.isCharging || activeSession) {
                        try {
                            KeepAliveService.start(appContext)
                        } catch (e: SecurityException) {
                            Log.w(TAG, "Unable to start KeepAliveService after boot", e)
                        } catch (e: IllegalStateException) {
                            Log.w(TAG, "KeepAliveService start blocked after boot", e)
                        }
                    }
                }
            }
        )
    }
}

/** Test-only overrides for injecting a fake [HostStatusRepository] into [HostAppServices]. */
object HostTestOverrides {
    @Volatile
    var statusRepository: HostStatusRepository? = null

    fun reset() {
        statusRepository = null
    }
}
