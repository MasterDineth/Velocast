package com.mastersoft.velocast.debug.bench

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import com.mastersoft.velocast.client.bench.GcAllocationStats
import com.mastersoft.velocast.client.bench.ThermalAndBatterySample

/** Reads live battery temperature, `PowerManager` thermal status, and ART runtime GC counters. */
internal class AndroidDeviceTelemetryReader(context: Context) {
    private val appContext = context.applicationContext
    private val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)

    fun readThermalAndBattery(): ThermalAndBatterySample {
        val batteryIntent = appContext.registerReceiver(null, batteryFilter)
        val tempDeciC = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            powerManager?.currentThermalStatus ?: -1
        } else {
            -1
        }
        return ThermalAndBatterySample(
            timestampMs = System.currentTimeMillis(),
            batteryTempDeciC = tempDeciC,
            thermalStatus = thermalStatus,
            thermalStatusName = thermalStatusName(thermalStatus)
        )
    }

    fun readGcStats(): GcAllocationStats {
        val stats = Debug.getRuntimeStats()
        return GcAllocationStats(
            allocCount = stats["art.gc.objects-allocated"]?.toLongOrNull() ?: 0L,
            allocBytes = stats["art.gc.bytes-allocated"]?.toLongOrNull() ?: 0L,
            freedCount = stats["art.gc.objects-freed"]?.toLongOrNull() ?: 0L,
            freedBytes = stats["art.gc.bytes-freed"]?.toLongOrNull() ?: 0L,
            gcCount = stats["art.gc.gc-count"]?.toLongOrNull() ?: 0L,
            gcTimeMs = stats["art.gc.gc-time"]?.toLongOrNull() ?: 0L,
            blockingGcCount = stats["art.gc.blocking-gc-count"]?.toLongOrNull() ?: 0L,
            blockingGcTimeMs = stats["art.gc.blocking-gc-time"]?.toLongOrNull() ?: 0L
        )
    }

    private fun thermalStatusName(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "NONE"
        PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
        PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
        PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
        PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
        else -> "UNKNOWN"
    }
}
