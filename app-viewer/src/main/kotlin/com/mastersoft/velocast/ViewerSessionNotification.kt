package com.mastersoft.velocast

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.SessionState

/**
 * Manages the viewer's persistent session notification with `Disconnect` and `Retry now`
 * notification actions (`S11B`).
 */
object ViewerSessionNotification {
    private const val CHANNEL_ID = "velocast_viewer_session"
    private const val NOTIFICATION_ID = 2101
    private const val REQ_OPEN = 100
    private const val REQ_DISCONNECT = 101
    private const val REQ_RETRY_NOW = 102

    fun update(context: Context, state: CoordinatorState) {
        if (state !is CoordinatorState.Active) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            return
        }
        ensureChannel(context)

        val deviceName = state.device.displayName
        val title = when (val session = state.sessionState) {
            is SessionState.Streaming ->
                context.getString(R.string.notification_session_streaming, deviceName)

            is SessionState.Paused ->
                context.getString(R.string.notification_session_paused, deviceName)

            is SessionState.Reconnecting ->
                context.getString(
                    R.string.notification_session_reconnecting,
                    deviceName,
                    session.attempt
                )

            is SessionState.Failed ->
                context.getString(R.string.notification_session_failed, deviceName)

            else -> context.getString(R.string.notification_session_connecting, deviceName)
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_tile)
            .setContentTitle(title)
            .setContentIntent(openActivityPendingIntent(context))
            .setOngoing(state.sessionState !is SessionState.Failed)
            .setOnlyAlertOnce(true)
            .addAction(
                0,
                context.getString(R.string.notification_action_disconnect),
                broadcastPendingIntent(
                    context,
                    ViewerLaunchActions.ACTION_DISCONNECT,
                    REQ_DISCONNECT
                )
            )

        if (state.sessionState is SessionState.Reconnecting) {
            builder.addAction(
                0,
                context.getString(R.string.notification_action_retry_now),
                broadcastPendingIntent(
                    context,
                    ViewerLaunchActions.ACTION_RETRY_NOW,
                    REQ_RETRY_NOW
                )
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_session_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_channel_session_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun openActivityPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ConnectActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(
                ViewerLaunchActions.EXTRA_LAUNCH_SOURCE,
                ViewerLaunchActions.SOURCE_NOTIFICATION_ACTION
            )
        }
        return PendingIntent.getActivity(
            context,
            REQ_OPEN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun broadcastPendingIntent(
        context: Context,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, ViewerConnectionActionReceiver::class.java).apply {
            this.action = action
            putExtra(
                ViewerLaunchActions.EXTRA_LAUNCH_SOURCE,
                ViewerLaunchActions.SOURCE_NOTIFICATION_ACTION
            )
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
