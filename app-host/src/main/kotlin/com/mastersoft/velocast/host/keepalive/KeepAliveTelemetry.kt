package com.mastersoft.velocast.host.keepalive

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log

/** Instantaneous battery and thermal reading from the host device. */
data class DeviceThermalBatterySnapshot(
    val batteryPercent: Int?,
    val isCharging: Boolean,
    val batteryTempTenthsC: Int?,
    val thermalStatus: Int
)

/** Single time-stamped keep-alive cost measurement sample. */
data class KeepAliveSample(
    val timestampEpochMs: Long,
    val elapsedMs: Long,
    val batteryPercent: Int?,
    val isCharging: Boolean,
    val batteryTempTenthsC: Int?,
    val thermalStatus: Int,
    val locksHeld: Boolean,
    val activeSession: Boolean
)

/** Summary of measured battery and thermal effect across recorded [KeepAliveSample]s. */
data class KeepAliveCostSummary(
    val sampleCount: Int = 0,
    val durationMs: Long = 0L,
    val startBatteryPercent: Int? = null,
    val endBatteryPercent: Int? = null,
    val batteryDeltaPercent: Int? = null,
    val peakBatteryTempTenthsC: Int? = null,
    val maxThermalStatus: Int = 0,
    val throttledSampleCount: Int = 0,
    val locksHeldDurationMs: Long = 0L
)

/** Reads battery and thermal state for [KeepAliveController] (JVM-testable). */
interface KeepAliveTelemetrySource {
    fun readSnapshot(): DeviceThermalBatterySnapshot
}

/** Android [KeepAliveTelemetrySource] using `ACTION_BATTERY_CHANGED` and `PowerManager.currentThermalStatus`. */
class AndroidKeepAliveTelemetrySource(context: Context) : KeepAliveTelemetrySource {
    private val appContext = context.applicationContext
    private val powerManager =
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    override fun readSnapshot(): DeviceThermalBatterySnapshot {
        val batteryIntent = try {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to read battery sticky broadcast", e)
            null
        }
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, MISSING_INT)
            ?: MISSING_INT
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, MISSING_INT)
            ?: MISSING_INT
        val percent = if (level >= 0 && scale > 0) (level * PERCENT_MAX) / scale else null

        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val status = batteryIntent?.getIntExtra(
            BatteryManager.EXTRA_STATUS,
            BatteryManager.BATTERY_STATUS_UNKNOWN
        ) ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val isCharging = plugged != 0 ||
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, MISSING_INT)
            ?.takeIf { it != MISSING_INT }

        val thermalStatus = try {
            powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to query thermal status", e)
            PowerManager.THERMAL_STATUS_NONE
        }

        return DeviceThermalBatterySnapshot(
            batteryPercent = percent,
            isCharging = isCharging,
            batteryTempTenthsC = tempTenths,
            thermalStatus = thermalStatus
        )
    }

    private companion object {
        const val TAG = "KeepAliveTelemetry"
        const val MISSING_INT = -1
        const val PERCENT_MAX = 100
    }
}

/** Bounded ring recorder computing battery and thermal cost summaries over keep-alive runs. */
class KeepAliveMetricsRecorder(private val maxSamples: Int = DEFAULT_MAX_SAMPLES) {
    private val lock = Any()
    private val samples = ArrayDeque<KeepAliveSample>(maxSamples)

    fun record(sample: KeepAliveSample) {
        synchronized(lock) {
            if (samples.size >= maxSamples) {
                samples.removeFirst()
            }
            samples.addLast(sample)
        }
    }

    fun snapshotSamples(): List<KeepAliveSample> = synchronized(lock) { samples.toList() }

    fun clear() {
        synchronized(lock) {
            samples.clear()
        }
    }

    fun summarize(): KeepAliveCostSummary = synchronized(lock) {
        if (samples.isEmpty()) {
            KeepAliveCostSummary()
        } else {
            val first = samples.first()
            val last = samples.last()
            val startPct = samples.firstNotNullOfOrNull { it.batteryPercent }
            val endPct = samples.lastOrNull { it.batteryPercent != null }?.batteryPercent
            val delta = if (startPct != null && endPct != null) endPct - startPct else null
            val peakTemp = samples.mapNotNull { it.batteryTempTenthsC }.maxOrNull()
            val maxThermal = samples.maxOf { it.thermalStatus }
            val throttledCount = samples.count { it.thermalStatus >= THERMAL_THROTTLE_THRESHOLD }
            val heldDurationMs = computeLocksHeldDuration(samples)

            KeepAliveCostSummary(
                sampleCount = samples.size,
                durationMs = (last.elapsedMs - first.elapsedMs).coerceAtLeast(0L),
                startBatteryPercent = startPct,
                endBatteryPercent = endPct,
                batteryDeltaPercent = delta,
                peakBatteryTempTenthsC = peakTemp,
                maxThermalStatus = maxThermal,
                throttledSampleCount = throttledCount,
                locksHeldDurationMs = heldDurationMs
            )
        }
    }

    private fun computeLocksHeldDuration(entries: ArrayDeque<KeepAliveSample>): Long {
        var total = 0L
        for (i in 1 until entries.size) {
            val prev = entries[i - 1]
            val curr = entries[i]
            if (prev.locksHeld) {
                total += (curr.elapsedMs - prev.elapsedMs).coerceAtLeast(0L)
            }
        }
        return total
    }

    companion object {
        const val DEFAULT_MAX_SAMPLES = 240
        const val THERMAL_THROTTLE_THRESHOLD = PowerManager.THERMAL_STATUS_MODERATE
    }
}
