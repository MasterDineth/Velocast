package com.mastersoft.velocast.server

import com.mastersoft.velocast.protocol.ProtocolV2

/**
 * Server-side adaptive bitrate controller (`PERF-10`) driven by [FrameQueue] send-queue depth,
 * dropped frame deltas, and the viewer's RTT trend.
 *
 * Decreases bitrate rapidly on queue pressure, drops, or rising RTT inflation, and ramps up
 * conservatively when the link stays healthy, never exceeding the viewer's [ceilingBps].
 */
class AdaptiveBitrateController(
    initialCeilingBps: Int,
    private val floorBps: Int = ProtocolV2.MIN_BITRATE_BPS,
    private val decreaseCooldownMs: Long = DEFAULT_DECREASE_COOLDOWN_MS,
    private val healthyHoldMs: Long = DEFAULT_HEALTHY_HOLD_MS,
    private val increaseIntervalMs: Long = DEFAULT_INCREASE_INTERVAL_MS
) {
    init {
        require(floorBps in ProtocolV2.MIN_BITRATE_BPS..ProtocolV2.MAX_BITRATE_BPS) {
            "floorBps out of range: $floorBps"
        }
        require(initialCeilingBps in floorBps..ProtocolV2.MAX_BITRATE_BPS) {
            "initialCeilingBps out of range: $initialCeilingBps"
        }
    }

    var ceilingBps: Int = initialCeilingBps
        private set

    var currentBps: Int = initialCeilingBps
        private set

    private var minRttMs: Long? = null
    private var smoothedRttMs: Double? = null
    private var prevSmoothedRttMs: Double? = null
    private var lastObservedDroppedFrames: Long = 0L
    private var healthySinceMs: Long = UNSET_TIME
    private var lastDecreaseMs: Long = Long.MIN_VALUE
    private var lastIncreaseMs: Long = Long.MIN_VALUE

    /** Updates the viewer ceiling (from `CONFIG_STREAM`) and clamps [currentBps] immediately. */
    fun updateCeiling(newCeilingBps: Int): Int {
        ceilingBps = newCeilingBps.coerceIn(floorBps, ProtocolV2.MAX_BITRATE_BPS)
        currentBps = currentBps.coerceIn(floorBps, ceilingBps)
        return currentBps
    }

    fun resetBaseline(bitrateBps: Int, totalDroppedFrames: Long = lastObservedDroppedFrames) {
        currentBps = bitrateBps.coerceIn(floorBps, ceilingBps)
        lastObservedDroppedFrames = totalDroppedFrames.coerceAtLeast(0L)
        healthySinceMs = UNSET_TIME
    }

    /**
     * Evaluates current congestion signals at [nowMs]. Returns a new bitrate in bps only when an
     * adjustment should be applied to the encoder, or `null` to keep the current bitrate.
     */
    fun evaluate(nowMs: Long, queueDepth: Int, totalDroppedFrames: Long, latestRttMs: Long?): Int? {
        val droppedDelta = (totalDroppedFrames - lastObservedDroppedFrames).coerceAtLeast(0L)
        lastObservedDroppedFrames = totalDroppedFrames.coerceAtLeast(0L)
        updateRttStats(latestRttMs)

        val signal = classifyCongestion(queueDepth, droppedDelta)
        return when (signal) {
            CongestionLevel.SEVERE -> applyDecrease(nowMs, SEVERE_DROP_FACTOR)

            CongestionLevel.MODERATE -> applyDecrease(nowMs, MODERATE_DROP_FACTOR)

            CongestionLevel.HOLD -> {
                healthySinceMs = UNSET_TIME
                null
            }

            CongestionLevel.HEALTHY -> applyIncreaseIfReady(nowMs)
        }
    }

    private fun updateRttStats(latestRttMs: Long?) {
        if (latestRttMs == null || latestRttMs <= 0L) return
        val existingMin = minRttMs
        minRttMs = if (existingMin == null) latestRttMs else minOf(existingMin, latestRttMs)
        prevSmoothedRttMs = smoothedRttMs
        val prev = smoothedRttMs
        smoothedRttMs = if (prev == null) {
            latestRttMs.toDouble()
        } else {
            prev * EWMA_OLD_WEIGHT + latestRttMs * EWMA_NEW_WEIGHT
        }
    }

    private fun classifyCongestion(queueDepth: Int, droppedDelta: Long): CongestionLevel {
        val rttLevel = classifyRttCongestion()
        return when {
            droppedDelta > 0L || queueDepth >= SEVERE_QUEUE_DEPTH ||
                rttLevel == CongestionLevel.SEVERE -> CongestionLevel.SEVERE

            queueDepth >= MODERATE_QUEUE_DEPTH || rttLevel == CongestionLevel.MODERATE ->
                CongestionLevel.MODERATE

            queueDepth > 0 -> CongestionLevel.HOLD

            else -> CongestionLevel.HEALTHY
        }
    }

    private fun classifyRttCongestion(): CongestionLevel? {
        val baseline = minRttMs ?: -1L
        val ewma = smoothedRttMs
        val prevEwma = prevSmoothedRttMs
        return if (baseline <= 0L || ewma == null || prevEwma == null) {
            null
        } else if (ewma <= prevEwma + RTT_RISE_DELTA_MS) {
            null
        } else {
            val baseD = baseline.toDouble()
            val severeCutoff = maxOf(baseD * RTT_SEVERE_MULT, baseD + RTT_SEVERE_MARGIN_MS)
            val moderateCutoff = maxOf(baseD * RTT_MODERATE_MULT, baseD + RTT_MODERATE_MARGIN_MS)
            when {
                ewma >= severeCutoff -> CongestionLevel.SEVERE
                ewma >= moderateCutoff -> CongestionLevel.MODERATE
                else -> null
            }
        }
    }

    private fun applyDecrease(nowMs: Long, factor: Double): Int? {
        healthySinceMs = UNSET_TIME
        if (lastDecreaseMs != Long.MIN_VALUE && (nowMs - lastDecreaseMs) < decreaseCooldownMs) {
            return null
        }
        val next = (currentBps * factor).toInt().coerceIn(floorBps, ceilingBps)
        lastDecreaseMs = nowMs
        return commitChangeIfDifferent(next)
    }

    private fun applyIncreaseIfReady(nowMs: Long): Int? {
        if (healthySinceMs < 0L) {
            healthySinceMs = nowMs
        }
        val heldLongEnough = (nowMs - healthySinceMs) >= healthyHoldMs
        val intervalElapsed = lastIncreaseMs == Long.MIN_VALUE ||
            (nowMs - lastIncreaseMs) >= increaseIntervalMs
        if (!heldLongEnough || !intervalElapsed || currentBps >= ceilingBps) {
            return null
        }
        val step = (ceilingBps * INCREASE_FRACTION)
            .toInt()
            .coerceIn(MIN_INCREASE_STEP_BPS, MAX_INCREASE_STEP_BPS)
        val next = (currentBps + step).coerceIn(floorBps, ceilingBps)
        lastIncreaseMs = nowMs
        return commitChangeIfDifferent(next)
    }

    private fun commitChangeIfDifferent(nextBps: Int): Int? {
        val changed = nextBps != currentBps
        if (changed) {
            currentBps = nextBps
        }
        return if (changed) nextBps else null
    }

    private enum class CongestionLevel {
        SEVERE,
        MODERATE,
        HOLD,
        HEALTHY
    }

    companion object {
        const val DEFAULT_DECREASE_COOLDOWN_MS = 250L
        const val DEFAULT_HEALTHY_HOLD_MS = 2_000L
        const val DEFAULT_INCREASE_INTERVAL_MS = 1_500L

        private const val UNSET_TIME = -1L
        private const val SEVERE_QUEUE_DEPTH = 3
        private const val MODERATE_QUEUE_DEPTH = 2
        private const val SEVERE_DROP_FACTOR = 0.65
        private const val MODERATE_DROP_FACTOR = 0.80
        private const val EWMA_OLD_WEIGHT = 0.70
        private const val EWMA_NEW_WEIGHT = 0.30
        private const val RTT_RISE_DELTA_MS = 2.0
        private const val RTT_SEVERE_MULT = 2.5
        private const val RTT_SEVERE_MARGIN_MS = 60.0
        private const val RTT_MODERATE_MULT = 1.6
        private const val RTT_MODERATE_MARGIN_MS = 25.0
        private const val INCREASE_FRACTION = 0.08
        private const val MIN_INCREASE_STEP_BPS = 250_000
        private const val MAX_INCREASE_STEP_BPS = 1_000_000
    }
}
