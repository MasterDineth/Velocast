package com.mastersoft.velocast

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build

/**
 * Holds `WIFI_MODE_FULL_LOW_LATENCY` (API 29+) or `WIFI_MODE_FULL_HIGH_PERF` (API 26–28) on the
 * viewer while either a mirror session is actively streaming or the Files recovery screen is open,
 * preventing Wi-Fi power-save sleep spikes in latency (`S15`, `S18A`).
 */
internal class ViewerWifiLowLatencyLock(context: Context) {
    private val lock = Any()
    private var streamingActive: Boolean = false
    private var fileRecoveryActive: Boolean = false

    private val wifiLock: WifiManager.WifiLock? by lazy {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wm?.createWifiLock(mode, TAG)?.apply { setReferenceCounted(false) }
    }

    internal val isHeld: Boolean
        get() = synchronized(lock) { wifiLock?.isHeld == true }

    fun setStreamingActive(active: Boolean) {
        synchronized(lock) {
            streamingActive = active
            updateLockStateLocked()
        }
    }

    fun setFileRecoveryActive(active: Boolean) {
        synchronized(lock) {
            fileRecoveryActive = active
            updateLockStateLocked()
        }
    }

    private fun updateLockStateLocked() {
        val shouldHold = streamingActive || fileRecoveryActive
        val target = wifiLock ?: return
        try {
            if (shouldHold && !target.isHeld) {
                target.acquire()
            } else if (!shouldHold && target.isHeld) {
                target.release()
            }
        } catch (_: SecurityException) {
            // Best-effort radio lock; ignore if OEM restricts lock acquisition.
        }
    }

    private companion object {
        const val TAG = "VeloCast:ViewerWifiLowLatency"
    }
}
