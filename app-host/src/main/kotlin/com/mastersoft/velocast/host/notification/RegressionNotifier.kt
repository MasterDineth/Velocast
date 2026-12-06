package com.mastersoft.velocast.host.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.ui.navigation.HostNavigationContract

/** Posts or clears alerts when a previously satisfied checklist prerequisite regresses. */
interface RegressionNotifier {
    fun notifyRegressions(newlyRegressed: Set<ChecklistItemId>, allRegressed: Set<ChecklistItemId>)

    fun clearNotification()
}

/**
 * Posts a high-importance Android notification when one or more Host checklist items regress from
 * `Done` to `NeedsAction` (for example Wireless debugging switched off).
 */
class AndroidRegressionNotifier(
    context: Context,
    private val itemCopyResolver: (ChecklistItemId) -> Pair<Int, Int>
) : RegressionNotifier {
    private val appContext = context.applicationContext
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    private val compatManager = NotificationManagerCompat.from(appContext)

    fun ensureChannel() {
        val nm = notificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            appContext.getString(R.string.notif_channel_regression_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = appContext.getString(R.string.notif_channel_regression_description)
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
    }

    override fun notifyRegressions(
        newlyRegressed: Set<ChecklistItemId>,
        allRegressed: Set<ChecklistItemId>
    ) {
        if (allRegressed.isEmpty()) {
            clearNotification()
        } else {
            ensureChannel()
            if (canPostNotifications()) {
                postForRegressed(newlyRegressed, allRegressed)
            } else {
                Log.d(TAG, "Skipping regression notification because notifications are disabled")
            }
        }
    }

    private fun postForRegressed(
        newlyRegressed: Set<ChecklistItemId>,
        allRegressed: Set<ChecklistItemId>
    ) {
        val ordered = ChecklistItemId.entries.filter { it in allRegressed }
        val primaryId = ordered.firstOrNull() ?: return
        val (titleRes, reasonRes) = itemCopyResolver(primaryId)
        val primaryTitle = appContext.getString(titleRes)
        val primaryReason = appContext.getString(reasonRes)

        val body = if (ordered.size == 1) {
            appContext.getString(R.string.notif_regression_single_body, primaryTitle, primaryReason)
        } else {
            appContext.getString(R.string.notif_regression_multi_body, ordered.size, primaryTitle)
        }

        val launchIntent = HostNavigationContract.createLaunchIntent(
            context = appContext,
            targetScreen = HostNavigationContract.TARGET_PREPARE,
            focusItemId = primaryId.storageKey
        )
        val contentIntent = PendingIntent.getActivity(
            appContext,
            REQUEST_CODE_OPEN_HOST,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val fixActionIntent = PendingIntent.getActivity(
            appContext,
            REQUEST_CODE_FIX_REGRESSION,
            HostNavigationContract.createLaunchIntent(
                context = appContext,
                targetScreen = HostNavigationContract.TARGET_PREPARE,
                focusItemId = primaryId.storageKey
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(appContext.getString(R.string.notif_regression_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(contentIntent)
            .addAction(
                0,
                appContext.getString(R.string.notif_regression_action_fix),
                fixActionIntent
            )
            .setAutoCancel(true)
            .setOnlyAlertOnce(newlyRegressed.isEmpty())
            .build()

        postSafely(notification)
    }

    override fun clearNotification() {
        try {
            compatManager.cancel(NOTIFICATION_ID)
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to cancel regression notification", e)
        }
    }

    private fun canPostNotifications(): Boolean {
        val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        return compatManager.areNotificationsEnabled() && runtimeGranted
    }

    @SuppressLint("MissingPermission")
    private fun postSafely(notification: android.app.Notification) {
        try {
            compatManager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "POST_NOTIFICATIONS denied while notifying regression", e)
        }
    }

    companion object {
        const val CHANNEL_ID = "velocast_host_regression"
        const val NOTIFICATION_ID = 1001
        private const val REQUEST_CODE_OPEN_HOST = 1001
        private const val REQUEST_CODE_FIX_REGRESSION = 1007
        private const val TAG = "RegressionNotifier"
    }
}
