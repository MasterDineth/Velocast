package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.SecretRedactor
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Per-frame pipeline stage durations in microseconds (PERF-08). */
data class FrameStageTimings(
    val seq: Int,
    val ptsUs: Long,
    val captureUs: Long,
    val receiveQueueUs: Long,
    val decodeUs: Long,
    val renderUs: Long,
    val captureToReceiveUs: Long?,
    val endToEndUs: Long?,
    val clockOffsetUs: Long?,
    val renderedAtMs: Long
)

/**
 * Zero-allocation primitive callback invoked on each rendered frame (`S15`).
 *
 * [captureToReceiveUs] and [endToEndUs] are `-1L` when clock sync is not yet established, and
 * [clockOffsetUs] is [Long.MIN_VALUE] when unset.
 */
fun interface FrameTimingCallback {
    @Suppress("LongParameterList")
    fun onFrameRendered(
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
    )
}

/** Structured event stored in [DiagnosticsRingBuffer] for the diagnostics screen. */
data class DiagnosticsLogEntry(val timestampMs: Long, val category: String, val message: String)

/** Immutable metrics snapshot exposed via [SessionMetrics.state]. */
data class SessionMetricsSnapshot(
    val latestFrame: FrameStageTimings? = null,
    val medianReceiveQueueUs: Long = 0L,
    val medianDecodeUs: Long = 0L,
    val medianRenderUs: Long = 0L,
    val medianEndToEndUs: Long? = null,
    val p95EndToEndUs: Long? = null,
    val clockOffsetUs: Long? = null,
    val minRttUs: Long? = null,
    val latestRttUs: Long? = null,
    val renderedFrames: Long = 0L,
    val droppedFrames: Long = 0L,
    val skippedNonKeyframes: Long = 0L,
    val keyframeRequestsSent: Long = 0L,
    val codecRecoveries: Long = 0L,
    val fps: Float = 0f,
    val throughputMbps: Float = 0f,
    val dataChannelMode: DataChannelMode? = null,
    val dataChannelReason: String? = null
)

/** Fixed-capacity circular diagnostics log buffer safe for concurrent writers/readers. */
class DiagnosticsRingBuffer(
    val capacity: Int = DEFAULT_CAPACITY,
    val redactor: SecretRedactor = SecretRedactor()
) {
    init {
        require(capacity > 0) { "capacity must be positive: $capacity" }
    }

    private val lock = ReentrantLock()
    private val entries = arrayOfNulls<DiagnosticsLogEntry>(capacity)
    private var head = 0
    private var count = 0

    fun append(timestampMs: Long, category: String, message: String) {
        val safeMessage = redactor.redact(message)
        lock.withLock {
            entries[head] = DiagnosticsLogEntry(timestampMs, category, safeMessage)
            head = (head + 1) % capacity
            if (count < capacity) count++
        }
    }

    fun snapshot(): List<DiagnosticsLogEntry> = lock.withLock {
        val result = ArrayList<DiagnosticsLogEntry>(count)
        val start = if (count < capacity) 0 else head
        for (i in 0 until count) {
            entries[(start + i) % capacity]?.let { result.add(it) }
        }
        result
    }

    fun clear() {
        lock.withLock {
            entries.fill(null)
            head = 0
            count = 0
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 256
    }
}

/**
 * Computes per-frame stage timings (`receiveQueueUs`, `decodeUs`, `renderUs`, and `endToEndUs`
 * using the min-RTT clock offset estimate from `PING`/`PONG`), exposing them via [state], zero-alloc
 * [frameTimingCallback], and [DiagnosticsRingBuffer] (PERF-08, S15).
 */
class SessionMetrics(
    private val clock: SessionClock = SystemSessionClock,
    logCapacity: Int = DiagnosticsRingBuffer.DEFAULT_CAPACITY
) {
    private class PingSample(var rttUs: Long = Long.MAX_VALUE, var offsetUs: Long = 0L)

    private class RollingLongWindow(private val capacity: Int) {
        private val values = LongArray(capacity)
        private val scratch = LongArray(capacity)
        private var head = 0
        private var count = 0

        fun add(value: Long) {
            values[head] = value
            head = (head + 1) % capacity
            if (count < capacity) count++
        }

        fun clear() {
            head = 0
            count = 0
        }

        fun percentile(percent: Int): Long? {
            if (count == 0) return null
            for (i in 0 until count) {
                scratch[i] = values[i]
            }
            scratch.sort(0, count)
            val index = ((count - 1) * percent) / PERCENT_SCALE
            return scratch[index]
        }
    }

    private class FpsWindow(private val capacity: Int, private val millisPerSec: Float) {
        private val samples = LongArray(capacity)
        private var head = 0
        private var count = 0
        var currentFps: Float = 0f
            private set

        fun record(renderedAtMs: Long) {
            samples[head] = renderedAtMs
            head = (head + 1) % capacity
            if (count < capacity) count++
            if (count >= 2) {
                val oldestIdx = if (count < capacity) 0 else head
                val spanMs = (renderedAtMs - samples[oldestIdx]).coerceAtLeast(1L)
                currentFps = ((count - 1) * millisPerSec) / spanMs.toFloat()
            }
        }

        fun clear() {
            head = 0
            count = 0
            currentFps = 0f
        }
    }

    private class ThroughputWindow(private val capacity: Int, private val windowMs: Long) {
        private val timestamps = LongArray(capacity)
        private val bytes = IntArray(capacity)
        private var head = 0
        private var tail = 0
        private var count = 0
        private var totalBytes = 0L
        var currentMbps: Float = 0f
            private set

        fun record(nowMs: Long, byteCount: Int) {
            pruneExpired(nowMs)
            if (count == capacity) {
                totalBytes -= bytes[tail]
                tail = (tail + 1) % capacity
                count--
            }
            timestamps[head] = nowMs
            bytes[head] = byteCount
            head = (head + 1) % capacity
            count++
            totalBytes += byteCount
            currentMbps = (totalBytes * BITS_PER_BYTE_F) / BITS_PER_MEGABIT_F
        }

        fun clear() {
            head = 0
            tail = 0
            count = 0
            totalBytes = 0L
            currentMbps = 0f
        }

        private fun pruneExpired(nowMs: Long) {
            while (count > 0 && nowMs - timestamps[tail] > windowMs) {
                totalBytes -= bytes[tail]
                tail = (tail + 1) % capacity
                count--
            }
        }
    }

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class LazyMetricsStateFlow(
        private val lock: ReentrantLock,
        private val snapshotBuilder: () -> SessionMetricsSnapshot
    ) : StateFlow<SessionMetricsSnapshot> {
        private val delegate = MutableStateFlow(SessionMetricsSnapshot())

        @Volatile
        private var dirty = false

        val hasSubscribers: Boolean
            get() = delegate.subscriptionCount.value > 0

        override val replayCache: List<SessionMetricsSnapshot>
            get() = delegate.replayCache

        override val value: SessionMetricsSnapshot
            get() = if (!dirty) {
                delegate.value
            } else {
                lock.withLock {
                    if (dirty) {
                        val snap = snapshotBuilder()
                        delegate.value = snap
                        dirty = false
                    }
                    delegate.value
                }
            }

        override suspend fun collect(collector: FlowCollector<SessionMetricsSnapshot>): Nothing {
            value
            delegate.collect(collector)
        }

        fun markDirtyAndMaybePublish(force: Boolean) {
            dirty = true
            if (force && hasSubscribers) {
                val snap = snapshotBuilder()
                delegate.value = snap
                dirty = false
            }
        }
    }

    private class MetricsState(private val lock: ReentrantLock) {
        val pingSamples = Array(PING_WINDOW_SIZE) { PingSample() }
        var pingCursor = 0
        var pingCount = 0
        var hasClockSync = false
        var bestClockOffsetUs = 0L
        var minRttUs = -1L
        var latestRttUs = -1L

        val receiveQueueWindow = RollingLongWindow(STAGE_WINDOW_SIZE)
        val decodeWindow = RollingLongWindow(STAGE_WINDOW_SIZE)
        val renderWindow = RollingLongWindow(STAGE_WINDOW_SIZE)
        val endToEndWindow = RollingLongWindow(STAGE_WINDOW_SIZE)
        val fpsWindow = FpsWindow(FPS_WINDOW_SIZE, MILLIS_PER_SEC_F)
        val throughputWindow = ThroughputWindow(THROUGHPUT_WINDOW_SIZE, THROUGHPUT_WINDOW_MS)

        var hasLatestFrame = false
        var latestSeq = 0
        var latestPtsUs = 0L
        var latestCaptureUs = 0L
        var latestReceiveQueueUs = 0L
        var latestDecodeUs = 0L
        var latestRenderUs = 0L
        var latestCaptureToReceiveUs = -1L
        var latestEndToEndUs = -1L
        var latestClockOffsetUs = Long.MIN_VALUE
        var latestRenderedAtMs = 0L

        var renderedFrames = 0L
        var droppedFrames = 0L
        var skippedNonKeyframes = 0L
        var keyframeRequestsSent = 0L
        var codecRecoveries = 0L
        var dataChannelMode: DataChannelMode? = null
        var dataChannelReason: String? = null
        var lastPublishedMs = Long.MIN_VALUE
        var lastHighLatencyLogMs = Long.MIN_VALUE

        val flow = LazyMetricsStateFlow(lock) { buildSnapshotLocked() }

        fun publishLocked(nowMs: Long, force: Boolean) {
            val due = force ||
                lastPublishedMs == Long.MIN_VALUE ||
                (nowMs - lastPublishedMs) >= PUBLISH_THROTTLE_MS
            if (due) {
                lastPublishedMs = nowMs
            }
            flow.markDirtyAndMaybePublish(due)
        }

        @Suppress("LongParameterList")
        fun updateRenderedStatsLocked(
            seq: Int,
            ptsUs: Long,
            captureUs: Long,
            receiveQueueUs: Long,
            decodeUs: Long,
            renderUs: Long,
            captureToReceiveUs: Long,
            endToEndUs: Long,
            offsetValue: Long,
            renderedAtMs: Long,
            shouldLogFrame: Boolean
        ): Boolean {
            var logFrame = shouldLogFrame
            receiveQueueWindow.add(receiveQueueUs)
            decodeWindow.add(decodeUs)
            renderWindow.add(renderUs)
            if (endToEndUs >= 0L) {
                endToEndWindow.add(endToEndUs)
                val elapsedOk = lastHighLatencyLogMs == Long.MIN_VALUE ||
                    renderedAtMs - lastHighLatencyLogMs >= HIGH_LATENCY_LOG_INTERVAL_MS
                if (endToEndUs > HIGH_LATENCY_LOG_US && elapsedOk) {
                    lastHighLatencyLogMs = renderedAtMs
                    logFrame = true
                }
            }
            fpsWindow.record(renderedAtMs)
            val isFirstFrame = renderedFrames == 0L
            renderedFrames++
            hasLatestFrame = true
            latestSeq = seq
            latestPtsUs = ptsUs
            latestCaptureUs = captureUs
            latestReceiveQueueUs = receiveQueueUs
            latestDecodeUs = decodeUs
            latestRenderUs = renderUs
            latestCaptureToReceiveUs = captureToReceiveUs
            latestEndToEndUs = endToEndUs
            latestClockOffsetUs = offsetValue
            latestRenderedAtMs = renderedAtMs
            publishLocked(renderedAtMs, force = isFirstFrame)
            return logFrame
        }

        private fun buildSnapshotLocked(): SessionMetricsSnapshot {
            val frame = if (hasLatestFrame) {
                FrameStageTimings(
                    seq = latestSeq,
                    ptsUs = latestPtsUs,
                    captureUs = latestCaptureUs,
                    receiveQueueUs = latestReceiveQueueUs,
                    decodeUs = latestDecodeUs,
                    renderUs = latestRenderUs,
                    captureToReceiveUs = latestCaptureToReceiveUs.takeIf { it >= 0L },
                    endToEndUs = latestEndToEndUs.takeIf { it >= 0L },
                    clockOffsetUs = latestClockOffsetUs.takeIf { it != Long.MIN_VALUE },
                    renderedAtMs = latestRenderedAtMs
                )
            } else {
                null
            }
            return SessionMetricsSnapshot(
                latestFrame = frame,
                medianReceiveQueueUs = receiveQueueWindow.percentile(MEDIAN_PERCENT) ?: 0L,
                medianDecodeUs = decodeWindow.percentile(MEDIAN_PERCENT) ?: 0L,
                medianRenderUs = renderWindow.percentile(MEDIAN_PERCENT) ?: 0L,
                medianEndToEndUs = endToEndWindow.percentile(MEDIAN_PERCENT),
                p95EndToEndUs = endToEndWindow.percentile(P95_PERCENT),
                clockOffsetUs = if (hasClockSync) bestClockOffsetUs else null,
                minRttUs = minRttUs.takeIf { it >= 0L },
                latestRttUs = latestRttUs.takeIf { it >= 0L },
                renderedFrames = renderedFrames,
                droppedFrames = droppedFrames,
                skippedNonKeyframes = skippedNonKeyframes,
                keyframeRequestsSent = keyframeRequestsSent,
                codecRecoveries = codecRecoveries,
                fps = fpsWindow.currentFps,
                throughputMbps = throughputWindow.currentMbps,
                dataChannelMode = dataChannelMode,
                dataChannelReason = dataChannelReason
            )
        }
    }

    private val lock = ReentrantLock()
    private val metrics = MetricsState(lock)
    val state: StateFlow<SessionMetricsSnapshot> = metrics.flow
    val diagnosticsLog = DiagnosticsRingBuffer(logCapacity)

    @Volatile
    var frameTimingCallback: FrameTimingCallback? = null

    @Volatile
    var keyframeRequestCallback: ((Long) -> Unit)? = null

    fun recordPong(t0Us: Long, t1Us: Long, serverUs: Long) {
        val rttUs = (t1Us - t0Us).coerceAtLeast(0L)
        val offsetUs = serverUs - (t0Us + t1Us) / 2L
        var improvedSync = false
        val nowMs = clock.monotonicMillis()

        lock.withLock {
            val sample = metrics.pingSamples[metrics.pingCursor]
            sample.rttUs = rttUs
            sample.offsetUs = offsetUs
            metrics.pingCursor = (metrics.pingCursor + 1) % PING_WINDOW_SIZE
            if (metrics.pingCount < PING_WINDOW_SIZE) metrics.pingCount++

            var bestIdx = 0
            var bestRtt = Long.MAX_VALUE
            for (i in 0 until metrics.pingCount) {
                if (metrics.pingSamples[i].rttUs < bestRtt) {
                    bestRtt = metrics.pingSamples[i].rttUs
                    bestIdx = i
                }
            }
            val prevMin = metrics.minRttUs
            metrics.hasClockSync = true
            metrics.minRttUs = bestRtt
            metrics.latestRttUs = rttUs
            metrics.bestClockOffsetUs = metrics.pingSamples[bestIdx].offsetUs
            improvedSync = prevMin < 0L || rttUs <= prevMin
            metrics.publishLocked(nowMs, force = true)
        }
        if (improvedSync) {
            diagnosticsLog.append(
                nowMs,
                CATEGORY_CLOCK_SYNC,
                "minRttUs=$rttUs offsetUs=$offsetUs"
            )
        }
    }

    fun recordVideoFrameReceived(payloadLength: Int) {
        if (payloadLength <= 0) return
        val nowMs = clock.monotonicMillis()
        lock.withLock {
            metrics.throughputWindow.record(nowMs, payloadLength)
            metrics.publishLocked(nowMs, force = false)
        }
    }

    @Suppress("LongParameterList")
    fun recordFrameRendered(
        seq: Int,
        ptsUs: Long,
        captureUs: Long,
        receivedAtUs: Long,
        dequeuedForDecodeUs: Long,
        decodedAtUs: Long,
        renderedAtUs: Long,
        isKeyframe: Boolean = false
    ) {
        val receiveQueueUs = (dequeuedForDecodeUs - receivedAtUs).coerceAtLeast(0L)
        val decodeUs = (decodedAtUs - dequeuedForDecodeUs).coerceAtLeast(0L)
        val renderUs = (renderedAtUs - decodedAtUs).coerceAtLeast(0L)
        val renderedAtMs = renderedAtUs / MICROS_PER_MILLI

        var captureToReceiveUs = -1L
        var endToEndUs = -1L
        var offsetValue = Long.MIN_VALUE
        var shouldLogFrame = seq % LOG_EVERY_N_FRAMES == 0

        lock.withLock {
            val offset = metrics.bestClockOffsetUs
            if (metrics.hasClockSync && captureUs > 0L) {
                captureToReceiveUs = (receivedAtUs - (captureUs - offset)).coerceAtLeast(0L)
                endToEndUs = (renderedAtUs - (captureUs - offset)).coerceAtLeast(0L)
            }
            if (metrics.hasClockSync) offsetValue = offset
            shouldLogFrame = metrics.updateRenderedStatsLocked(
                seq = seq,
                ptsUs = ptsUs,
                captureUs = captureUs,
                receiveQueueUs = receiveQueueUs,
                decodeUs = decodeUs,
                renderUs = renderUs,
                captureToReceiveUs = captureToReceiveUs,
                endToEndUs = endToEndUs,
                offsetValue = offsetValue,
                renderedAtMs = renderedAtMs,
                shouldLogFrame = shouldLogFrame
            )
        }

        frameTimingCallback?.onFrameRendered(
            seq = seq,
            ptsUs = ptsUs,
            captureUs = captureUs,
            receivedAtUs = receivedAtUs,
            dequeuedForDecodeUs = dequeuedForDecodeUs,
            decodedAtUs = decodedAtUs,
            renderedAtUs = renderedAtUs,
            receiveQueueUs = receiveQueueUs,
            decodeUs = decodeUs,
            renderUs = renderUs,
            captureToReceiveUs = captureToReceiveUs,
            endToEndUs = endToEndUs,
            clockOffsetUs = offsetValue,
            isKeyframe = isKeyframe
        )

        if (shouldLogFrame) {
            diagnosticsLog.append(
                renderedAtMs,
                CATEGORY_FRAME,
                "seq=$seq queueUs=$receiveQueueUs decUs=$decodeUs " +
                    "renUs=$renderUs e2eUs=$endToEndUs"
            )
        }
    }

    fun recordQueueDrop(count: Long = 1L) {
        val nowMs = clock.monotonicMillis()
        val total = lock.withLock {
            metrics.droppedFrames += count
            metrics.publishLocked(nowMs, force = true)
            metrics.droppedFrames
        }
        diagnosticsLog.append(nowMs, CATEGORY_QUEUE_DROP, "droppedTotal=$total")
    }

    fun recordSkippedNonKeyframe(count: Long = 1L) {
        val nowMs = clock.monotonicMillis()
        lock.withLock {
            metrics.skippedNonKeyframes += count
            metrics.publishLocked(nowMs, force = false)
        }
    }

    fun recordKeyframeRequest(reason: String) {
        val nowUs = clock.monotonicMicros()
        val nowMs = nowUs / MICROS_PER_MILLI
        keyframeRequestCallback?.invoke(nowUs)
        val total = lock.withLock {
            metrics.keyframeRequestsSent++
            metrics.publishLocked(nowMs, force = true)
            metrics.keyframeRequestsSent
        }
        diagnosticsLog.append(nowMs, CATEGORY_KEYFRAME_REQ, "total=$total reason=$reason")
    }

    fun recordCodecRecovery(reason: String) {
        val nowMs = clock.monotonicMillis()
        val total = lock.withLock {
            metrics.codecRecoveries++
            metrics.publishLocked(nowMs, force = true)
            metrics.codecRecoveries
        }
        diagnosticsLog.append(nowMs, CATEGORY_DECODER_EVENT, "recovery=$total reason=$reason")
    }

    fun recordDiagnosticsEvent(category: String, message: String) {
        diagnosticsLog.append(clock.monotonicMillis(), category, message)
    }

    fun recordDataChannel(mode: DataChannelMode, reason: String? = null) {
        val nowMs = clock.monotonicMillis()
        val normalizedReason = reason?.takeIf { it.isNotBlank() }
        lock.withLock {
            metrics.dataChannelMode = mode
            metrics.dataChannelReason = normalizedReason
            metrics.publishLocked(nowMs, force = true)
        }
        diagnosticsLog.append(
            nowMs,
            CATEGORY_DATA_CHANNEL,
            "mode=$mode reason=${normalizedReason ?: "default"}"
        )
    }

    fun resetConnectionSync() {
        val nowMs = clock.monotonicMillis()
        lock.withLock {
            metrics.pingCursor = 0
            metrics.pingCount = 0
            metrics.hasClockSync = false
            metrics.bestClockOffsetUs = 0L
            metrics.minRttUs = -1L
            metrics.latestRttUs = -1L
            metrics.endToEndWindow.clear()
            metrics.publishLocked(nowMs, force = true)
        }
    }

    fun resetAll() {
        val nowMs = clock.monotonicMillis()
        lock.withLock {
            metrics.pingCursor = 0
            metrics.pingCount = 0
            metrics.hasClockSync = false
            metrics.bestClockOffsetUs = 0L
            metrics.minRttUs = -1L
            metrics.latestRttUs = -1L
            metrics.receiveQueueWindow.clear()
            metrics.decodeWindow.clear()
            metrics.renderWindow.clear()
            metrics.endToEndWindow.clear()
            metrics.fpsWindow.clear()
            metrics.throughputWindow.clear()
            metrics.hasLatestFrame = false
            metrics.latestCaptureToReceiveUs = -1L
            metrics.latestEndToEndUs = -1L
            metrics.latestClockOffsetUs = Long.MIN_VALUE
            metrics.renderedFrames = 0L
            metrics.droppedFrames = 0L
            metrics.skippedNonKeyframes = 0L
            metrics.keyframeRequestsSent = 0L
            metrics.codecRecoveries = 0L
            metrics.dataChannelMode = null
            metrics.dataChannelReason = null
            metrics.lastHighLatencyLogMs = Long.MIN_VALUE
            metrics.publishLocked(nowMs, force = true)
        }
        diagnosticsLog.clear()
    }

    private companion object {
        const val PING_WINDOW_SIZE = 16
        const val STAGE_WINDOW_SIZE = 60
        const val FPS_WINDOW_SIZE = 30
        const val THROUGHPUT_WINDOW_SIZE = 512
        const val THROUGHPUT_WINDOW_MS = 1_000L
        const val PUBLISH_THROTTLE_MS = 250L
        const val BITS_PER_BYTE_F = 8f
        const val BITS_PER_MEGABIT_F = 1_000_000f
        const val MEDIAN_PERCENT = 50
        const val P95_PERCENT = 95
        const val PERCENT_SCALE = 100
        const val MICROS_PER_MILLI = 1_000L
        const val MILLIS_PER_SEC_F = 1_000f
        const val LOG_EVERY_N_FRAMES = 60
        const val HIGH_LATENCY_LOG_US = 150_000L
        const val HIGH_LATENCY_LOG_INTERVAL_MS = 1_000L
        const val CATEGORY_CLOCK_SYNC = "CLOCK_SYNC"
        const val CATEGORY_FRAME = "FRAME"
        const val CATEGORY_QUEUE_DROP = "QUEUE_DROP"
        const val CATEGORY_KEYFRAME_REQ = "KEYFRAME_REQ"
        const val CATEGORY_DECODER_EVENT = "DECODER_EVENT"
        const val CATEGORY_DATA_CHANNEL = "DATA_CHANNEL"
    }
}
