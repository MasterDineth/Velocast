package com.mastersoft.velocast.host.status

import android.content.Context
import android.os.IBinder
import android.util.Log
import com.mastersoft.velocast.host.HostSecretStore
import com.mastersoft.velocast.host.boot.AndroidUserUnlockProbe
import com.mastersoft.velocast.host.boot.BootRecoveryCoordinator
import com.mastersoft.velocast.host.boot.BootStatusStore
import com.mastersoft.velocast.host.boot.DefaultBootLauncherStarter
import com.mastersoft.velocast.host.boot.InMemoryBootStatusStore
import com.mastersoft.velocast.host.boot.PostUnlockKeepAliveStarter
import com.mastersoft.velocast.host.boot.SharedPreferencesBootStatusStore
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
import com.mastersoft.velocast.host.pairing.PairingWindowController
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
            val serverState = serverStatusClient.queryStatus(targetPort)
            val wifiState = settingsReader.readWifiState()
            val battery = settingsReader.readBatteryState()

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

            val resolvedMethod = if (serverState is ServerProcessState.Running &&
                serverState.method != HostLaunchMethod.NONE
            ) {
                serverState.method
            } else {
                previous.method
            }

            val next = previous.copy(
                readiness = engine.computeReadiness(snapshot.states),
                checklistStates = snapshot.states,
                regressedItems = allRegressed,
                address = wifiState.ipv4Address,
                port = targetPort,
                method = resolvedMethod,
                serverState = serverState,
                batteryPercent = battery?.levelPercent ?: previous.batteryPercent,
                isCharging = battery?.isCharging ?: false,
                bootStatus = bootStatusStore.load(),
                updatedAtEpochMs = nowMs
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

    companion object {
        fun createDefault(
            context: Context,
            binderProvider: () -> IBinder? = { null },
            bootStatusStore: BootStatusStore =
                SharedPreferencesBootStatusStore.createDeviceProtected(context)
        ): HostStatusRepository {
            val appContext = context.applicationContext
            val settingsReader = AndroidSettingsReader(appContext)
            val guideFactory = AndroidGuideIntentFactory(appContext.packageName)
            val engine = ChecklistEngine(settingsReader, guideFactory)
            val statusClient = CompositeServerStatusClient(
                primary = BinderServerStatusClient(binderProvider),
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
                bootStatusStore = bootStatusStore
            )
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

    val pairingWindowController: PairingWindowController = PairingWindowController()

    val keepAliveMetricsRecorder: KeepAliveMetricsRecorder = KeepAliveMetricsRecorder()

    fun bootStatusStore(context: Context): BootStatusStore = bootStore ?: synchronized(lock) {
        bootStore ?: SharedPreferencesBootStatusStore.createDeviceProtected(context)
            .also { bootStore = it }
    }

    fun statusRepository(context: Context): HostStatusRepository =
        repository ?: synchronized(lock) {
            repository ?: HostStatusRepository.createDefault(
                context = context,
                bootStatusStore = bootStatusStore(context)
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
            auditLogger = AndroidPairingAuditLogger()
        )
    }

    private fun createBootCoordinator(appContext: Context): BootRecoveryCoordinator {
        val settingsReader = AndroidSettingsReader(appContext)
        val statusClient = CompositeServerStatusClient(
            primary = BinderServerStatusClient({ null }),
            fallback = LocalSocketServerStatusClient()
        )
        return BootRecoveryCoordinator(
            settingsReader = settingsReader,
            bootStatusStore = bootStatusStore(appContext),
            userUnlockProbe = AndroidUserUnlockProbe(appContext),
            launcherStarter = DefaultBootLauncherStarter(statusClient),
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
