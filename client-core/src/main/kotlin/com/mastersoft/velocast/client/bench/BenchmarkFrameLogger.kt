package com.mastersoft.velocast.client.bench

import com.mastersoft.velocast.client.FrameTimingCallback
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Zero-allocation preallocated primitive logger attached to `SessionMetrics.frameTimingCallback`
 * during benchmark runs (`S15`).
 */
class BenchmarkFrameLogger(
    val maxFrames: Int = DEFAULT_MAX_FRAMES,
    maxKeyframeProbes: Int = DEFAULT_MAX_KEYFRAME_PROBES,
    private val queueDepthProvider: () -> Int = { 0 },
    private val droppedFramesProvider: () -> Long = { 0L }
) : FrameTimingCallback {
    init {
        require(maxFrames > 0) { "maxFrames must be positive: $maxFrames" }
        require(maxKeyframeProbes > 0) { "maxKeyframeProbes must be positive" }
    }

    private val lock = ReentrantLock()
    internal val seq = IntArray(maxFrames)
    internal val ptsUs = LongArray(maxFrames)
    internal val captureUs = LongArray(maxFrames)
    internal val queueUs = LongArray(maxFrames)
    internal val decodeUs = LongArray(maxFrames)
    internal val renderUs = LongArray(maxFrames)
    internal val netUs = LongArray(maxFrames)
    internal val e2eUs = LongArray(maxFrames)
    internal val offsetUs = LongArray(maxFrames)
    internal val queueDepth = IntArray(maxFrames)
    internal val dropsTotal = LongArray(maxFrames)
    internal val isKeyframe = BooleanArray(maxFrames)
    internal val batteryTempDeciC = IntArray(maxFrames)
    internal val thermalStatus = IntArray(maxFrames)

    private val keyframeLatenciesUs = LongArray(maxKeyframeProbes)
    private var keyframeLatencyCount = 0
    private var pendingKeyframeRequestUs = -1L

    private var frameCount = 0
    private var maxObservedQueueDepth = 0
    private var initialDrops = -1L
    private var latestDrops = 0L

    @Volatile
    private var latestTelemetry: ThermalAndBatterySample = ThermalAndBatterySample.UNKNOWN
    private var startTelemetry: ThermalAndBatterySample? = null
    private var peakTempDeciC = Int.MIN_VALUE
    private var peakThermalStatus = -1
    private var peakThermalName = ThermalAndBatterySample.UNKNOWN.thermalStatusName

    val recordedFrameCount: Int
        get() = lock.withLock { frameCount }

    fun updateTelemetry(sample: ThermalAndBatterySample) {
        latestTelemetry = sample
        lock.withLock {
            if (startTelemetry == null && sample.timestampMs > 0L) {
                startTelemetry = sample
            }
            if (sample.batteryTempDeciC > peakTempDeciC) {
                peakTempDeciC = sample.batteryTempDeciC
            }
            if (sample.thermalStatus >= peakThermalStatus) {
                peakThermalStatus = sample.thermalStatus
                peakThermalName = sample.thermalStatusName
            }
        }
    }

    fun onKeyframeRequested(requestedAtUs: Long) {
        lock.withLock {
            if (pendingKeyframeRequestUs < 0L) {
                pendingKeyframeRequestUs = requestedAtUs
            }
        }
    }

    @Suppress("LongParameterList")
    override fun onFrameRendered(
        seq: Int,
        ptsUs: Long,
        captureUs: Long,
        receivedAtUs: Long,
        dequeuedForDecodeUs: Long,
        decodedAtUs: Long,
        renderedAtUs: Long,
        receiveQueueUs: Long,
        decodeUs: Long,
        renderUs: Long,
        captureToReceiveUs: Long,
        endToEndUs: Long,
        clockOffsetUs: Long,
        isKeyframe: Boolean
    ) {
        val telemetry = latestTelemetry
        val qDepth = queueDepthProvider()
        val drops = droppedFramesProvider()
        lock.withLock {
            if (initialDrops < 0L) initialDrops = drops
            latestDrops = drops
            if (qDepth > maxObservedQueueDepth) maxObservedQueueDepth = qDepth

            if (isKeyframe && pendingKeyframeRequestUs >= 0L) {
                val kfDelta = (renderedAtUs - pendingKeyframeRequestUs).coerceAtLeast(0L)
                pendingKeyframeRequestUs = -1L
                if (keyframeLatencyCount < keyframeLatenciesUs.size) {
                    keyframeLatenciesUs[keyframeLatencyCount++] = kfDelta
                }
            }

            if (frameCount < maxFrames) {
                val idx = frameCount++
                this.seq[idx] = seq
                this.ptsUs[idx] = ptsUs
                this.captureUs[idx] = captureUs
                this.queueUs[idx] = receiveQueueUs
                this.decodeUs[idx] = decodeUs
                this.renderUs[idx] = renderUs
                this.netUs[idx] = captureToReceiveUs
                this.e2eUs[idx] = endToEndUs
                this.offsetUs[idx] = clockOffsetUs
                this.queueDepth[idx] = qDepth
                this.dropsTotal[idx] = drops
                this.isKeyframe[idx] = isKeyframe
                this.batteryTempDeciC[idx] = telemetry.batteryTempDeciC
                this.thermalStatus[idx] = telemetry.thermalStatus
            }
        }
    }

    fun summarize(
        config: BenchmarkCellConfig,
        actualDurationMs: Long,
        throughputMbps: Float,
        skippedNonKeyframes: Long,
        gcStart: GcAllocationStats?,
        gcEnd: GcAllocationStats?
    ): BenchmarkCellSummary = lock.withLock {
        val count = frameCount
        val durationSecF = (actualDurationMs / MILLIS_PER_SEC_F).coerceAtLeast(MIN_DURATION_SEC_F)
        val endTel = latestTelemetry
        val startTel = startTelemetry ?: endTel
        val peakTempDeci =
            if (peakTempDeciC != Int.MIN_VALUE) peakTempDeciC else endTel.batteryTempDeciC
        val droppedDelta =
            if (initialDrops >= 0L) (latestDrops - initialDrops).coerceAtLeast(0L) else 0L
        val (validE2e, validE2eCount) = collectValidE2eLocked(count)
        val (gcDelta, blockingDelta, allocPerFrame) = computeGcSummary(gcStart, gcEnd, count)

        BenchmarkCellSummary(
            config = config,
            actualDurationMs = actualDurationMs,
            renderedFrames = count,
            achievedFps = count / durationSecF,
            throughputMbps = throughputMbps,
            medianQueueUs = percentile(queueUs, count, P50) ?: 0L,
            p95QueueUs = percentile(queueUs, count, P95) ?: 0L,
            medianDecodeUs = percentile(decodeUs, count, P50) ?: 0L,
            p95DecodeUs = percentile(decodeUs, count, P95) ?: 0L,
            medianRenderUs = percentile(renderUs, count, P50) ?: 0L,
            p95RenderUs = percentile(renderUs, count, P95) ?: 0L,
            medianE2eUs = percentile(validE2e, validE2eCount, P50),
            p95E2eUs = percentile(validE2e, validE2eCount, P95),
            p99E2eUs = percentile(validE2e, validE2eCount, P99),
            maxQueueDepth = maxObservedQueueDepth,
            droppedFrames = droppedDelta,
            skippedNonKeyframes = skippedNonKeyframes,
            medianKeyframeLatencyUs = percentile(keyframeLatenciesUs, keyframeLatencyCount, P50),
            maxKeyframeLatencyUs = maxValue(keyframeLatenciesUs, keyframeLatencyCount),
            startBatteryTempC = startTel.batteryTempC,
            endBatteryTempC = endTel.batteryTempC,
            peakBatteryTempC = peakTempDeci / DECI_PER_UNIT,
            startThermalStatus = startTel.thermalStatusName,
            peakThermalStatus = peakThermalName,
            gcCountDelta = gcDelta,
            blockingGcCountDelta = blockingDelta,
            allocBytesPerFrame = allocPerFrame
        )
    }

    private fun collectValidE2eLocked(count: Int): Pair<LongArray, Int> {
        val validE2e = LongArray(count)
        var validCount = 0
        for (i in 0 until count) {
            if (e2eUs[i] >= 0L) {
                validE2e[validCount++] = e2eUs[i]
            }
        }
        return validE2e to validCount
    }

    private fun computeGcSummary(
        gcStart: GcAllocationStats?,
        gcEnd: GcAllocationStats?,
        count: Int
    ): Triple<Long, Long, Long> {
        if (gcStart == null || gcEnd == null) return Triple(0L, 0L, 0L)
        val gcDelta = (gcEnd.gcCount - gcStart.gcCount).coerceAtLeast(0L)
        val blockingDelta = (gcEnd.blockingGcCount - gcStart.blockingGcCount).coerceAtLeast(0L)
        val allocPerFrame = if (count > 0) {
            (gcEnd.allocBytes - gcStart.allocBytes).coerceAtLeast(0L) / count.toLong()
        } else {
            0L
        }
        return Triple(gcDelta, blockingDelta, allocPerFrame)
    }

    internal inline fun forEachRecordedFrame(block: (index: Int) -> Unit) {
        val count = lock.withLock { frameCount }
        for (i in 0 until count) {
            block(i)
        }
    }

    private fun percentile(source: LongArray, count: Int, percent: Int): Long? {
        if (count <= 0) return null
        val sorted = source.copyOfRange(0, count)
        sorted.sort()
        val index = ((count - 1) * percent) / PERCENT_SCALE
        return sorted[index]
    }

    private fun maxValue(source: LongArray, count: Int): Long? {
        if (count <= 0) return null
        var best = source[0]
        for (i in 1 until count) {
            if (source[i] > best) best = source[i]
        }
        return best
    }

    companion object {
        const val DEFAULT_MAX_FRAMES = 10_800
        const val DEFAULT_MAX_KEYFRAME_PROBES = 64
        private const val P50 = 50
        private const val P95 = 95
        private const val P99 = 99
        private const val PERCENT_SCALE = 100
        private const val MILLIS_PER_SEC_F = 1_000f
        private const val MIN_DURATION_SEC_F = 0.001f
        private const val DECI_PER_UNIT = 10f
    }
}
