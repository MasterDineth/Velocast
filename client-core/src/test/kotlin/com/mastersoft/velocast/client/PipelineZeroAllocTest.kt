@file:Suppress("MagicNumber")

package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.AesGcmSessionCipher
import com.mastersoft.velocast.protocol.ByteSlice
import com.mastersoft.velocast.protocol.CipherDirection
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.FrameReader
import com.mastersoft.velocast.protocol.FrameWriter
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Phase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.lang.management.ManagementFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies steady-state allocation ceilings across framing, buffer pooling, queue delivery, and
 * primitive metrics callbacks (`PERF-08`, `S15`).
 */
class PipelineZeroAllocTest {
    private val threadMx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    @Suppress("DEPRECATION")
    private fun currentThreadAllocatedBytes(): Long =
        threadMx.getThreadAllocatedBytes(Thread.currentThread().id)

    private class ReusableByteArrayOut(capacity: Int) : ByteArrayOutputStream(capacity) {
        fun buffer(): ByteArray = buf
        fun length(): Int = count
        fun clearFast() {
            count = 0
        }
    }

    private class ReusableByteArrayIn(
        data: ByteArray,
        end: Int
    ) : ByteArrayInputStream(data, 0, end) {
        fun rewind(length: Int) {
            this.pos = 0
            this.mark = 0
            this.count = length
        }
    }

    @Test
    fun `unencrypted transport to metrics hot path allocates near zero bytes per frame`() =
        runBlocking {
            val payloadSize = 8 * 1024
            val wireOut = ReusableByteArrayOut(16 * 1024)
            val wireIn = ReusableByteArrayIn(wireOut.buffer(), 0)
            val writer = FrameWriter(wireOut).apply { phase = Phase.SESSION }
            val reader = FrameReader(wireIn).apply { phase = Phase.SESSION }
            val writeHeader = FrameHeader()
            val readHeader = FrameHeader()
            val txPayload = ByteArray(payloadSize) { (it and 0x7F).toByte() }
            val pool = FrameBufferPool(capacity = 8, initialBufferBytes = payloadSize)
            val queue = VideoFrameQueue(capacity = 6)
            val metrics = SessionMetrics(
                clock = object : SessionClock {
                    private var tickUs = 1_000_000L
                    override fun monotonicMicros(): Long = tickUs++
                    override fun monotonicMillis(): Long = monotonicMicros() / 1_000L
                }
            )
            metrics.recordPong(t0Us = 1_000L, t1Us = 3_000L, serverUs = 2_000L)

            var callbackFrames = 0
            var lastE2e = -1L
            metrics.frameTimingCallback = FrameTimingCallback {
                    _, _, _, _, _, _, _, _, _, _, _, e2e, _, _ ->
                callbackFrames++
                lastE2e = e2e
            }

            // Stage 1: Framing + FrameBufferPool (non-suspending)
            val frames = 200
            for (i in 1..40 + frames) {
                val seq = (i % 59) + 1
                wireOut.clearFast()
                writeHeader.type = MessageType.VIDEO
                writeHeader.flags = 0
                writeHeader.seq = seq
                writeHeader.ptsUs = seq * 16_666L
                writeHeader.captureUs = 500_000L + seq * 16_666L
                writer.write(writeHeader, txPayload, 0, payloadSize)
                wireIn.rewind(wireOut.length())
                assertTrue(reader.readHeader(readHeader))
                val pooledFrame = pool.acquireVideoFrame(readHeader.length)
                reader.readPayload(readHeader, pooledFrame.payload, 0)
                pooledFrame.updateHeader(
                    readHeader.type,
                    readHeader.flags,
                    readHeader.seq,
                    readHeader.ptsUs,
                    readHeader.captureUs,
                    1_000_000L
                )
                pooledFrame.release()
            }
            val tFramingStart = currentThreadAllocatedBytes()
            for (i in 1..frames) {
                val seq = (i % 59) + 1
                wireOut.clearFast()
                writeHeader.type = MessageType.VIDEO
                writeHeader.flags = 0
                writeHeader.seq = seq
                writeHeader.ptsUs = seq * 16_666L
                writeHeader.captureUs = 500_000L + seq * 16_666L
                writer.write(writeHeader, txPayload, 0, payloadSize)
                wireIn.rewind(wireOut.length())
                assertTrue(reader.readHeader(readHeader))
                val pooledFrame = pool.acquireVideoFrame(readHeader.length)
                reader.readPayload(readHeader, pooledFrame.payload, 0)
                pooledFrame.updateHeader(
                    readHeader.type,
                    readHeader.flags,
                    readHeader.seq,
                    readHeader.ptsUs,
                    readHeader.captureUs,
                    1_000_000L
                )
                pooledFrame.release()
            }
            val framingAllocPerFrame =
                ((currentThreadAllocatedBytes() - tFramingStart).coerceAtLeast(0L)) / frames

            // Stage 2: SessionMetrics hot path with uncollected `state`
            for (i in 1..40) {
                val seq = (i % 59) + 1
                metrics.recordVideoFrameReceived(payloadSize)
                metrics.recordFrameRendered(
                    seq,
                    seq * 16_666L,
                    980_000L,
                    1_000_000L,
                    1_001_000L,
                    1_003_000L,
                    1_004_000L,
                    false
                )
            }
            val tMetricsStart = currentThreadAllocatedBytes()
            for (i in 1..frames) {
                val seq = (i % 59) + 1
                metrics.recordVideoFrameReceived(payloadSize)
                metrics.recordFrameRendered(
                    seq,
                    seq * 16_666L,
                    980_000L,
                    1_000_000L,
                    1_001_000L,
                    1_003_000L,
                    1_004_000L,
                    false
                )
            }
            val metricsAllocPerFrame =
                ((currentThreadAllocatedBytes() - tMetricsStart).coerceAtLeast(0L)) / frames

            // Stage 3: VideoFrameQueue enqueue + receiveNext
            for (i in 1..40) {
                val f = pool.acquireVideoFrame(256)
                assertTrue(queue.enqueue(f))
                val delivered = queue.receiveNext()
                assertNotNull(delivered)
                delivered!!.release()
            }
            val tQueueStart = currentThreadAllocatedBytes()
            for (i in 1..frames) {
                val f = pool.acquireVideoFrame(256)
                assertTrue(queue.enqueue(f))
                val delivered = queue.receiveNext()
                assertNotNull(delivered)
                delivered!!.release()
            }
            val queueAllocPerFrame =
                ((currentThreadAllocatedBytes() - tQueueStart).coerceAtLeast(0L)) / frames

            queue.close()
            assertEquals(0L, pool.fallbackAllocations)
            assertEquals(40 + frames, callbackFrames)
            assertTrue(lastE2e >= 0L)
            assertTrue(
                "Alloc breakdown B/frame: framing=$framingAllocPerFrame " +
                    "metrics=$metricsAllocPerFrame queue=$queueAllocPerFrame",
                framingAllocPerFrame <= 16L &&
                    metricsAllocPerFrame <= 16L &&
                    queueAllocPerFrame <= 16L
            )
            assertEquals((40 + frames).toLong(), metrics.state.value.renderedFrames)
        }

    @Test
    fun `aead framing adds zero overhead beyond jce cipher init for 16 KiB video frames`() {
        val payloadSize = 16 * 1024
        val txKey = ByteArray(32) { (it + 1).toByte() }
        val writerCipher = AesGcmSessionCipher(txKey, CipherDirection.SERVER_TO_CLIENT)
        val readerCipher = AesGcmSessionCipher(txKey, CipherDirection.SERVER_TO_CLIENT)
        val wireOut = ReusableByteArrayOut(20 * 1024)
        val wireIn = ReusableByteArrayIn(wireOut.buffer(), 0)
        val writer = FrameWriter(wireOut).apply {
            phase = Phase.SESSION
            cipher = writerCipher
        }
        val reader = FrameReader(wireIn).apply {
            phase = Phase.SESSION
            cipher = readerCipher
        }
        val writeHeader = FrameHeader()
        val readHeader = FrameHeader()
        val txPayload = ByteArray(payloadSize) { (it and 0xFF).toByte() }
        val rxDest = ByteArray(payloadSize)

        val rawRecordLen = com.mastersoft.velocast.protocol.ProtocolV2.FRAME_HEADER_SIZE +
            payloadSize
        val rawSealCipher = AesGcmSessionCipher(txKey, CipherDirection.SERVER_TO_CLIENT)
        val rawOpenCipher = AesGcmSessionCipher(txKey, CipherDirection.SERVER_TO_CLIENT)
        val rawAad = ByteSlice(ByteArray(16), 0, 16)
        val rawPlainBytes = ByteArray(rawRecordLen) { (it and 0xFF).toByte() }
        val rawPlain = ByteSlice(rawPlainBytes, 0, rawRecordLen)
        val rawSealed = ByteArray(rawRecordLen + 16)
        val rawCipherSlice = ByteSlice(rawSealed, 0, rawRecordLen + 16)
        val rawOut = ByteArray(rawRecordLen)
        for (i in 0 until 40) {
            rawSealCipher.sealInto(rawAad, rawPlain, rawSealed, 0)
            rawOpenCipher.openInto(0, i.toLong(), rawAad, rawCipherSlice, rawOut, 0)
        }
        val rawBefore = currentThreadAllocatedBytes()
        for (i in 40 until 240) {
            rawSealCipher.sealInto(rawAad, rawPlain, rawSealed, 0)
            rawOpenCipher.openInto(0, i.toLong(), rawAad, rawCipherSlice, rawOut, 0)
        }
        val rawPerFrame = (currentThreadAllocatedBytes() - rawBefore) / 200

        fun pumpEncrypted(seq: Int) {
            wireOut.clearFast()
            writeHeader.type = MessageType.VIDEO
            writeHeader.flags = FrameFlags.KEYFRAME
            writeHeader.seq = seq
            writeHeader.ptsUs = seq * 16_666L
            writeHeader.captureUs = seq * 16_666L
            writer.write(writeHeader, txPayload, 0, payloadSize)

            wireIn.rewind(wireOut.length())
            assertTrue(reader.readHeader(readHeader))
            assertEquals(payloadSize, readHeader.length)
            reader.readPayload(readHeader, rxDest, 0)
        }

        for (i in 1..40) {
            pumpEncrypted(i)
        }

        val beforeAlloc = currentThreadAllocatedBytes()
        val measuredFrames = 200
        for (i in 41..40 + measuredFrames) {
            pumpEncrypted(i)
        }
        val framingPerFrame =
            ((currentThreadAllocatedBytes() - beforeAlloc).coerceAtLeast(0L)) / measuredFrames
        val extraOverJce = framingPerFrame - rawPerFrame

        assertTrue(
            "Expected framing overhead <= 32 B/frame beyond JCE ($rawPerFrame), " +
                "got $framingPerFrame (extra=$extraOverJce)",
            extraOverJce <= 32L
        )
    }
}
