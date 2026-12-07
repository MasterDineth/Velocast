package com.mastersoft.velocast.integration

import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.CodecConfig
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.DeviceInfo
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.LaunchMode
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.protocol.VideoSize
import com.mastersoft.velocast.server.InjectorSink
import com.mastersoft.velocast.server.InputInjector
import com.mastersoft.velocast.server.LogLevel
import com.mastersoft.velocast.server.Logger
import com.mastersoft.velocast.server.MediaPipeline
import com.mastersoft.velocast.server.PeerBackoffTracker
import com.mastersoft.velocast.server.ServerClock
import com.mastersoft.velocast.server.SessionEnvironment
import com.mastersoft.velocast.server.SessionFrameSink
import com.mastersoft.velocast.server.SessionGuard
import com.mastersoft.velocast.server.TcpPeerSocket
import com.mastersoft.velocast.server.TcpServerAcceptor
import java.io.Closeable
import java.net.InetAddress
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Monotonic JVM [ServerClock] without Android framework dependencies. */
object JvmServerClock : ServerClock {
    private const val NANOS_PER_MILLI = 1_000_000L
    private const val NANOS_PER_MICRO = 1_000L

    override fun monotonicMillis(): Long = System.nanoTime() / NANOS_PER_MILLI
    override fun monotonicMicros(): Long = System.nanoTime() / NANOS_PER_MICRO
    override fun uptimeMillis(): Long = monotonicMillis()
    override fun wallTimeMillis(): Long = System.currentTimeMillis()
}

data class RecordedTouchEvent(
    val action: Int,
    val pointerCount: Int,
    val pointerIds: List<Int>,
    val xCoords: List<Float>,
    val yCoords: List<Float>
)

data class RecordedKeyEvent(val action: Int, val keyCode: Int, val metaState: Int)

/** Thread-safe [InjectorSink] recording every touch, key, and device action injected on server. */
class RecordingInjectorSink : InjectorSink {
    val touchEvents = CopyOnWriteArrayList<RecordedTouchEvent>()
    val keyEvents = CopyOnWriteArrayList<RecordedKeyEvent>()
    val actions = CopyOnWriteArrayList<String>()

    override fun injectTouch(
        downTimeMs: Long,
        eventTimeMs: Long,
        action: Int,
        pointerCount: Int,
        pointerIds: IntArray,
        xCoords: FloatArray,
        yCoords: FloatArray
    ) {
        touchEvents.add(
            RecordedTouchEvent(
                action = action,
                pointerCount = pointerCount,
                pointerIds = pointerIds.take(pointerCount),
                xCoords = xCoords.take(pointerCount),
                yCoords = yCoords.take(pointerCount)
            )
        )
    }

    override fun injectKey(downTimeMs: Long, eventTimeMs: Long, action: Int, keyCode: Int) {
        injectKey(downTimeMs, eventTimeMs, action, keyCode, 0)
    }

    override fun injectKey(
        downTimeMs: Long,
        eventTimeMs: Long,
        action: Int,
        keyCode: Int,
        metaState: Int
    ) {
        keyEvents.add(RecordedKeyEvent(action, keyCode, metaState))
    }

    override fun expandNotificationShade() {
        actions.add("EXPAND_SHADE")
    }

    override fun collapseNotificationShade() {
        actions.add("COLLAPSE_SHADE")
    }

    override fun toggleScreenRotation() {
        actions.add("TOGGLE_ROTATION")
    }

    fun totalInjectedCount(): Int = touchEvents.size + keyEvents.size + actions.size
}

/**
 * Fake H.264 capture pipeline pushing synthetic SPS/PPS + IDR/P-frame payloads into the real
 * [SessionFrameSink] so integration tests exercise [FrameQueue], priority control lanes, and
 * on-demand IDR recovery without `MediaCodec` or `SurfaceControl`.
 */
class FakeCaptureMediaPipeline(
    private val initialDisplay: DisplayGeometry,
    val sink: SessionFrameSink,
    private val clock: ServerClock,
    private val frameIntervalMs: Long = DEFAULT_FRAME_INTERVAL_MS,
    private val framePayloadBytes: Int = DEFAULT_FRAME_BYTES
) : MediaPipeline {
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val keyframePending = AtomicBoolean(true)
    private val pendingSimulatedDrops = AtomicInteger(0)

    val framesProduced = AtomicLong(0L)
    val keyframesEmitted = AtomicLong(0L)
    val keyframesRequested = AtomicLong(0L)

    private var workerThread: Thread? = null

    override fun start() {
        if (!running.compareAndSet(false, true)) return
        val videoSize = VideoSize(initialDisplay.width, initialDisplay.height, initialDisplay)
        val codecConfig = CodecConfig(Codec.H264, SYNTHETIC_H264_CSD)
        sink.beginStreamGeneration(videoSize, codecConfig, isReset = false)
        keyframePending.set(true)
        workerThread = Thread({ runProducerLoop() }, "velocast-fake-capture").apply {
            isDaemon = true
            start()
        }
    }

    override fun pause() {
        paused.set(true)
        sink.clearMediaQueue()
    }

    override fun resume() {
        paused.set(false)
        requestKeyframe()
    }

    override fun requestKeyframe() {
        keyframesRequested.incrementAndGet()
        keyframePending.set(true)
    }

    override fun reconfigure(bitrateBps: Int, fps: Int, scale: Float) {
        requestKeyframe()
    }

    fun simulateDroppedFrames(count: Int) {
        pendingSimulatedDrops.addAndGet(count)
        sink.enqueuePriority(Status(StatusKind.DROPPED_FRAMES, count))
    }

    private fun runProducerLoop() {
        var ptsUs = 0L
        while (running.get() && !closed.get()) {
            if (!paused.get()) {
                val drops = pendingSimulatedDrops.getAndSet(0)
                if (drops > 0) {
                    ptsUs += drops * frameIntervalMs * MICROS_PER_MILLI
                } else {
                    emitOneFrame(ptsUs)
                    ptsUs += frameIntervalMs * MICROS_PER_MILLI
                }
            }
            try {
                Thread.sleep(frameIntervalMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun emitOneFrame(ptsUs: Long) {
        val isKey = keyframePending.getAndSet(false) ||
            (framesProduced.get() % IDR_INTERVAL_FRAMES == 0L)
        val slot = sink.acquireVideoSlot(framePayloadBytes)
        val headerPrefix = if (isKey) IDR_PREFIX else P_FRAME_PREFIX
        headerPrefix.copyInto(slot.buffer, ProtocolV2.FRAME_HEADER_SIZE)
        slot.payloadLength = framePayloadBytes
        slot.flags = if (isKey) FrameFlags.KEYFRAME else 0
        slot.ptsUs = ptsUs
        slot.captureUs = clock.monotonicMicros()
        sink.enqueueVideo(slot)
        framesProduced.incrementAndGet()
        if (isKey) {
            keyframesEmitted.incrementAndGet()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        running.set(false)
        workerThread?.interrupt()
    }

    private companion object {
        const val DEFAULT_FRAME_INTERVAL_MS = 16L
        const val DEFAULT_FRAME_BYTES = 2048
        const val MICROS_PER_MILLI = 1_000L
        const val IDR_INTERVAL_FRAMES = 300L
        val SYNTHETIC_H264_CSD = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E,
            0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()
        )
        val IDR_PREFIX = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65)
        val P_FRAME_PREFIX = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41)
    }
}

/**
 * Self-contained loopback server running real [TcpServerAcceptor], [SessionGuard], [ServerSession],
 * and [FakeCaptureMediaPipeline] for integration and security tests.
 */
class IntegrationServerHarness(
    secret: ByteArray,
    handshakeTimeoutMs: Long = DEFAULT_HANDSHAKE_TIMEOUT_MS,
    sessionIdleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    sendBufferBytes: Int = TcpPeerSocket.DEFAULT_SEND_BUFFER_BYTES,
    frameIntervalMs: Long = DEFAULT_FRAME_INTERVAL_MS,
    framePayloadBytes: Int = DEFAULT_FRAME_BYTES,
    backoffBaseMs: Long = PeerBackoffTracker.DEFAULT_BASE_BACKOFF_MS,
    clock: ServerClock = JvmServerClock
) : Closeable {
    val logger = Logger(minLevel = LogLevel.WARN, stderr = null)
    val authenticator = HkdfAuthenticator(secret)
    val injectorSink = RecordingInjectorSink()
    val backoffTracker = PeerBackoffTracker(clock, baseBackoffMs = backoffBaseMs)
    val activePipeline = AtomicReference<FakeCaptureMediaPipeline?>()
    val lastPipeline = AtomicReference<FakeCaptureMediaPipeline?>()

    private val acceptor = TcpServerAcceptor(
        bindAddress = InetAddress.getLoopbackAddress(),
        port = 0,
        logger = logger,
        sendBufferBytes = sendBufferBytes
    )

    private val environment = object : SessionEnvironment {
        override val capabilities: Int =
            Features.SECURE_CHANNEL or Features.TEXT_INPUT or Features.CLIPBOARD

        override fun queryDeviceInfo(): DeviceInfo = DeviceInfo(
            sdkInt = ANDROID_API_36,
            launchMode = LaunchMode.SHELL,
            display = DisplayGeometry(DISPLAY_WIDTH, DISPLAY_HEIGHT, 0),
            manufacturer = "VeloCast",
            model = "LoopbackHarness"
        )

        override fun createInjector(display: DisplayGeometry): InputInjector = InputInjector(
            displayWidth = display.width,
            displayHeight = display.height,
            sink = injectorSink,
            clock = clock,
            logger = logger
        )

        override fun createMediaPipeline(
            display: DisplayGeometry,
            sink: SessionFrameSink,
            negotiatedFeatures: Int,
            onGeometryChanged: (DisplayGeometry) -> Unit
        ): MediaPipeline = FakeCaptureMediaPipeline(
            initialDisplay = display,
            sink = sink,
            clock = clock,
            frameIntervalMs = frameIntervalMs,
            framePayloadBytes = framePayloadBytes
        ).also {
            activePipeline.set(it)
            lastPipeline.set(it)
        }
    }

    val guard = SessionGuard(
        acceptor = acceptor,
        authenticator = authenticator,
        environment = environment,
        clock = clock,
        logger = logger,
        handshakeTimeoutMs = handshakeTimeoutMs,
        sessionIdleTimeoutMs = sessionIdleTimeoutMs,
        backoffTracker = backoffTracker,
        random = SecureRandom()
    )

    private val acceptThread = Thread({ guard.runAcceptLoop() }, "velocast-harness-guard").apply {
        isDaemon = true
        start()
    }

    val port: Int
        get() = acceptor.localPort

    fun sendDeviceAction(action: DeviceAction) {
        injectorSink.actions.add(action.name)
    }

    override fun close() {
        guard.close()
        authenticator.close()
        acceptThread.join(JOIN_TIMEOUT_MS)
        logger.close()
    }

    private companion object {
        const val ANDROID_API_36 = 36
        const val DISPLAY_WIDTH = 1080
        const val DISPLAY_HEIGHT = 2400
        const val DEFAULT_HANDSHAKE_TIMEOUT_MS = 2_000L
        const val DEFAULT_IDLE_TIMEOUT_MS = 10_000L
        const val DEFAULT_FRAME_INTERVAL_MS = 16L
        const val DEFAULT_FRAME_BYTES = 2048
        const val JOIN_TIMEOUT_MS = 2_000L
    }
}
