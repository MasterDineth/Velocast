package com.mastersoft.velocast.host.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.mastersoft.velocast.host.keepalive.AndroidKeepAliveTelemetrySource
import com.mastersoft.velocast.host.keepalive.KeepAliveService

/**
 * Direct-Boot-aware boot receiver handling both `LOCKED_BOOT_COMPLETED` and `BOOT_COMPLETED`.
 *
 * Keeps `LOCKED_BOOT_COMPLETED` minimal by delegating all work to [BootRecoveryJobService] with
 * Device Encrypted storage and never accessing Credential Encrypted storage before first unlock.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val trigger = when (intent?.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> BootTrigger.LOCKED_BOOT_COMPLETED
            Intent.ACTION_BOOT_COMPLETED -> BootTrigger.BOOT_COMPLETED
            else -> null
        } ?: return

        val appContext = context.applicationContext
        Log.i(TAG, "Received ${trigger.name}; scheduling boot recovery job")
        BootRecoveryJobService.enqueue(appContext, trigger)

        if (trigger == BootTrigger.BOOT_COMPLETED &&
            AndroidKeepAliveTelemetrySource(appContext).readSnapshot().isCharging
        ) {
            try {
                KeepAliveService.start(appContext)
            } catch (e: SecurityException) {
                Log.w(TAG, "Unable to start KeepAliveService on BOOT_COMPLETED", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "KeepAliveService start disallowed on BOOT_COMPLETED", e)
            }
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
    }
}
