package com.mastersoft.velocast.client

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.channels.Channel

/** Snapshot of [VideoFrameQueue] policy and recovery counters. */
data class VideoQueueStats(
    val capacity: Int,
    val enqueuedFrames: Long,
    val droppedFrames: Long,
    val skippedNonKeyframes: Long,
    val deliveredFrames: Long,
    val keyframeRequestsSent: Long,
    val waitForKeyframe: Boolean,
    val maxObservedDepth: Int
)

/**
 * Bounded `DROP_OLDEST` video frame queue (FUN-02, PERF-02).
 *
 * - Capacity defaults to [DEFAULT_CAPACITY] (6).
 * - Uses a preallocated circular array under [stateLock] + a conflated wakeup [Channel] so the
 *   steady-state hot path allocates zero bytes while keeping [enqueue] non-blocking.
 * - Whenever any frame is evicted by overflow (or an external drop/reset is reported), sets
 *   [waitForKeyframe], triggers [onRequestKeyframe], and skips non-key frames until a frame with
 *   the `KEYFRAME` flag arrives.
 * - Releases every dropped, skipped, or cleared [ReceivedFrame] back to [FrameBufferPool].
 */
class VideoFrameQueue(
    val capacity: Int = DEFAULT_CAPACITY,
    private val clock: SessionClock = SystemSessionClock,
    private val onRequestKeyframe: () -> Unit = {},
    private val onFrameDropped: (droppedTotal: Long) -> Unit = {},
    private val onFrameSkipped: (skippedTotal: Long) -> Unit = {}
) {
    init {
        require(capacity > 0) { "capacity must be positive: $capacity" }
    }

    private val stateLock = ReentrantLock()
    private val closing = AtomicBoolean(false)
    private val nextOrder = AtomicLong(0L)
    private val currentDepth = AtomicInteger(0)
    private val maxDepth = AtomicInteger(0)

    private val ring = arrayOfNulls<ReceivedFrame>(capacity)
    private var ringHead = 0
    private var ringTail = 0
    private var ringCount = 0
    private var waitingConsumers = 0
    private var waitingForKeyframe = false
    private var latestDropOrder = 0L

    private val wakeup = Channel<Unit>(Channel.CONFLATED)

    private val enqueuedCounter = AtomicLong(0L)
    private val droppedCounter = AtomicLong(0L)
    private val skippedCounter = AtomicLong(0L)
    private val deliveredCounter = AtomicLong(0L)
    private val keyframeReqCounter = AtomicLong(0L)

    val waitForKeyframe: Boolean
        get() = stateLock.withLock { waitingForKeyframe }

    val approximateDepth: Int
        get() = currentDepth.get().coerceAtLeast(0)

    fun stats(): VideoQueueStats = VideoQueueStats(
        capacity = capacity,
        enqueuedFrames = enqueuedCounter.get(),
        droppedFrames = droppedCounter.get(),
        skippedNonKeyframes = skippedCounter.get(),
        deliveredFrames = deliveredCounter.get(),
        keyframeRequestsSent = keyframeReqCounter.get(),
        waitForKeyframe = waitForKeyframe,
        maxObservedDepth = maxDepth.get()
    )

    /**
     * Enqueues [frame] without blocking or suspending. Returns `true` if accepted into the queue.
     */
    fun enqueue(frame: ReceivedFrame): Boolean {
        if (closing.get()) {
            frame.release()
            return false
        }
        if (frame.receivedAtUs == 0L) {
            frame.receivedAtUs = clock.monotonicMicros()
        }
        frame.queueOrder = nextOrder.incrementAndGet()
        enqueuedCounter.incrementAndGet()

        var accepted = false
        var evicted: ReceivedFrame? = null
        var shouldWake = false
        stateLock.withLock {
            if (!closing.get()) {
                if (ringCount == capacity) {
                    evicted = popHeadLocked()
                    evicted?.let {
                        waitingForKeyframe = true
                        if (it.queueOrder > latestDropOrder) {
                            latestDropOrder = it.queueOrder
                        }
                    }
                }
                ring[ringTail] = frame
                ringTail = (ringTail + 1) % capacity
                ringCount++
                currentDepth.set(ringCount)
                var prevMax = maxDepth.get()
                while (ringCount > prevMax && !maxDepth.compareAndSet(prevMax, ringCount)) {
                    prevMax = maxDepth.get()
                }
                accepted = true
                shouldWake = waitingConsumers > 0
            }
        }

        evicted?.let { droppedFrame ->
            droppedFrame.release()
            val dropped = droppedCounter.incrementAndGet()
            keyframeReqCounter.incrementAndGet()
            onFrameDropped(dropped)
            onRequestKeyframe()
        }
        if (!accepted) {
            frame.release()
        } else if (shouldWake) {
            wakeup.trySend(Unit)
        }
        return accepted
    }

    /**
     * Marks the queue as waiting for a keyframe (e.g., server-side sequence gap,
     * `DROPPED_FRAMES` status, or decoder `CodecException` reset) and optionally emits
     * `KEYFRAME_REQ`.
     */
    fun notifyExternalDropOrReset(sendKeyframeRequest: Boolean = true) {
        if (closing.get()) return
        stateLock.withLock {
            waitingForKeyframe = true
            latestDropOrder = nextOrder.get()
        }
        if (sendKeyframeRequest) {
            keyframeReqCounter.incrementAndGet()
            onRequestKeyframe()
        }
    }

    /**
     * Suspends until the next decodable [ReceivedFrame] is available, or returns `null` once the
     * queue is closed. Non-key frames received while [waitForKeyframe] is active are released and
     * skipped immediately. Tail-calls [receiveNextSlow] only when empty so fast-path hits allocate
     * zero coroutine objects.
     */
    suspend fun receiveNext(): ReceivedFrame? = tryPollDecodableFrame() ?: receiveNextSlow()

    /** Clears all buffered frames, releasing their pool buffers without sending `KEYFRAME_REQ`. */
    fun clear(requestKeyframeAfter: Boolean = false) {
        drainRing()
        if (requestKeyframeAfter && !closing.get()) {
            notifyExternalDropOrReset(sendKeyframeRequest = true)
        }
    }

    /** Closes the queue and releases all buffered frames. */
    fun close() {
        if (!closing.compareAndSet(false, true)) return
        wakeup.close()
        drainRing()
    }

    private fun tryPollDecodableFrame(): ReceivedFrame? {
        while (true) {
            var polled: ReceivedFrame? = null
            var deliver = false
            stateLock.withLock {
                if (ringCount > 0) {
                    val candidate = popHeadLocked()
                    currentDepth.set(ringCount)
                    polled = candidate
                    if (candidate != null) {
                        deliver = !waitingForKeyframe || candidate.isKeyframe
                        if (candidate.isKeyframe &&
                            waitingForKeyframe &&
                            candidate.queueOrder > latestDropOrder
                        ) {
                            waitingForKeyframe = false
                        }
                    }
                }
            }
            val candidate = polled ?: return null
            if (deliver) {
                deliveredCounter.incrementAndGet()
                return candidate
            }
            candidate.release()
            val skipped = skippedCounter.incrementAndGet()
            onFrameSkipped(skipped)
        }
    }

    private suspend fun receiveNextSlow(): ReceivedFrame? {
        var delivered: ReceivedFrame? = null
        var finished = false
        while (!finished) {
            var closingQueue = false
            var hasBufferedFrame = false
            stateLock.withLock {
                when {
                    ringCount > 0 -> hasBufferedFrame = true
                    closing.get() -> closingQueue = true
                    else -> waitingConsumers++
                }
            }
            when {
                closingQueue -> finished = true

                hasBufferedFrame -> {
                    delivered = tryPollDecodableFrame()
                    finished = delivered != null
                }

                else -> {
                    val signal = try {
                        wakeup.receiveCatching()
                    } finally {
                        stateLock.withLock {
                            waitingConsumers = (waitingConsumers - 1).coerceAtLeast(0)
                        }
                    }
                    delivered = tryPollDecodableFrame()
                    finished = delivered != null || signal.isClosed
                }
            }
        }
        return delivered
    }

    private fun popHeadLocked(): ReceivedFrame? {
        if (ringCount == 0) return null
        val frame = ring[ringHead]
        ring[ringHead] = null
        ringHead = (ringHead + 1) % capacity
        ringCount--
        return frame
    }

    private fun drainRing() {
        while (true) {
            val frame = stateLock.withLock {
                val popped = popHeadLocked()
                currentDepth.set(ringCount)
                popped
            } ?: break
            frame.release()
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 6
    }
}
