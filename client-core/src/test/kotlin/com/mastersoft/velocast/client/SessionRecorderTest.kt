@file:Suppress("MagicNumber", "TooManyFunctions")

package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.AudioConfig
import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.CodecConfig
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.MessageType
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        var audioConfig: AudioConfig? = null
        var started = false
        var stopped = false
        var closed = false
        val samples = mutableListOf<WrittenSample>()

        override fun addVideoTrack(config: RecordingVideoConfig): Int {
            videoConfig = config
            return 0
        }

        override fun addAudioTrack(config: AudioConfig): Int {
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

    private fun audioFrame(ptsUs: Long, payload: ByteArray = byteArrayOf(9, 8, 7)): ReceivedFrame =
        ReceivedFrame(
            type = MessageType.AUDIO,
            flags = 0,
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
            opusSupported = true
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

            // Non-keyframe and audio before keyframe must be ignored.
            recorder.onVideoFrame(videoFrame(ptsUs = 900_000L, keyframe = false))
            recorder.onAudioFrame(audioFrame(ptsUs = 950_000L))

            // First keyframe anchors basePtsUs = 1_000_000L.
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
    fun `muxes video and Opus audio tracks when audio config is active`() = runBlocking {
        val clock = FakeClock(nowMs = 20_000L)
        val recorder = SessionRecorder(clock = clock, opusSupported = true)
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
            assertTrue(recorder.startRecording(target))

            recorder.onVideoFrame(videoFrame(ptsUs = 2_000_000L, keyframe = true))
            recorder.onAudioFrame(audioFrame(ptsUs = 2_005_000L))
            recorder.onAudioFrame(audioFrame(ptsUs = 2_005_000L))
            recorder.onVideoFrame(videoFrame(ptsUs = 2_033_333L, keyframe = false))

            clock.nowMs = 21_000L
            recorder.stopRecording().await()
            val saved = withTimeout(2_000L) { resultDeferred.await() } as RecordingResult.Saved

            assertTrue(saved.includesAudio)
            assertEquals(audioCfg, target.muxer.audioConfig)
            val videoSamples = target.muxer.samples.filter { it.trackIndex == 0 }
            val audioSamples = target.muxer.samples.filter { it.trackIndex == 1 }
            assertEquals(listOf(0L, 33_333L), videoSamples.map { it.ptsUs })
            assertEquals(listOf(5_000L, 5_001L), audioSamples.map { it.ptsUs })
        } finally {
            recorder.close()
        }
    }

    @Test
    fun `falls back to video-only when Opus audio track is unsupported`() = runBlocking {
        val recorder = SessionRecorder(clock = FakeClock(), opusSupported = true)
        try {
            val audioCfg = AudioConfig(48_000, 2, AudioConfig.buildOpusHead(48_000, 2))
            recorder.onVideoSize(720, 1280)
            recorder.onCodecConfig(CodecConfig(Codec.H264, avcCsd))
            recorder.setAudioForwardingActive(true)
            recorder.onAudioConfig(audioCfg)

            val muxer = FakeMuxerBackend(
                audioTrackError = IllegalArgumentException("audio/opus unsupported")
            )
            val target = FakeRecordingTarget(muxer = muxer)
            val resultDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                recorder.results.first()
            }
            assertTrue(recorder.startRecording(target))

            recorder.onVideoFrame(videoFrame(ptsUs = 500_000L, keyframe = true))
            recorder.onAudioFrame(audioFrame(ptsUs = 510_000L))
            recorder.onVideoFrame(videoFrame(ptsUs = 533_000L, keyframe = false))

            recorder.stopRecording().await()
            val saved = withTimeout(2_000L) { resultDeferred.await() } as RecordingResult.Saved

            assertFalse(saved.includesAudio)
            assertEquals(1, target.commitCount)
            assertEquals(0, target.discardCount)
            assertTrue(muxer.samples.all { it.trackIndex == 0 })
            assertEquals(2, muxer.samples.size)
        } finally {
            recorder.close()
        }
    }

    @Test
    fun `auto-finalizes cleanly on mid-session resolution change and session disconnect`() =
        runBlocking {
            val recorder = SessionRecorder(clock = FakeClock(), opusSupported = false)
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
        val recorder = SessionRecorder(clock = FakeClock(), opusSupported = true)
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
