package com.mastersoft.velocast.client

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.channels.Channel

/**
 * Bounded audio jitter buffer with a hard latency cap (`S18B`).
 *
 * Drops stale frames (exceeding [maxLatencyUs] by receive age or PTS span) and oldest overflow
 * frames rather than letting playback drift behind the live video stream. Every dropped frame has
 * [ReceivedFrame.release] invoked immediately.
 */
class AudioJitterBuffer(
    val capacity: Int = DEFAULT_CAPACITY,
    val maxLatencyUs: Long = DEFAULT_MAX_LATENCY_US,
    private val clock: SessionClock = SystemSessionClock
) {
    private val lock = ReentrantLock()
    private val ring = arrayOfNulls<ReceivedFrame>(capacity)
    private var head = 0
    private var count = 0
    private var closed = false
    private val signal = Channel<Unit>(Channel.CONFLATED)

    private var droppedStale = 0L
    private var droppedOverflow = 0L

    init {
        require(capacity > 0) { "capacity must be positive: $capacity" }
        require(maxLatencyUs > 0L) { "maxLatencyUs must be positive: $maxLatencyUs" }
    }

    val size: Int
        get() = lock.withLock { count }

    val droppedStaleFrames: Long
        get() = lock.withLock { droppedStale }

    val droppedOverflowFrames: Long
        get() = lock.withLock { droppedOverflow }

    /** Enqueues an inbound Opus [frame] without blocking. */
    fun enqueue(frame: ReceivedFrame) {
        val nowUs = clock.monotonicMicros()
        if (frame.receivedAtUs <= 0L) {
            frame.receivedAtUs = nowUs
        }
        val accepted = lock.withLock {
            if (closed) {
                false
            } else {
                if (frame.isReset) {
                    clearLocked()
                }
                evictStaleLocked(nowUs, frame.ptsUs)
                if (count >= capacity) {
                    popOldestLocked()?.release()
                    droppedOverflow++
                }
                val tail = (head + count) % capacity
                ring[tail] = frame
                count++
                true
            }
        }
        if (accepted) {
            signal.trySend(Unit)
        } else {
            frame.release()
        }
    }

    /** Polls the next fresh frame, dropping any stale queued frames first. */
    fun poll(): ReceivedFrame? {
        val nowUs = clock.monotonicMicros()
        return lock.withLock {
            evictStaleByAgeLocked(nowUs)
            popOldestLocked()
        }
    }

    /** Suspends until a fresh frame is available or this buffer is closed. */
    suspend fun receiveNext(): ReceivedFrame? {
        var next = poll()
        while (next == null) {
            val open = signal.receiveCatching().isSuccess
            if (!open) break
            next = poll()
        }
        return next
    }

    /** Drops and releases all queued frames. */
    fun clear() {
        lock.withLock {
            clearLocked()
        }
    }

    /** Closes the buffer, releases all queued frames, and unblocks any suspended consumer. */
    fun close() {
        lock.withLock {
            if (closed) return
            closed = true
            clearLocked()
        }
        signal.close()
    }

    private fun evictStaleLocked(nowUs: Long, incomingPtsUs: Long) {
        evictStaleByAgeLocked(nowUs)
        while (count > 0 && isPtsSpanExceededLocked(incomingPtsUs)) {
            popOldestLocked()?.release()
            droppedStale++
        }
    }

    private fun evictStaleByAgeLocked(nowUs: Long) {
        while (count > 0 && isAgeExceededLocked(nowUs)) {
            popOldestLocked()?.release()
            droppedStale++
        }
    }

    private fun isPtsSpanExceededLocked(incomingPtsUs: Long): Boolean {
        val oldest = ring[head] ?: return false
        return incomingPtsUs - oldest.ptsUs > maxLatencyUs
    }

    private fun isAgeExceededLocked(nowUs: Long): Boolean {
        val oldest = ring[head] ?: return false
        return nowUs - oldest.receivedAtUs > maxLatencyUs
    }

    private fun popOldestLocked(): ReceivedFrame? {
        if (count == 0) return null
        val frame = ring[head]
        ring[head] = null
        head = (head + 1) % capacity
        count--
        return frame
    }

    private fun clearLocked() {
        while (count > 0) {
            popOldestLocked()?.release()
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 8
        const val DEFAULT_MAX_LATENCY_US = 120_000L
    }
}
