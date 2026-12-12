package com.mastersoft.velocast.server

import com.mastersoft.velocast.protocol.AudioConfig
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.FrameReader
import com.mastersoft.velocast.protocol.FrameWriter
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Phase
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.server.platform.AudioCaptureFactory
import com.mastersoft.velocast.server.platform.AudioCaptureSource
import com.mastersoft.velocast.server.platform.AudioCaptureUnavailableException
import com.mastersoft.velocast.server.platform.ServerCapabilities
import com.mastersoft.velocast.server.platform.ShellAudioCaptureFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioForwardingPipelineTest {
    private fun testLogger(): Logger =
        Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))

    @Test
    fun shellAudioCaptureRequiresAndroid11OrHigher() {
        val factory = ShellAudioCaptureFactory(logger = testLogger())
        assertFalse(factory.isSupported(29))
        assertTrue(factory.isSupported(30))
        assertTrue(factory.isSupported(35))
    }

    @Test
    fun audioCaptureDeniedDegradesGracefullyWithoutThrowing() {
        val out = ByteArrayOutputStream()
        val writer = FrameWriter(out).apply { phase = Phase.SESSION }
        val sink = SessionFrameSink(writer, out)
        val degradedLatch = CountDownLatch(1)

        val deniedFactory = object : AudioCaptureFactory {
            override fun isSupported(sdkInt: Int): Boolean = true
            override fun open(
                sampleRateHz: Int,
                channelCount: Int,
                bufferSizeBytes: Int
            ): AudioCaptureSource {
                degradedLatch.countDown()
                throw AudioCaptureUnavailableException("OEM denied REMOTE_SUBMIX")
            }
        }
        val pipeline = AudioForwardingPipeline(
            captureFactory = deniedFactory,
            encoderFactory = { FakeOpusEncoder() },
            frameSink = sink,
            clock = FakeAudioClock(),
            logger = testLogger()
        )
        pipeline.start()
        assertTrue(degradedLatch.await(2, TimeUnit.SECONDS))
        Thread.sleep(50)
        pipeline.close()
        sink.flushAndClose()

        val reader = FrameReader(ByteArrayInputStream(out.toByteArray())).apply {
            phase = Phase.SESSION
        }
        val h = FrameHeader()
        assertTrue(reader.readHeader(h))
        assertEquals(MessageType.STATUS, h.type)
        val len = reader.readPayload(h)
        val status = Status.decode(reader.payload, 0, len)
        assertEquals(StatusKind.DEGRADED, status.kind)
        assertEquals(ServerCapabilities.BIT_AUDIO, status.value)
        assertEquals(ServerCapabilities.CAP_AUDIO, status.detail)
    }

    @Test
    fun audioCaptureRuntimeExceptionDegradesGracefullyWithoutCrashing() {
        val out = ByteArrayOutputStream()
        val writer = FrameWriter(out).apply { phase = Phase.SESSION }
        val sink = SessionFrameSink(writer, out)
        val attemptedLatch = CountDownLatch(1)

        val crashingFactory = object : AudioCaptureFactory {
            override fun isSupported(sdkInt: Int): Boolean = true
            override fun open(
                sampleRateHz: Int,
                channelCount: Int,
                bufferSizeBytes: Int
            ): AudioCaptureSource {
                attemptedLatch.countDown()
                throw NullPointerException("Simulated ContextWrapper null base NPE")
            }
        }
        val pipeline = AudioForwardingPipeline(
            captureFactory = crashingFactory,
            encoderFactory = { FakeOpusEncoder() },
            frameSink = sink,
            clock = FakeAudioClock(),
            logger = testLogger()
        )
        pipeline.start()
        assertTrue(attemptedLatch.await(2, TimeUnit.SECONDS))
        Thread.sleep(50)
        pipeline.close()
        sink.flushAndClose()

        val reader = FrameReader(ByteArrayInputStream(out.toByteArray())).apply {
            phase = Phase.SESSION
        }
        val h = FrameHeader()
        assertTrue(reader.readHeader(h))
        assertEquals(MessageType.STATUS, h.type)
        val len = reader.readPayload(h)
        val status = Status.decode(reader.payload, 0, len)
        assertEquals(StatusKind.DEGRADED, status.kind)
        assertEquals(ServerCapabilities.BIT_AUDIO, status.value)
        assertEquals(ServerCapabilities.CAP_AUDIO, status.detail)
    }

    @Test
    fun audioPipelineEmitsConfigAndTimestampedOpusPackets() {
        val out = ByteArrayOutputStream()
        val writer = FrameWriter(out).apply { phase = Phase.SESSION }
        val sink = SessionFrameSink(writer, out)
        val producedLatch = CountDownLatch(3)

        val fakeSource = object : AudioCaptureSource {
            override val sampleRateHz: Int = 48_000
            override val channelCount: Int = 2
            private var reads = 0

            override fun start() = Unit

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (reads >= 3) return 0
                reads++
                buffer.fill(reads.toByte(), offset, offset + length)
                producedLatch.countDown()
                return length
            }

            override fun close() = Unit
        }
        val factory = object : AudioCaptureFactory {
            override fun isSupported(sdkInt: Int): Boolean = true
            override fun open(
                sampleRateHz: Int,
                channelCount: Int,
                bufferSizeBytes: Int
            ): AudioCaptureSource = fakeSource
        }

        val pipeline = AudioForwardingPipeline(
            captureFactory = factory,
            encoderFactory = { FakeOpusEncoder() },
            frameSink = sink,
            clock = FakeAudioClock(),
            logger = testLogger()
        )
        pipeline.start()
        assertTrue(producedLatch.await(2, TimeUnit.SECONDS))
        Thread.sleep(50)
        pipeline.close()
        sink.flushAndClose()

        val reader = FrameReader(ByteArrayInputStream(out.toByteArray())).apply {
            phase = Phase.SESSION
        }
        val h = FrameHeader()
        var sawConfig = false
        var packetCount = 0
        var lastPts = -1L
        while (reader.readHeader(h)) {
            val len = reader.readPayload(h)
            if (h.type == MessageType.AUDIO) {
                if (h.isConfig) {
                    val cfg = AudioConfig.decode(reader.payload, 0, len)
                    assertEquals(48_000, cfg.sampleRateHz)
                    assertEquals(2, cfg.channelCount)
                    sawConfig = true
                } else {
                    assertTrue(sawConfig)
                    assertTrue(h.ptsUs > lastPts)
                    lastPts = h.ptsUs
                    packetCount++
                }
            }
        }
        assertTrue(sawConfig)
        assertEquals(3, packetCount)
    }

    private class FakeOpusEncoder : OpusEncoderBackend {
        override fun start(sampleRateHz: Int, channelCount: Int, bitrateBps: Int) = Unit

        override fun encodePcm(
            pcm: ByteArray,
            length: Int,
            ptsUs: Long,
            onPacket: (data: ByteArray, length: Int, ptsUs: Long, isConfig: Boolean) -> Unit
        ) {
            val pkt = byteArrayOf(0x78, pcm[0], 0x01, 0x02)
            onPacket(pkt, pkt.size, ptsUs, false)
        }

        override fun close() = Unit
    }

    private class FakeAudioClock : ServerClock {
        private var micros = 10_000L
        override fun monotonicMillis(): Long = micros / 1_000L
        override fun monotonicMicros(): Long {
            micros += 20_000L
            return micros
        }
        override fun uptimeMillis(): Long = monotonicMillis()
        override fun wallTimeMillis(): Long = monotonicMillis()
    }
}
