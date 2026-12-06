package com.mastersoft.velocast.host.keepalive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.boot.AndroidBootClock
import com.mastersoft.velocast.host.status.HostAppServices
import com.mastersoft.velocast.host.ui.navigation.HostNavigationContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground keep-alive service for the old-phone Host app (`S08B`, `RQ-07`).
 *
 * Declares `connectedDevice` foreground-service type (valid for Android 14+ / targetSdk 36),
 * holds a `WIFI_MODE_FULL_LOW_LATENCY` lock + bounded `PARTIAL_WAKE_LOCK` only while charging or
 * streaming, releases both immediately when unplugged and idle, and records battery/thermal samples.
 */
class KeepAliveService :
    Service(),
    KeepAliveForegroundPresenter {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var controller: KeepAliveController
    private var monitorJob: Job? = null
    private var receiverRegistered = false
    private var startedForeground = false
    private var lastNotificationState: KeepAliveNotificationState? = null

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED -> controller.setChargingOverride(true)

                Intent.ACTION_POWER_DISCONNECTED -> controller.setChargingOverride(false)

                Intent.ACTION_BATTERY_CHANGED -> {
                    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                    val status = intent.getIntExtra(
                        BatteryManager.EXTRA_STATUS,
                        BatteryManager.BATTERY_STATUS_UNKNOWN
                    )
                    val charging = plugged != 0 ||
                        status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                    controller.setChargingOverride(charging)
                }

                else -> return
            }
            triggerEvaluation()
        }
    }

    override fun onCreate() {
        super.onCreate()
        KeepAliveNotifications.ensureChannel(this)
        controller = KeepAliveController(
            lockDriver = AndroidKeepAliveLockDriver(applicationContext),
            telemetrySource = AndroidKeepAliveTelemetrySource(applicationContext),
            presenter = this,
            metricsRecorder = HostAppServices.keepAliveMetricsRecorder,
            clock = AndroidBootClock()
        )
        registerPowerReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                controller.onStop()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_SESSION_STATE -> {
                val active = intent.getBooleanExtra(EXTRA_SESSION_ACTIVE, false)
                controller.setExplicitSessionActive(active)
            }

            else -> Unit
        }

        // Enter foreground immediately on startForegroundService() before async status refresh.
        val initialStatus = HostAppServices.statusRepository(applicationContext).status.value
        controller.evaluateAndApply(initialStatus)
        ensureMonitorLoop()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        monitorJob?.cancel()
        if (receiverRegistered) {
            try {
                unregisterReceiver(powerReceiver)
            } catch (e: IllegalArgumentException) {
                Log.d(TAG, "Power receiver already unregistered", e)
            }
            receiverRegistered = false
        }
        controller.onStop()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun startOrUpdateForeground(
        state: KeepAliveNotificationState,
        foregroundServiceType: Int
    ) {
        if (startedForeground && lastNotificationState == state) {
            return
        }
        lastNotificationState = state
        val notification = KeepAliveNotifications.build(this, state)
        if (!startedForeground) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                foregroundServiceType
            )
            startedForeground = true
        } else {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, notification)
        }
    }

    override fun stopForegroundService() {
        if (startedForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            startedForeground = false
            lastNotificationState = null
        }
    }

    private fun ensureMonitorLoop() {
        if (monitorJob?.isActive == true) return
        monitorJob = serviceScope.launch {
            while (isActive) {
                delay(KeepAliveController.SAMPLE_INTERVAL_MS)
                evaluateWithFreshStatus()
            }
        }
    }

    private fun triggerEvaluation() {
        serviceScope.launch {
            evaluateWithFreshStatus()
        }
    }

    private suspend fun evaluateWithFreshStatus() {
        val repository = HostAppServices.statusRepository(applicationContext)
        val refreshed = repository.refresh()
        controller.setChargingOverride(null)
        controller.evaluateAndApply(refreshed)
    }

    private fun registerPowerReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            powerReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    companion object {
        const val CHANNEL_ID = "velocast_host_keepalive"
        const val NOTIFICATION_ID = 1002
        const val ACTION_START = "com.mastersoft.velocast.host.keepalive.START"
        const val ACTION_STOP = "com.mastersoft.velocast.host.keepalive.STOP"
        const val ACTION_SESSION_STATE = "com.mastersoft.velocast.host.keepalive.SESSION_STATE"
        const val EXTRA_SESSION_ACTIVE = "session_active"
        const val FOREGROUND_SERVICE_TYPE = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        private const val TAG = "KeepAliveService"

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, KeepAliveService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun updateSessionActive(context: Context, active: Boolean) {
            val intent = Intent(context.applicationContext, KeepAliveService::class.java).apply {
                action = ACTION_SESSION_STATE
                putExtra(EXTRA_SESSION_ACTIVE, active)
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, KeepAliveService::class.java).apply {
                action = ACTION_STOP
            }
            context.applicationContext.startService(intent)
        }
    }
}

internal object KeepAliveNotifications {
    private const val REQUEST_CODE_OPEN_STATUS = 1002
    private const val REQUEST_CODE_STOP = 1003
    private const val REQUEST_CODE_OPEN_PREPARE = 1004
    private const val REQUEST_CODE_ACTION_STATUS = 1005
    private const val REQUEST_CODE_ACTION_FIX = 1006

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(KeepAliveService.CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            KeepAliveService.CHANNEL_ID,
            context.getString(R.string.notif_channel_keepalive_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notif_channel_keepalive_description)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    fun build(context: Context, state: KeepAliveNotificationState): Notification {
        val (titleRes, bodyRes) = resolveTitleAndBody(state)
        val isNeedsAttention = state == KeepAliveNotificationState.NEEDS_ATTENTION
        val targetScreen = if (isNeedsAttention) {
            HostNavigationContract.TARGET_PREPARE
        } else {
            HostNavigationContract.TARGET_STATUS
        }
        val contentPendingIntent = createScreenPendingIntent(
            context = context,
            requestCode = if (isNeedsAttention) {
                REQUEST_CODE_OPEN_PREPARE
            } else {
                REQUEST_CODE_OPEN_STATUS
            },
            targetScreen = targetScreen
        )
        val primaryActionPendingIntent = createScreenPendingIntent(
            context = context,
            requestCode = if (isNeedsAttention) {
                REQUEST_CODE_ACTION_FIX
            } else {
                REQUEST_CODE_ACTION_STATUS
            },
            targetScreen = targetScreen
        )
        val primaryActionLabelRes = if (isNeedsAttention) {
            R.string.keepalive_action_fix_now
        } else {
            R.string.keepalive_action_open_status
        }
        val stopPendingIntent = PendingIntent.getService(
            context,
            REQUEST_CODE_STOP,
            Intent(context, KeepAliveService::class.java).apply {
                action = KeepAliveService.ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, KeepAliveService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(titleRes))
            .setContentText(context.getString(bodyRes))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(bodyRes)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPendingIntent)
            .addAction(0, context.getString(primaryActionLabelRes), primaryActionPendingIntent)
            .addAction(0, context.getString(R.string.keepalive_action_stop), stopPendingIntent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    private fun resolveTitleAndBody(state: KeepAliveNotificationState): Pair<Int, Int> =
        when (state) {
            KeepAliveNotificationState.ACTIVE_STREAMING ->
                R.string.keepalive_title_streaming to R.string.keepalive_body_streaming

            KeepAliveNotificationState.CHARGING_READY ->
                R.string.keepalive_title_charging_ready to R.string.keepalive_body_charging_ready

            KeepAliveNotificationState.NEEDS_ATTENTION ->
                R.string.keepalive_title_attention to R.string.keepalive_body_attention

            KeepAliveNotificationState.IDLE_STANDBY ->
                R.string.keepalive_title_idle to R.string.keepalive_body_idle
        }

    private fun createScreenPendingIntent(
        context: Context,
        requestCode: Int,
        targetScreen: String
    ): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        HostNavigationContract.createLaunchIntent(context, targetScreen),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}
