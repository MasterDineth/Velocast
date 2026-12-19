@file:Suppress("MagicNumber", "TooManyFunctions")

package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.AudioConfig
import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.CodecConfig
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.MessageType
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRecorderTest {
    private data class WrittenSample(
        val trackIndex: Int,
        val data: ByteArray,
        val ptsUs: Long,
        val isKeyframe: Boolean
    )

    private class FakeMuxerBackend(private val audioTrackError: RuntimeException? = null) :
        MuxerBackend {
        var videoConfig: RecordingVideoConfig? = null
        var audioConfig: RecordingAudioConfig? = null
        var started = false
        var stopped = false
        var closed = false
        val samples = mutableListOf<WrittenSample>()

        override fun addVideoTrack(config: RecordingVideoConfig): Int {
            videoConfig = config
            return 0
        }

        override fun addAudioTrack(config: RecordingAudioConfig): Int {
            audioTrackError?.let { throw it }
            audioConfig = config
            return 1
        }

        override fun start() {
            started = true
        }

        override fun writeSampleData(
            trackIndex: Int,
            data: ByteArray,
            offset: Int,
            size: Int,
            ptsUs: Long,
            isKeyframe: Boolean
        ) {
            samples += WrittenSample(
                trackIndex = trackIndex,
                data = data.copyOfRange(offset, offset + size),
                ptsUs = ptsUs,
                isKeyframe = isKeyframe
            )
        }

        override fun stop() {
            stopped = true
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeAacEncoderBackend(
        private val startError: RuntimeException? = null,
        private val emitTrailingOnFinish: Boolean = false
    ) : AacEncoderBackend {
        var startedSampleRateHz = 0
        var startedChannelCount = 0
        var startedBitrateBps = 0
        var encodedCalls = 0
        var finishCalled = false
        var closed = false
        val csd0 = byteArrayOf(0x11, 0x90.toByte())

        override fun start(
            sampleRateHz: Int,
            channelCount: Int,
            bitrateBps: Int
        ): RecordingAudioConfig {
            startError?.let { throw it }
            startedSampleRateHz = sampleRateHz
            startedChannelCount = channelCount
            startedBitrateBps = bitrateBps
            return RecordingAudioConfig(
                sampleRateHz = sampleRateHz,
                channelCount = channelCount,
                csd0 = csd0,
                bitrateBps = bitrateBps
            )
        }

        override fun encode(
            pcm: ByteArray,
            offset: Int,
            length: Int,
            ptsUs: Long,
            onSample: EncodedAacSampleConsumer
        ) {
            encodedCalls += 1
            val fakeAacFrame =
                byteArrayOf(0xAA.toByte(), encodedCalls.toByte(), (length and 0xFF).toByte())
            onSample.onEncodedSample(fakeAacFrame, 0, fakeAacFrame.size, ptsUs)
        }

        override fun finish(lastPtsUs: Long, onSample: EncodedAacSampleConsumer) {
            finishCalled = true
            if (emitTrailingOnFinish) {
                val tail = byteArrayOf(0xEE.toByte())
                onSample.onEncodedSample(tail, 0, tail.size, lastPtsUs + 21_333L)
            }
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeRecordingTarget(
        override val displayName: String = "VeloCast_20261218_120000.mp4",
        override val uriString: String = "content://media/external/video/media/42",
        val muxer: FakeMuxerBackend = FakeMuxerBackend()
    ) : RecordingOutputTarget {
        var openCount = 0
        var commitCount = 0
        var discardCount = 0

        override fun openMuxer(): MuxerBackend {
            openCount += 1
            return muxer
        }

        override fun commit() {
            commitCount += 1
        }

        override fun discard() {
            discardCount += 1
        }
    }

    private class FakeClock(var nowMs: Long = 10_000L) : SessionClock {
        override fun monotonicMicros(): Long = nowMs * 1_000L
        override fun monotonicMillis(): Long = nowMs
    }

    private val avcCsd = byteArrayOf(
        0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E,
        0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x38, 0x80.toByte()
    )

    private fun videoFrame(
        ptsUs: Long,
        keyframe: Boolean,
        payload: ByteArray = byteArrayOf(1, 2, 3, 4)
    ): ReceivedFrame = ReceivedFrame(
        type = MessageType.VIDEO,
        flags = if (keyframe) FrameFlags.KEYFRAME else 0,
        seq = 1,
        ptsUs = ptsUs,
        captureUs = ptsUs,
        payload = payload,
        payloadLength = payload.size
    )

    @Test
    fun `waits for first keyframe and normalizes monotonic PTS from zero`() = runBlocking {
        val clock = FakeClock(nowMs = 5_000L)
        val keyframeReasons = mutableListOf<String>()
        val recorder = SessionRecorder(
            clock = clock,
            onRequestKeyframe = { keyframeReasons += it },
            aacEncoderFactory = { FakeAacEncoderBackend() }
        )
        try {
            recorder.onVideoSize(1080, 2400)
            recorder.onCodecConfig(CodecConfig(Codec.H264, avcCsd))

            val target = FakeRecordingTarget()
            val resultDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                recorder.results.first()
            }
            assertTrue(recorder.startRecording(target))
            assertEquals(RecordingState.Starting, recorder.state.value)
            assertEquals(listOf("screen_recording"), keyframeReasons)

            // Non-keyframe and PCM audio before keyframe must be ignored.
            recorder.onVideoFrame(videoFrame(ptsUs = 900_000L, keyframe = false))
            recorder.onAudioPcm(ByteArray(3840), 3840, ptsUs = 950_000L)

            // First keyframe anchors videoBasePtsUs = 1_000_000L.
            recorder.onVideoFrame(videoFrame(ptsUs = 1_000_000L, keyframe = true))
            val recordingState = withTimeout(2_000L) {
                recorder.state.first { it is RecordingState.Recording }
            } as RecordingState.Recording
            assertEquals(5_000L, recordingState.startedAtMs)
            assertFalse(recordingState.includesAudio)

            // Out-of-order / duplicate PTS must be clamped strictly monotonically.
            recorder.onVideoFrame(videoFrame(ptsUs = 1_016_666L, keyframe = false))
            recorder.onVideoFrame(videoFrame(ptsUs = 1_016_666L, keyframe = false))
            recorder.onVideoFrame(videoFrame(ptsUs = 1_010_000L, keyframe = false))
            recorder.onVideoFrame(videoFrame(ptsUs = 1_050_000L, keyframe = false))

            clock.nowMs = 6_500L
            recorder.stopRecording().await()
            val saved = withTimeout(2_000L) { resultDeferred.await() } as RecordingResult.Saved

            assertEquals(RecordingState.Idle, recorder.state.value)
            assertEquals(1, target.openCount)
            assertEquals(1, target.commitCount)
            assertEquals(0, target.discardCount)
            assertTrue(target.muxer.started)
            assertTrue(target.muxer.stopped)
            assertTrue(target.muxer.closed)
            assertEquals(target.displayName, saved.displayName)
            assertEquals(target.uriString, saved.uriString)
            assertEquals(1_500L, saved.durationMs)
            assertFalse(saved.includesAudio)

            val ptsList = target.muxer.samples.map { it.ptsUs }
            assertEquals(listOf(0L, 16_666L, 16_667L, 16_668L, 50_000L), ptsList)
            assertTrue(target.muxer.samples.first().isKeyframe)
            assertFalse(target.muxer.samples[1].isKeyframe)
        } finally {
            recorder.close()
        }
    }

    @Test
    fun `encodes AAC-LC audio and normalizes independent video and audio PTS bases from zero`() =
        runBlocking {
            val clock = FakeClock(nowMs = 20_000L)
            val fakeAac = FakeAacEncoderBackend(emitTrailingOnFinish = true)
            val recorder = SessionRecorder(
                clock = clock,
                aacEncoderFactory = { fakeAac }
            )
            try {
                val audioCfg = AudioConfig(48_000, 2, AudioConfig.buildOpusHead(48_000, 2))
                recorder.onVideoSize(1080, 1920)
                recorder.onCodecConfig(CodecConfig(Codec.H265, avcCsd))
                recorder.setAudioForwardingActive(true)
                recorder.onAudioConfig(audioCfg)

                val target = FakeRecordingTarget()
                val resultDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                    recorder.results.first()
                }
                assertTrue(recorder.startRecording(target, includeAudio = true))

                // Video PTS uses a 20-hour host uptime origin (72_000_000_000 us),
                // while audio PTS uses a 15-second session origin (15_000_000 us).
                val videoOriginUs = 72_000_000_000L
                val audioOriginUs = 15_000_000L

                recorder.onVideoFrame(videoFrame(ptsUs = videoOriginUs, keyframe = true))
                val pcmChunk = ByteArray(3840) { 0x2A }
                recorder.onAudioPcm(pcmChunk, pcmChunk.size, ptsUs = audioOriginUs)
                recorder.onAudioPcm(pcmChunk, pcmChunk.size, ptsUs = audioOriginUs + 20_000L)
                // Duplicate audio PTS must stay strictly monotonic.
                recorder.onAudioPcm(pcmChunk, pcmChunk.size, ptsUs = audioOriginUs + 20_000L)
                recorder.onVideoFrame(
                    videoFrame(ptsUs = videoOriginUs + 33_333L, keyframe = false)
                )

                clock.nowMs = 21_000L
                recorder.stopRecording().await()
                val saved = withTimeout(2_000L) { resultDeferred.await() } as RecordingResult.Saved

                assertTrue(saved.includesAudio)
                assertEquals(48_000, fakeAac.startedSampleRateHz)
                assertEquals(2, fakeAac.startedChannelCount)
                assertEquals(128_000, fakeAac.startedBitrateBps)
                assertTrue(fakeAac.finishCalled)
                assertTrue(fakeAac.closed)

                val muxedAudioCfg = target.muxer.audioConfig
                assertNotNull(muxedAudioCfg)
                assertEquals(48_000, muxedAudioCfg?.sampleRateHz)
                assertEquals(2, muxedAudioCfg?.channelCount)
                assertEquals(128_000, muxedAudioCfg?.bitrateBps)
                assertArrayEquals(fakeAac.csd0, muxedAudioCfg?.csd0)

                val videoSamples = target.muxer.samples.filter { it.trackIndex == 0 }
                val audioSamples = target.muxer.samples.filter { it.trackIndex == 1 }
                assertEquals(listOf(0L, 33_333L), videoSamples.map { it.ptsUs })
                assertEquals(listOf(0L, 20_000L, 20_001L, 41_334L), audioSamples.map { it.ptsUs })
            } finally {
                recorder.close()
            }
        }

    @Test
    fun `includeAudio false produces video-only MP4 even when audio forwarding is active`() =
        runBlocking {
            var encoderFactoryCalls = 0
            val recorder = SessionRecorder(
                clock = FakeClock(),
                aacEncoderFactory = {
                    encoderFactoryCalls += 1
                    FakeAacEncoderBackend()
                }
            )
            try {
                val audioCfg = AudioConfig(48_000, 2, AudioConfig.buildOpusHead(48_000, 2))
                recorder.onVideoSize(1080, 1920)
                recorder.onCodecConfig(CodecConfig(Codec.H264, avcCsd))
                recorder.setAudioForwardingActive(true)
                recorder.onAudioConfig(audioCfg)

                val target = FakeRecordingTarget()
                val resultDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                    recorder.results.first()
                }
                assertTrue(recorder.startRecording(target, includeAudio = false))

                recorder.onVideoFrame(videoFrame(ptsUs = 1_000_000L, keyframe = true))
                recorder.onAudioPcm(ByteArray(3840), 3840, ptsUs = 500_000L)
                recorder.onVideoFrame(videoFrame(ptsUs = 1_016_666L, keyframe = false))

                recorder.stopRecording().await()
                val saved = withTimeout(2_000L) { resultDeferred.await() } as RecordingResult.Saved

                assertFalse(saved.includesAudio)
                assertEquals(0, encoderFactoryCalls)
                assertNull(target.muxer.audioConfig)
                assertTrue(target.muxer.samples.all { it.trackIndex == 0 })
                assertEquals(listOf(0L, 16_666L), target.muxer.samples.map { it.ptsUs })
            } finally {
                recorder.close()
            }
        }

    @Test
    fun `degrades gracefully to video-only MP4 and logs warning when AAC encoder creation fails`() =
        runBlocking {
            val warnings = CopyOnWriteArrayList<String>()
            val failingEncoder = FakeAacEncoderBackend(
                startError = IllegalStateException("audio/mp4a-latm encoder unavailable")
            )
            val recorder = SessionRecorder(
                clock = FakeClock(),
                aacEncoderFactory = { failingEncoder },
                onWarning = { warnings += it }
            )
            try {
                val audioCfg = AudioConfig(48_000, 2, AudioConfig.buildOpusHead(48_000, 2))
                recorder.onVideoSize(720, 1280)
                recorder.onCodecConfig(CodecConfig(Codec.H264, avcCsd))
                recorder.setAudioForwardingActive(true)
                recorder.onAudioConfig(audioCfg)

                val target = FakeRecordingTarget()
                val resultDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                    recorder.results.first()
                }
                assertTrue(recorder.startRecording(target, includeAudio = true))

                recorder.onVideoFrame(videoFrame(ptsUs = 500_000L, keyframe = true))
                recorder.onAudioPcm(ByteArray(3840), 3840, ptsUs = 510_000L)
                recorder.onVideoFrame(videoFrame(ptsUs = 533_000L, keyframe = false))

                recorder.stopRecording().await()
                val saved = withTimeout(2_000L) { resultDeferred.await() } as RecordingResult.Saved

                assertFalse(saved.includesAudio)
                assertTrue(failingEncoder.closed)
                assertEquals(1, warnings.size)
                assertTrue(warnings.single().contains("video-only"))
                assertEquals(1, target.commitCount)
                assertEquals(0, target.discardCount)
                assertTrue(target.muxer.samples.all { it.trackIndex == 0 })
                assertEquals(2, target.muxer.samples.size)
            } finally {
                recorder.close()
            }
        }

    @Test
    fun `auto-finalizes cleanly on mid-session resolution change and session disconnect`() =
        runBlocking {
            val recorder = SessionRecorder(
                clock = FakeClock(),
                aacEncoderFactory = { FakeAacEncoderBackend() }
            )
            try {
                recorder.onVideoSize(1080, 2400)
                recorder.onCodecConfig(CodecConfig(Codec.H264, avcCsd))

                val target1 = FakeRecordingTarget(displayName = "clip1.mp4")
                val result1Deferred = async(start = CoroutineStart.UNDISPATCHED) {
                    recorder.results.first()
                }
                assertTrue(recorder.startRecording(target1))
                recorder.onVideoFrame(videoFrame(ptsUs = 100_000L, keyframe = true))
                recorder.onVideoFrame(videoFrame(ptsUs = 133_000L, keyframe = false))

                // Rotation changes video dimensions mid-clip -> auto-finalizes clip1 cleanly.
                recorder.onVideoSize(2400, 1080)
                val saved1 =
                    withTimeout(2_000L) { result1Deferred.await() } as RecordingResult.Saved
                assertEquals("clip1.mp4", saved1.displayName)
                assertEquals(1, target1.commitCount)
                assertEquals(RecordingState.Idle, recorder.state.value)

                // Start a second clip at the new dimensions, then disconnect -> auto-finalizes.
                val target2 = FakeRecordingTarget(displayName = "clip2.mp4")
                val result2Deferred = async(start = CoroutineStart.UNDISPATCHED) {
                    recorder.results.first()
                }
                assertTrue(recorder.startRecording(target2))
                recorder.onVideoFrame(videoFrame(ptsUs = 200_000L, keyframe = true))
                recorder.onSessionDisconnected()

                val saved2 =
                    withTimeout(2_000L) { result2Deferred.await() } as RecordingResult.Saved
                assertEquals("clip2.mp4", saved2.displayName)
                assertEquals(1, target2.commitCount)
                assertEquals(2400, target2.muxer.videoConfig?.width)
                assertEquals(1080, target2.muxer.videoConfig?.height)
            } finally {
                recorder.close()
            }
        }

    @Test
    fun `discards empty recording cleanly when stopped before first keyframe`() = runBlocking {
        val recorder = SessionRecorder(
            clock = FakeClock(),
            aacEncoderFactory = { FakeAacEncoderBackend() }
        )
        try {
            recorder.onVideoSize(1080, 2400)
            recorder.onCodecConfig(CodecConfig(Codec.H264, avcCsd))

            val target = FakeRecordingTarget()
            assertTrue(recorder.startRecording(target))
            recorder.onVideoFrame(videoFrame(ptsUs = 100_000L, keyframe = false))
            recorder.stopRecording().await()

            assertEquals(RecordingState.Idle, recorder.state.value)
            assertEquals(0, target.openCount)
            assertEquals(0, target.commitCount)
            assertEquals(1, target.discardCount)
        } finally {
            recorder.close()
        }
    }

    @Test
    fun `splits Annex-B AVC SPS and PPS and extracts HEVC VPS SPS PPS`() {
        val (sps, pps) = RecordingCsdSplitter.splitAvcCsd(avcCsd)
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E),
            sps
        )
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x38, 0x80.toByte()),
            pps
        )

        val singleNal = byteArrayOf(0x00, 0x00, 0x01, 0x67, 0x42)
        val (fallbackCsd, missingPps) = RecordingCsdSplitter.splitAvcCsd(singleNal)
        assertArrayEquals(singleNal, fallbackCsd)
        assertNull(missingPps)

        val hevcVpsSpsPps = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x40, 0x01, // VPS (type 32)
            0x00, 0x00, 0x00, 0x01, 0x42, 0x01, // SPS (type 33)
            0x00, 0x00, 0x00, 0x01, 0x44, 0x01 // PPS (type 34)
        )
        assertArrayEquals(hevcVpsSpsPps, RecordingCsdSplitter.extractHevcCsd(hevcVpsSpsPps))
    }
}
