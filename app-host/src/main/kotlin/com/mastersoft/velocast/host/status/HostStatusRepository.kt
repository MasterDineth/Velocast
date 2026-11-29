package com.mastersoft.velocast.host.status

import android.content.Context
import android.os.IBinder
import com.mastersoft.velocast.host.checklist.AndroidGuideIntentFactory
import com.mastersoft.velocast.host.checklist.AndroidSettingsReader
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.FixResult
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.checklist.SettingsReader
import com.mastersoft.velocast.host.notification.AndroidRegressionNotifier
import com.mastersoft.velocast.host.notification.RegressionNotifier
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val refreshMutex = Mutex()
    private val _status = MutableStateFlow(statusStore.load() ?: HostStatus())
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
        val next = _status.value.copy(
            port = port,
            method = method,
            updatedAtEpochMs = clock()
        )
        _status.value = next
        statusStore.save(next)
    }

    companion object {
        fun createDefault(
            context: Context,
            binderProvider: () -> IBinder? = { null }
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
                regressionNotifier = notifier
            )
        }
    }
}

/** Process-wide holder for `:app-host` services shared across activities, receivers, and workers. */
object HostAppServices {
    private val lock = Any()

    @Volatile
    private var repository: HostStatusRepository? = null

    fun statusRepository(context: Context): HostStatusRepository =
        repository ?: synchronized(lock) {
            repository ?: HostStatusRepository.createDefault(context).also { repository = it }
        }
}
