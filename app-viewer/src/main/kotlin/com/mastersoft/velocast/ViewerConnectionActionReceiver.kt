package com.mastersoft.velocast

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.launch

/** Handles `Disconnect` and `Retry now` notification action buttons without opening UI. */
class ViewerConnectionActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? VeloCastViewerApplication ?: return
        val command = ViewerLaunchRouter.parse(
            action = intent?.action,
            deviceIdExtra = intent?.getStringExtra(ViewerLaunchActions.EXTRA_DEVICE_ID),
            sourceExtra = intent?.getStringExtra(ViewerLaunchActions.EXTRA_LAUNCH_SOURCE)
        )
        when (command) {
            ViewerLaunchCommand.Disconnect -> {
                val pendingResult = goAsync()
                app.appScope.launch {
                    try {
                        app.coordinator.disconnect()
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ViewerLaunchCommand.RetryNow -> app.coordinator.retryNow()

            else -> Unit
        }
    }
}
