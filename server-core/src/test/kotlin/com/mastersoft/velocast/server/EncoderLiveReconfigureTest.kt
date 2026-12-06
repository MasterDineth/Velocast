package com.mastersoft.velocast.server

import android.media.MediaCodec
import android.view.Surface
import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.FrameReader
import com.mastersoft.velocast.protocol.FrameWriter
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Phase
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.VideoSize
import com.mastersoft.velocast.server.platform.CaptureSession
import java.io.Closeable
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EncoderLiveReconfigureTest {
    @Test
    fun `fps change applies at next idr without recreating codec or capture`() {
        val capture = FakeCaptureBackend(DisplayGeometry(1080, 2400, 0))
        val factory = FakeEncoderFactory(dynamicScaleSupported = false)
        val harness = startHarness(capture, factory)

        try {
            val codec = factory.awaitCodec(0)
            codec.emitConfig(byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0x1E))
            codec.emitFrame(ptsUs = 0L, isKey = true)
            codec.emitFrame(ptsUs = 16_667L, isKey = false)
            assertTrue(harness.awaitVideoFrames(2))

            // Request FPS change 60 -> 30 (same 1080x2400 scale).
            harness.encoder.reconfigure(bitrateBps = 6_000_000, fps = 30, scale = 1.0f)
            assertTrue(codec.syncRequests.get() >= 1)

            // Non-keyframe before IDR does NOT trigger tryApplyAtIdr yet; next IDR applies it.
            codec.emitFrame(ptsUs = 33_333L, isKey = false)
            codec.emitFrame(ptsUs = 50_000L, isKey = true)
            assertTrue(harness.awaitFpsStatus(30))

            assertEquals(1, factory.createdCount.get())
            assertEquals(1, capture.startCount.get())
            assertEquals(0, capture.closeCount.get())
            assertEquals(listOf(30 to 6_000_000), codec.appliedIdrUpdates)
        } finally {
            harness.close()
        }
    }

    @Test
    fun `scale change applies at next idr when encoder supports dynamic scale`() {
        val capture = FakeCaptureBackend(DisplayGeometry(1080, 2400, 0))
        val factory = FakeEncoderFactory(dynamicScaleSupported = true)
        val harness = startHarness(capture, factory)

        try {
            val codec = factory.awaitCodec(0)
            codec.emitConfig(byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0x1E))
            codec.emitFrame(ptsUs = 0L, isKey = true)
            assertTrue(harness.awaitVideoFrames(1))

            harness.encoder.reconfigure(bitrateBps = 5_000_000, fps = 30, scale = 0.75f)
            codec.emitFrame(ptsUs = 33_333L, isKey = true)

            assertTrue(harness.awaitVideoSize(800, 1792))
            assertEquals(1, factory.createdCount.get())
            assertEquals(1, capture.startCount.get())
            assertEquals(0, capture.closeCount.get())
        } finally {
            harness.close()
        }
    }

    @Test
    fun `scale change hot-swaps codec via CaptureSession retarget without tearing down capture`() {
        val capture = FakeCaptureBackend(DisplayGeometry(1080, 2400, 0))
        val factory = FakeEncoderFactory(dynamicScaleSupported = false)
        val harness = startHarness(capture, factory)

        try {
            val firstCodec = factory.awaitCodec(0)
            firstCodec.emitConfig(byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0x1E))
            firstCodec.emitFrame(ptsUs = 0L, isKey = true)
            assertTrue(harness.awaitVideoFrames(1))

            val startNs = System.nanoTime()
            harness.encoder.reconfigure(bitrateBps = 6_000_000, fps = 60, scale = 0.75f)
            val secondCodec = factory.awaitCodec(1)
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)

            secondCodec.emitConfig(byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0x1E))
            secondCodec.emitFrame(ptsUs = 16_667L, isKey = true)
            assertTrue(harness.awaitVideoSize(800, 1792))
            assertTrue(harness.awaitResetKeyframe())

            assertEquals(1, capture.startCount.get())
            assertEquals(1, capture.retargetCalls.get())
            assertEquals(0, capture.closeCount.get())
            assertTrue(
                "Expected fast hot-swap without 200ms sleep, got ${elapsedMs}ms",
                elapsedMs < 150
            )
        } finally {
            harness.close()
        }
    }

    private fun startHarness(
        capture: FakeCaptureBackend,
        factory: FakeEncoderFactory
    ): EncoderTestHarness {
        val logger = Logger(minLevel = LogLevel.WARN)
        val clock = FakeServerClock()
        val pipeOut = PipedOutputStream()
        val pipeIn = PipedInputStream(pipeOut, 256 * 1024)
        val sink = SessionFrameSink(FrameWriter(pipeOut), pipeOut)
        sink.activateSession(1L, logger)
        val encoder = ScreenEncoder(
            initialDisplay = DisplayGeometry(1080, 2400, 0),
            frameSink = sink,
            clock = clock,
            logger = logger,
            captureBackend = capture,
            encoderFactory = factory
        )
        val harness = EncoderTestHarness(encoder, sink, pipeIn, pipeOut)
        harness.start()
        return harness
    }

    private class EncoderTestHarness(
        val encoder: ScreenEncoder,
        private val sink: SessionFrameSink,
        private val pipeIn: PipedInputStream,
        private val pipeOut: PipedOutputStream
    ) : Closeable {
        val videoSizes = CopyOnWriteArrayList<VideoSize>()
        val fpsStatuses = CopyOnWriteArrayList<Int>()
        val videoFlags = CopyOnWriteArrayList<Int>()
        private val stopped = AtomicBoolean(false)

        private val readerThread = Thread {
            val reader = FrameReader(pipeIn).apply { phase = Phase.SESSION }
            val header = FrameHeader()
            try {
                while (!stopped.get() && reader.readHeader(header)) {
                    val len = reader.readPayload(header)
                    when (header.type) {
                        MessageType.VIDEO_SIZE ->
                            videoSizes += VideoSize.decode(reader.payload, 0, len)

                        MessageType.STATUS -> {
                            val st = Status.decode(reader.payload, 0, len)
                            if (st.kind == com.mastersoft.velocast.protocol.StatusKind.FPS) {
                                fpsStatuses += st.value
                            }
                        }

                        MessageType.VIDEO -> videoFlags += header.flags

                        else -> Unit
                    }
                }
            } catch (_: Exception) {
                // Closed on teardown.
            }
        }.apply { isDaemon = true }

        fun start() {
            readerThread.start()
            encoder.start()
        }

        fun awaitVideoFrames(minCount: Int): Boolean = awaitUntil { videoFlags.size >= minCount }

        fun awaitFpsStatus(fps: Int): Boolean = awaitUntil { fpsStatuses.contains(fps) }

        fun awaitVideoSize(width: Int, height: Int): Boolean = awaitUntil {
            videoSizes.any { it.streamWidth == width && it.streamHeight == height }
        }

        fun awaitResetKeyframe(): Boolean = awaitUntil {
            videoFlags.any { (it and FrameFlags.RESET) != 0 && (it and FrameFlags.KEYFRAME) != 0 }
        }

        private fun awaitUntil(predicate: () -> Boolean): Boolean {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (System.nanoTime() < deadline) {
                if (predicate()) return true
                Thread.sleep(5L)
            }
            return predicate()
        }

        override fun close() {
            stopped.set(true)
            encoder.close()
            sink.flushAndClose()
            runCatching { pipeOut.close() }
            runCatching { pipeIn.close() }
            readerThread.join(1_000L)
        }
    }

    private class FakeCaptureBackend(private val display: DisplayGeometry) : CaptureBackend {
        val startCount = AtomicInteger(0)
        val closeCount = AtomicInteger(0)
        val retargetCalls = AtomicInteger(0)

        override fun queryDisplayGeometry(): DisplayGeometry = display

        override fun startCapture(surface: Surface, width: Int, height: Int): Closeable {
            startCount.incrementAndGet()
            return object : CaptureSession {
                override fun retarget(surface: Surface, width: Int, height: Int): Boolean {
                    retargetCalls.incrementAndGet()
                    return true
                }

                override fun close() {
                    closeCount.incrementAndGet()
                }
            }
        }
    }

    private class FakeEncoderFactory(private val dynamicScaleSupported: Boolean) :
        EncoderSessionFactory {
        val createdCount = AtomicInteger(0)
        val codecs = CopyOnWriteArrayList<FakeLiveEncoderCodec>()

        override fun createAndConfigure(
            encodeWidth: Int,
            encodeHeight: Int,
            bitrateBps: Int,
            fps: Int,
            bitrateMode: BitrateMode,
            requestedCodec: Codec,
            preferredCodecName: String?,
            logger: Logger
        ): LiveEncoderCodec {
            createdCount.incrementAndGet()
            return FakeLiveEncoderCodec(
                settings = SelectedEncoderSettings(
                    bitrateBps = bitrateBps,
                    fps = fps,
                    bitrateModeName = bitrateMode.wireName,
                    profileName = "CB",
                    maxBFrames = 0,
                    prependHeaderToSyncFrames = true,
                    lowLatency = true,
                    realtimePriority = true,
                    codec = requestedCodec
                ),
                supportsDynamicScaleAtIdr = dynamicScaleSupported
            ).also { codecs += it }
        }

        fun awaitCodec(index: Int): FakeLiveEncoderCodec {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (System.nanoTime() < deadline) {
                if (codecs.size > index) return codecs[index]
                Thread.sleep(5L)
            }
            return codecs[index]
        }
    }

    private class FakeLiveEncoderCodec(
        override val settings: SelectedEncoderSettings,
        override val supportsDynamicScaleAtIdr: Boolean
    ) : LiveEncoderCodec {
        private data class FakeOutput(val bytes: ByteArray, val ptsUs: Long, val flags: Int)

        val syncRequests = AtomicInteger(0)
        val appliedIdrUpdates = CopyOnWriteArrayList<Pair<Int, Int>>()
        private val outputs = ConcurrentLinkedQueue<FakeOutput>()
        private val activeBuffers = HashMap<Int, ByteBuffer>()
        private var nextOutputId = 0

        fun emitConfig(csd: ByteArray) {
            outputs += FakeOutput(csd, 0L, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
        }

        fun emitFrame(ptsUs: Long, isKey: Boolean) {
            val flags = if (isKey) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            val payload = if (isKey) {
                byteArrayOf(0, 0, 0, 1, 0x65, 0x88.toByte())
            } else {
                byteArrayOf(0, 0, 0, 1, 0x41, 0x9A.toByte())
            }
            outputs += FakeOutput(payload, ptsUs, flags)
        }

        override fun createInputSurface(): Surface {
            val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
            unsafeField.isAccessible = true
            val unsafe = unsafeField.get(null)
            val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
            return allocate.invoke(unsafe, Surface::class.java) as Surface
        }

        override fun start() = Unit

        override fun requestSyncFrame() {
            syncRequests.incrementAndGet()
        }

        override fun tryUpdateBitrate(bitrateBps: Int): Boolean = true

        override fun tryApplyAtIdr(
            width: Int,
            height: Int,
            fps: Int,
            bitrateBps: Int,
            sizeChanged: Boolean
        ): Boolean {
            if (sizeChanged && !supportsDynamicScaleAtIdr) return false
            appliedIdrUpdates += fps to bitrateBps
            return true
        }

        override fun dequeueOutput(info: EncoderBufferInfo, timeoutUs: Long): Int {
            val next = outputs.poll()
            if (next == null) {
                Thread.sleep(2L)
                return -1
            }
            val id = nextOutputId++
            activeBuffers[id] = ByteBuffer.wrap(next.bytes)
            info.offset = 0
            info.size = next.bytes.size
            info.presentationTimeUs = next.ptsUs
            info.flags = next.flags
            return id
        }

        override fun getOutputBuffer(index: Int): ByteBuffer? = activeBuffers[index]

        override fun extractCsdFromOutputFormat(): ByteArray =
            byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0x1E)

        override fun releaseOutputBuffer(index: Int) {
            activeBuffers.remove(index)
        }

        override fun stopAndRelease(inputSurface: Surface?) = Unit
    }
}
