package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.AudioConfig
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.MessageType
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioJitterBufferAndPlayerTest {
    @Test
    fun jitterBufferDropsOldestOnCapacityOverflow() {
        val clock = FakeAudioClock(nowUs = 1_000_000L)
        val buffer = AudioJitterBuffer(capacity = 3, maxLatencyUs = 200_000L, clock = clock)

        for (i in 1..5) {
            buffer.enqueue(audioFrame(seq = i, ptsUs = i * 20_000L, receivedAtUs = clock.nowUs))
            clock.nowUs += 10_000L
        }

        assertEquals(3, buffer.size)
        assertEquals(2L, buffer.droppedOverflowFrames)
        assertEquals(3, buffer.poll()?.seq)
        assertEquals(4, buffer.poll()?.seq)
        assertEquals(5, buffer.poll()?.seq)
        assertNull(buffer.poll())
        buffer.close()
    }

    @Test
    fun jitterBufferDropsStaleFramesExceedingLatencyCap() {
        val clock = FakeAudioClock(nowUs = 1_000_000L)
        val buffer = AudioJitterBuffer(capacity = 8, maxLatencyUs = 100_000L, clock = clock)

        buffer.enqueue(audioFrame(seq = 1, ptsUs = 10_000L, receivedAtUs = 1_000_000L))
        buffer.enqueue(audioFrame(seq = 2, ptsUs = 30_000L, receivedAtUs = 1_020_000L))

        // Advance past maxLatencyUs for frame 1, keep frame 2 fresh.
        clock.nowUs = 1_110_000L
        val polled = buffer.poll()
        assertEquals(2, polled?.seq)
        assertEquals(1L, buffer.droppedStaleFrames)

        // Enqueue a frame whose PTS jumps ahead by > maxLatencyUs relative to older queued frames.
        buffer.enqueue(audioFrame(seq = 3, ptsUs = 50_000L, receivedAtUs = clock.nowUs))
        buffer.enqueue(audioFrame(seq = 4, ptsUs = 200_000L, receivedAtUs = clock.nowUs))
        assertEquals(1, buffer.size)
        assertEquals(4, buffer.poll()?.seq)
        assertEquals(2L, buffer.droppedStaleFrames)
        buffer.close()
    }

    @Test
    fun resetFlagClearsPriorBufferedFrames() {
        val clock = FakeAudioClock(nowUs = 500_000L)
        val buffer = AudioJitterBuffer(capacity = 8, maxLatencyUs = 120_000L, clock = clock)

        buffer.enqueue(audioFrame(seq = 1, ptsUs = 10_000L, receivedAtUs = clock.nowUs))
        buffer.enqueue(audioFrame(seq = 2, ptsUs = 30_000L, receivedAtUs = clock.nowUs))
        buffer.enqueue(
            audioFrame(
                seq = 3,
                ptsUs = 50_000L,
                receivedAtUs = clock.nowUs,
                flags = FrameFlags.RESET
            )
        )

        assertEquals(1, buffer.size)
        assertEquals(3, buffer.poll()?.seq)
        buffer.close()
    }

    @Test
    fun audioPlayerHandlesConfigDecodeMuteAndUnavailableGracefully() = runTest {
        val fakeSink = FakeAudioTrackSink()
        val fakeDecoder = FakeOpusDecoder()
        val clock = FakeAudioClock(nowUs = 1_000_000L)
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val playerScope = TestScope(testDispatcher)
        val player = AudioPlayer(
            scope = playerScope,
            jitterBuffer = AudioJitterBuffer(clock = clock),
            decoderFactory = { fakeDecoder },
            trackSinkFactory = { fakeSink },
            consumerDispatcher = testDispatcher
        )

        player.onSessionNegotiated(audioEnabled = true)
        assertEquals(AudioPlaybackStatus.Waiting, player.status.value)

        player.onAudioConfig(AudioConfig(48_000, 2, AudioConfig.buildOpusHead()))
        assertEquals(AudioPlaybackStatus.Playing, player.status.value)
        assertEquals(48_000, fakeSink.sampleRateHz)
        assertEquals(2, fakeSink.channelCount)

        player.onAudioFrame(audioFrame(seq = 1, ptsUs = 20_000L, receivedAtUs = clock.nowUs))
        runCurrent()
        assertEquals(0, player.jitterBuffer.size)
        assertEquals(1, fakeDecoder.fedPackets)
        assertTrue(fakeSink.writtenBytes > 0)

        player.toggleMute()
        assertTrue(player.isMuted.value)
        assertTrue(fakeSink.isMutedState)
        assertEquals(AudioPlaybackStatus.Muted, player.status.value)

        player.setMuted(false)
        assertEquals(AudioPlaybackStatus.Playing, player.status.value)

        fakeDecoder.triggerError("codec failure")
        assertEquals(AudioPlaybackStatus.Unavailable, player.status.value)
        player.close()
    }

    @Test
    fun audioPlayerPcmTapReceivesUnattenuatedDecodedPcmEvenWhenViewerIsMuted() = runTest {
        val fakeSink = FakeAudioTrackSink()
        val fakeDecoder = FakeOpusDecoder()
        val clock = FakeAudioClock(nowUs = 1_000_000L)
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val playerScope = TestScope(testDispatcher)
        val tappedLengths = mutableListOf<Int>()
        val tappedPts = mutableListOf<Long>()
        val player = AudioPlayer(
            scope = playerScope,
            jitterBuffer = AudioJitterBuffer(clock = clock),
            decoderFactory = { fakeDecoder },
            trackSinkFactory = { fakeSink },
            consumerDispatcher = testDispatcher,
            initialPcmTap = AudioPcmTap { _, length, ptsUs ->
                tappedLengths += length
                tappedPts += ptsUs
            }
        )

        player.setMuted(true)
        player.onAudioConfig(AudioConfig(48_000, 2, AudioConfig.buildOpusHead()))
        assertEquals(AudioPlaybackStatus.Muted, player.status.value)

        player.onAudioFrame(audioFrame(seq = 1, ptsUs = 42_000L, receivedAtUs = clock.nowUs))
        runCurrent()

        assertEquals(0, fakeSink.writtenBytes)
        assertEquals(listOf(3840), tappedLengths)
        assertEquals(listOf(42_000L), tappedPts)
        player.close()
    }

    @Test
    fun audioPlayerConsumesPacketsOnDedicatedConsumerDispatcher() = runTest {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "audio-consumer-test-thread")
        }
        val dedicatedDispatcher = executor.asCoroutineDispatcher()
        val consumedThread = AtomicReference<String?>()
        val packetConsumed = CountDownLatch(1)
        val fakeSink = FakeAudioTrackSink()
        val fakeDecoder = FakeOpusDecoder(
            onFeed = {
                consumedThread.set(Thread.currentThread().name)
                packetConsumed.countDown()
            }
        )
        val clock = FakeAudioClock(nowUs = 1_000_000L)
        val playerScope = TestScope(StandardTestDispatcher(testScheduler))
        val player = AudioPlayer(
            scope = playerScope,
            jitterBuffer = AudioJitterBuffer(clock = clock),
            decoderFactory = { fakeDecoder },
            trackSinkFactory = { fakeSink },
            consumerDispatcher = dedicatedDispatcher
        )
        try {
            player.onAudioConfig(AudioConfig(48_000, 2, AudioConfig.buildOpusHead()))
            player.onAudioFrame(audioFrame(seq = 1, ptsUs = 20_000L, receivedAtUs = clock.nowUs))
            assertTrue(packetConsumed.await(2, TimeUnit.SECONDS))
            assertTrue(
                "Expected dedicated consumer thread, got ${consumedThread.get()}",
                consumedThread.get()?.startsWith("audio-consumer-test-thread") == true
            )
        } finally {
            player.close()
            dedicatedDispatcher.close()
        }
    }

    private fun audioFrame(
        seq: Int,
        ptsUs: Long,
        receivedAtUs: Long,
        flags: Int = 0
    ): ReceivedFrame = ReceivedFrame(
        type = MessageType.AUDIO,
        flags = flags,
        seq = seq,
        ptsUs = ptsUs,
        captureUs = ptsUs,
        payload = byteArrayOf(0x78, seq.toByte(), 0x01, 0x02),
        receivedAtUs = receivedAtUs
    )

    private class FakeAudioClock(var nowUs: Long) : SessionClock {
        override fun monotonicMillis(): Long = nowUs / 1_000L
        override fun monotonicMicros(): Long = nowUs
    }

    private class FakeAudioTrackSink : AudioTrackSink {
        var sampleRateHz = 0
        var channelCount = 0
        var isMutedState = false
        var writtenBytes = 0

        override fun start(sampleRateHz: Int, channelCount: Int) {
            this.sampleRateHz = sampleRateHz
            this.channelCount = channelCount
        }

        override fun writePcm(pcm: ByteArray, offset: Int, length: Int) {
            if (!isMutedState) writtenBytes += length
        }

        override fun setMuted(muted: Boolean) {
            this.isMutedState = muted
        }

        override fun flush() = Unit
        override fun pause() = Unit
        override fun play() = Unit
        override fun close() = Unit
    }

    private class FakeOpusDecoder(private val onFeed: () -> Unit = {}) : OpusDecoderBackend {
        var fedPackets = 0
        private var onPcmCallback: DecodedPcmConsumer? = null
        private var onErrorCallback: ((String) -> Unit)? = null
        private val decodedSample = ByteArray(3840) { 0x11 }

        override fun configure(
            config: AudioConfig,
            onPcm: DecodedPcmConsumer,
            onError: (reason: String) -> Unit
        ) {
            onPcmCallback = onPcm
            onErrorCallback = onError
        }

        override fun feedPacket(data: ByteArray, length: Int, ptsUs: Long) {
            fedPackets++
            onFeed()
            onPcmCallback?.onPcm(decodedSample, decodedSample.size, ptsUs)
        }

        fun triggerError(reason: String) {
            onErrorCallback?.invoke(reason)
        }

        override fun flush() = Unit
        override fun close() = Unit
    }
}
