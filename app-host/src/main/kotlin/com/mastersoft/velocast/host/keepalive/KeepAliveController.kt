package com.mastersoft.velocast.host.keepalive

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.util.Log
import com.mastersoft.velocast.host.boot.BootClock
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.status.HostStatus
import com.mastersoft.velocast.host.status.ServerProcessState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Visual/status states for the persistent [KeepAliveService] foreground notification. */
enum class KeepAliveNotificationState {
    ACTIVE_STREAMING,
    CHARGING_READY,
    IDLE_STANDBY,
    NEEDS_ATTENTION
}

/** Snapshot of [KeepAliveController] runtime state for diagnostics and unit tests. */
data class KeepAliveRuntimeState(
    val running: Boolean = false,
    val notificationState: KeepAliveNotificationState = KeepAliveNotificationState.IDLE_STANDBY,
    val isCharging: Boolean = false,
    val activeSession: Boolean = false,
    val locksHeld: Boolean = false,
    val foregroundServiceType: Int = KeepAliveController.FOREGROUND_SERVICE_TYPE
)

/** Abstraction over Android's `WifiManager.WifiLock` and `PowerManager.WakeLock`. */
interface KeepAliveLockDriver {
    val isWifiLowLatencyHeld: Boolean
    val isWakeLockHeld: Boolean

    fun acquireLocks(wakeLeaseMs: Long)

    fun releaseLocks()
}

/**
 * Holds a `WIFI_MODE_FULL_LOW_LATENCY` lock and a bounded `PARTIAL_WAKE_LOCK` (`wakeLeaseMs`
 * renewed while charging or streaming), releasing both immediately when unplugged and idle.
 */
class AndroidKeepAliveLockDriver(context: Context) : KeepAliveLockDriver {
    private val appContext = context.applicationContext
    private val lock = Any()

    private val wifiLock: WifiManager.WifiLock? by lazy {
        val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, WIFI_LOCK_TAG)?.apply {
            setReferenceCounted(false)
        }
    }

    private val wakeLock: PowerManager.WakeLock? by lazy {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
            setReferenceCounted(false)
        }
    }

    override val isWifiLowLatencyHeld: Boolean
        get() = synchronized(lock) { wifiLock?.isHeld == true }

    override val isWakeLockHeld: Boolean
        get() = synchronized(lock) { wakeLock?.isHeld == true }

    override fun acquireLocks(wakeLeaseMs: Long) {
        synchronized(lock) {
            try {
                wifiLock?.let { wl ->
                    if (!wl.isHeld) {
                        wl.acquire()
                    }
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Unable to acquire Wi-Fi low-latency lock", e)
            }
            try {
                wakeLock?.acquire(wakeLeaseMs.coerceAtLeast(MIN_WAKE_LEASE_MS))
            } catch (e: SecurityException) {
                Log.w(TAG, "Unable to acquire partial wake lock", e)
            }
        }
    }

    override fun releaseLocks() {
        synchronized(lock) {
            try {
                wifiLock?.let { wl ->
                    if (wl.isHeld) {
                        wl.release()
                    }
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Permission error releasing Wi-Fi low-latency lock", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "State error releasing Wi-Fi low-latency lock", e)
            }
            try {
                wakeLock?.let { pl ->
                    if (pl.isHeld) {
                        pl.release()
                    }
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Permission error releasing partial wake lock", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "State error releasing partial wake lock", e)
            }
        }
    }

    companion object {
        const val WIFI_LOCK_TAG = "VeloCast:HostKeepAliveWifi"
        const val WAKE_LOCK_TAG = "VeloCast:HostKeepAliveWake"
        private const val MIN_WAKE_LEASE_MS = 1_000L
        private const val TAG = "KeepAliveLocks"
    }
}

/** Platform hook used by [KeepAliveController] to update the foreground notification. */
interface KeepAliveForegroundPresenter {
    fun startOrUpdateForeground(state: KeepAliveNotificationState, foregroundServiceType: Int)

    fun stopForegroundService()
}

/**
 * Pure-JVM testable controller for [KeepAliveService].
 *
 * Invariants:
 * - Holds the Wi-Fi low-latency lock and bounded partial wake lock **only** while charging OR
 *   while a mirroring session is active (`isCharging || activeSession`).
 * - Releases both locks immediately when unplugged and idle, and unconditionally on [onStop].
 * - Records battery and thermal telemetry via [metricsRecorder].
 */
class KeepAliveController(
    private val lockDriver: KeepAliveLockDriver,
    private val telemetrySource: KeepAliveTelemetrySource,
    private val presenter: KeepAliveForegroundPresenter,
    private val metricsRecorder: KeepAliveMetricsRecorder,
    private val clock: BootClock,
    private val wakeLeaseMs: Long = DEFAULT_WAKE_LEASE_MS
) {
    private val _state = MutableStateFlow(KeepAliveRuntimeState())
    val state: StateFlow<KeepAliveRuntimeState> = _state.asStateFlow()

    private var explicitSessionActive: Boolean? = null
    private var explicitChargingOverride: Boolean? = null

    fun setExplicitSessionActive(active: Boolean?) {
        explicitSessionActive = active
    }

    fun setChargingOverride(charging: Boolean?) {
        explicitChargingOverride = charging
    }

    fun evaluateAndApply(hostStatus: HostStatus?): KeepAliveRuntimeState {
        val snapshot = telemetrySource.readSnapshot()
        val isCharging = explicitChargingOverride ?: snapshot.isCharging
        val serverActive =
            (hostStatus?.serverState as? ServerProcessState.Running)?.activeSession == true
        val activeSession = explicitSessionActive ?: serverActive

        val shouldHoldLocks = isCharging || activeSession
        if (shouldHoldLocks) {
            lockDriver.acquireLocks(wakeLeaseMs)
        } else {
            lockDriver.releaseLocks()
        }

        val notifState = resolveNotificationState(
            activeSession = activeSession,
            isCharging = isCharging,
            readiness = hostStatus?.readiness
        )
        presenter.startOrUpdateForeground(notifState, FOREGROUND_SERVICE_TYPE)

        val locksHeld = lockDriver.isWifiLowLatencyHeld || lockDriver.isWakeLockHeld
        metricsRecorder.record(
            KeepAliveSample(
                timestampEpochMs = clock.currentTimeEpochMs(),
                elapsedMs = clock.elapsedRealtimeMs(),
                batteryPercent = snapshot.batteryPercent,
                isCharging = isCharging,
                batteryTempTenthsC = snapshot.batteryTempTenthsC,
                thermalStatus = snapshot.thermalStatus,
                locksHeld = locksHeld,
                activeSession = activeSession
            )
        )

        val runtime = KeepAliveRuntimeState(
            running = true,
            notificationState = notifState,
            isCharging = isCharging,
            activeSession = activeSession,
            locksHeld = locksHeld,
            foregroundServiceType = FOREGROUND_SERVICE_TYPE
        )
        _state.value = runtime
        return runtime
    }

    fun onStop() {
        lockDriver.releaseLocks()
        presenter.stopForegroundService()
        _state.value = KeepAliveRuntimeState(
            running = false,
            notificationState = KeepAliveNotificationState.IDLE_STANDBY,
            isCharging = false,
            activeSession = false,
            locksHeld = false,
            foregroundServiceType = FOREGROUND_SERVICE_TYPE
        )
    }

    private fun resolveNotificationState(
        activeSession: Boolean,
        isCharging: Boolean,
        readiness: HostReadiness?
    ): KeepAliveNotificationState = when {
        activeSession -> KeepAliveNotificationState.ACTIVE_STREAMING
        readiness == HostReadiness.NEEDS_ATTENTION -> KeepAliveNotificationState.NEEDS_ATTENTION
        isCharging -> KeepAliveNotificationState.CHARGING_READY
        else -> KeepAliveNotificationState.IDLE_STANDBY
    }

    companion object {
        const val FOREGROUND_SERVICE_TYPE = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        const val DEFAULT_WAKE_LEASE_MS = 15 * 60 * 1_000L
        const val SAMPLE_INTERVAL_MS = 60_000L
    }
}
