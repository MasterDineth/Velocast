package com.mastersoft.velocast

import android.Manifest
import android.annotation.SuppressLint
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

/**
 * Notification sink for S18A file recovery transfers (`velocast_file_transfer`).
 */
interface RecoveryTransferNotifier {
    fun showOngoing(completedFiles: Int, totalFiles: Int, percent: Int)

    fun showCompleted(savedCount: Int, destinationLabel: String)

    fun showPaused(completedFiles: Int, totalFiles: Int)

    fun showInterrupted(completedFiles: Int, totalFiles: Int)

    fun cancel()
}

/** Default no-op notifier for unit tests and Compose previews. */
object NoOpRecoveryTransferNotifier : RecoveryTransferNotifier {
    override fun showOngoing(completedFiles: Int, totalFiles: Int, percent: Int) = Unit

    override fun showCompleted(savedCount: Int, destinationLabel: String) = Unit

    override fun showPaused(completedFiles: Int, totalFiles: Int) = Unit

    override fun showInterrupted(completedFiles: Int, totalFiles: Int) = Unit

    override fun cancel() = Unit
}

/**
 * Posts low-importance, silent-update notifications for file recovery transfers (`S18A`).
 */
class AndroidRecoveryTransferNotifier(private val context: Context) : RecoveryTransferNotifier {
    override fun showOngoing(completedFiles: Int, totalFiles: Int, percent: Int) {
        val clampedPct = percent.coerceIn(0, PERCENT_MAX)
        postNotification {
            setContentTitle(context.getString(R.string.notification_transfer_ongoing_title))
            setContentText(
                context.getString(
                    R.string.notification_transfer_ongoing_text,
                    completedFiles,
                    totalFiles
                )
            )
            setProgress(PERCENT_MAX, clampedPct, false)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setSilent(true)
            setAutoCancel(false)
        }
    }

    override fun showCompleted(savedCount: Int, destinationLabel: String) {
        postNotification {
            setContentTitle(context.getString(R.string.notification_transfer_completed_title))
            setContentText(
                context.getString(
                    R.string.notification_transfer_completed_text,
                    savedCount,
                    destinationLabel
                )
            )
            setProgress(0, 0, false)
            setOngoing(false)
            setAutoCancel(true)
        }
    }

    override fun showPaused(completedFiles: Int, totalFiles: Int) {
        postNotification {
            setContentTitle(context.getString(R.string.notification_transfer_paused_title))
            setContentText(
                context.getString(
                    R.string.notification_transfer_paused_text,
                    completedFiles,
                    totalFiles
                )
            )
            setProgress(0, 0, false)
            setOngoing(false)
            setAutoCancel(true)
        }
    }

    override fun showInterrupted(completedFiles: Int, totalFiles: Int) {
        postNotification {
            setContentTitle(context.getString(R.string.notification_transfer_interrupted_title))
            setContentText(
                context.getString(
                    R.string.notification_transfer_interrupted_text,
                    completedFiles,
                    totalFiles
                )
            )
            setProgress(0, 0, false)
            setOngoing(false)
            setAutoCancel(true)
        }
    }

    override fun cancel() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    @SuppressLint("MissingPermission")
    private fun postNotification(configure: NotificationCompat.Builder.() -> Unit) {
        if (!hasPostNotificationPermission()) return
        ensureChannel()
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_rescue)
            .setContentIntent(openFileRecoveryPendingIntent())
            .apply(configure)
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
    }

    private fun hasPostNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_file_transfer_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_channel_file_transfer_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun openFileRecoveryPendingIntent(): PendingIntent {
        val intent = Intent(context, ConnectActivity::class.java).apply {
            action = ViewerLaunchActions.ACTION_OPEN_FILE_RECOVERY
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(
                ViewerLaunchActions.EXTRA_LAUNCH_SOURCE,
                ViewerLaunchActions.SOURCE_NOTIFICATION_ACTION
            )
        }
        return PendingIntent.getActivity(
            context,
            REQ_OPEN_RECOVERY,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val CHANNEL_ID = "velocast_file_transfer"
        const val NOTIFICATION_ID = 2102
        private const val REQ_OPEN_RECOVERY = 200
        private const val PERCENT_MAX = 100
    }
}
