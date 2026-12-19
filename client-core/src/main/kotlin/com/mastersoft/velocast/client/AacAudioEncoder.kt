package com.mastersoft.velocast.client

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer

/** Zero-allocation consumer of encoded AAC-LC access units emitted by [AacEncoderBackend]. */
fun interface EncodedAacSampleConsumer {
    fun onEncodedSample(data: ByteArray, offset: Int, size: Int, ptsUs: Long)
}

/**
 * Worker-thread PCM16 -> AAC-LC (`audio/mp4a-latm`) encoder backend for [SessionRecorder] (`S18C`).
 *
 * Accessed strictly on [SessionRecorder]'s dedicated muxer thread.
 */
interface AacEncoderBackend : Closeable {
    /** Starts the encoder and returns the AAC track config containing `csd-0` for [MuxerBackend]. */
    fun start(
        sampleRateHz: Int,
        channelCount: Int,
        bitrateBps: Int = RecordingAudioConfig.DEFAULT_AAC_BITRATE_BPS
    ): RecordingAudioConfig

    /** Encodes a PCM16 chunk at [ptsUs] and drains any ready AAC access units to [onSample]. */
    fun encode(
        pcm: ByteArray,
        offset: Int,
        length: Int,
        ptsUs: Long,
        onSample: EncodedAacSampleConsumer
    )

    /** Signals end-of-stream and drains remaining buffered AAC access units to [onSample]. */
    fun finish(lastPtsUs: Long, onSample: EncodedAacSampleConsumer)
}

/**
 * Synchronous Android [MediaCodec] AAC-LC (`audio/mp4a-latm`, `AACObjectLC`, 128 kbps) encoder.
 */
class AndroidMediaCodecAacEncoder : AacEncoderBackend {
    private val bufferInfo = MediaCodec.BufferInfo()
    private var codec: MediaCodec? = null
    private var sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ
    private var bytesPerPcmFrame: Int = DEFAULT_BYTES_PER_PCM_FRAME
    private var outputScratch = ByteArray(INITIAL_OUTPUT_SCRATCH_BYTES)

    override fun start(
        sampleRateHz: Int,
        channelCount: Int,
        bitrateBps: Int
    ): RecordingAudioConfig {
        close()
        require(sampleRateHz > 0) { "sampleRateHz must be positive: $sampleRateHz" }
        require(channelCount in 1..MAX_CHANNELS) { "Unsupported channelCount: $channelCount" }
        this.sampleRateHz = sampleRateHz
        this.bytesPerPcmFrame = channelCount * BYTES_PER_PCM16_SAMPLE

        val created = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var succeeded = false
        return try {
            val format = buildAacEncoderFormat(sampleRateHz, channelCount, bitrateBps)
            created.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            created.start()
            val csd0 = obtainCsd0(created, channelCount)
            codec = created
            succeeded = true
            RecordingAudioConfig(
                sampleRateHz = sampleRateHz,
                channelCount = channelCount,
                csd0 = csd0,
                bitrateBps = bitrateBps
            )
        } finally {
            if (!succeeded) {
                safeReleaseCodec(created)
            }
        }
    }

    override fun encode(
        pcm: ByteArray,
        offset: Int,
        length: Int,
        ptsUs: Long,
        onSample: EncodedAacSampleConsumer
    ) {
        val active = codec ?: return
        var cursor = offset
        var remaining = length
        var consumedBytes = 0
        var stalledPolls = 0
        while (remaining > 0 && stalledPolls < MAX_STALLED_INPUT_POLLS) {
            val inIndex = active.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (inIndex >= 0) {
                stalledPolls = 0
                val queued = queuePcmSlice(
                    active,
                    inIndex,
                    pcm,
                    cursor,
                    remaining,
                    ptsUs,
                    consumedBytes
                )
                if (queued <= 0) break
                cursor += queued
                remaining -= queued
                consumedBytes += queued
                drainOutputs(active, waitForEos = false, onSample = onSample)
            } else {
                stalledPolls += 1
                drainOutputs(active, waitForEos = false, onSample = onSample)
            }
        }
    }

    override fun finish(lastPtsUs: Long, onSample: EncodedAacSampleConsumer) {
        val active = codec ?: return
        val inIndex = active.dequeueInputBuffer(CODEC_TIMEOUT_US)
        if (inIndex >= 0) {
            active.queueInputBuffer(
                inIndex,
                0,
                0,
                lastPtsUs.coerceAtLeast(0L),
                MediaCodec.BUFFER_FLAG_END_OF_STREAM
            )
            drainOutputs(active, waitForEos = true, onSample = onSample)
        } else {
            drainOutputs(active, waitForEos = false, onSample = onSample)
        }
    }

    override fun close() {
        val active = codec ?: return
        codec = null
        safeReleaseCodec(active)
    }

    @Suppress("LongParameterList")
    private fun queuePcmSlice(
        active: MediaCodec,
        inIndex: Int,
        pcm: ByteArray,
        cursor: Int,
        remaining: Int,
        basePtsUs: Long,
        consumedBytes: Int
    ): Int {
        val inBuf = active.getInputBuffer(inIndex)
        if (inBuf == null || inBuf.remaining() <= 0) {
            active.queueInputBuffer(inIndex, 0, 0, basePtsUs, 0)
            return 0
        }
        inBuf.clear()
        val rawChunk = minOf(remaining, inBuf.remaining())
        val alignedChunk = if (rawChunk >= bytesPerPcmFrame) {
            rawChunk - (rawChunk % bytesPerPcmFrame)
        } else {
            rawChunk
        }
        inBuf.put(pcm, cursor, alignedChunk)
        val frameOffset = consumedBytes / bytesPerPcmFrame
        val slicePtsUs = basePtsUs + (frameOffset.toLong() * MICROS_PER_SECOND) / sampleRateHz
        active.queueInputBuffer(inIndex, 0, alignedChunk, slicePtsUs, 0)
        return alignedChunk
    }

    private fun obtainCsd0(active: MediaCodec, channelCount: Int): ByteArray {
        val immediate = pollForCsd0(active, timeoutUs = 0L) ?: readFormatCsd0(active)
        if (immediate != null) return immediate

        val primeBytes = AAC_FRAME_SAMPLES * channelCount * BYTES_PER_PCM16_SAMPLE
        val inIndex = active.dequeueInputBuffer(CODEC_TIMEOUT_US)
        if (inIndex >= 0) {
            val inBuf = active.getInputBuffer(inIndex)
            if (inBuf != null) {
                inBuf.clear()
                val zeroCount = minOf(primeBytes, inBuf.remaining())
                inBuf.put(ByteArray(zeroCount))
                active.queueInputBuffer(inIndex, 0, zeroCount, 0L, 0)
            }
        }
        var extracted: ByteArray? = null
        var attempt = 0
        while (extracted == null && attempt < MAX_CSD_PRIME_POLLS) {
            extracted = pollForCsd0(active, timeoutUs = CODEC_TIMEOUT_US) ?: readFormatCsd0(active)
            attempt += 1
        }
        active.flush()
        return extracted ?: throw IOException("AAC encoder did not emit csd-0")
    }

    private fun pollForCsd0(active: MediaCodec, timeoutUs: Long): ByteArray? {
        val outIndex = active.dequeueOutputBuffer(bufferInfo, timeoutUs)
        return when {
            outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                extractCsd0FromFormat(active.outputFormat)

            outIndex >= 0 -> {
                val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                val configBytes = if (isConfig && bufferInfo.size > 0) {
                    active.getOutputBuffer(outIndex)?.let { copyBufferBytes(it, bufferInfo) }
                } else {
                    null
                }
                active.releaseOutputBuffer(outIndex, false)
                configBytes ?: readFormatCsd0(active)
            }

            else -> null
        }
    }

    private fun drainOutputs(
        active: MediaCodec,
        waitForEos: Boolean,
        onSample: EncodedAacSampleConsumer
    ) {
        val timeoutUs = if (waitForEos) CODEC_TIMEOUT_US else 0L
        var emptyPolls = 0
        var done = false
        while (!done) {
            val outIndex = active.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outIndex >= 0 -> {
                    emptyPolls = 0
                    done = handleDequeuedOutput(active, outIndex, onSample)
                }

                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> emptyPolls = 0

                else -> {
                    emptyPolls += 1
                    done = !waitForEos || emptyPolls >= MAX_EOS_EMPTY_POLLS
                }
            }
        }
    }

    private fun handleDequeuedOutput(
        active: MediaCodec,
        outIndex: Int,
        onSample: EncodedAacSampleConsumer
    ): Boolean {
        val flags = bufferInfo.flags
        val isConfig = (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
        val size = bufferInfo.size
        try {
            if (!isConfig && size > 0) {
                val outBuf = active.getOutputBuffer(outIndex)
                if (outBuf != null) {
                    if (outputScratch.size < size) {
                        outputScratch = ByteArray(size)
                    }
                    outBuf.position(bufferInfo.offset)
                    outBuf.limit(bufferInfo.offset + size)
                    outBuf.get(outputScratch, 0, size)
                    onSample.onEncodedSample(outputScratch, 0, size, bufferInfo.presentationTimeUs)
                }
            }
        } finally {
            active.releaseOutputBuffer(outIndex, false)
        }
        return (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
    }

    private companion object {
        const val DEFAULT_SAMPLE_RATE_HZ = 48_000
        const val BYTES_PER_PCM16_SAMPLE = 2
        const val DEFAULT_BYTES_PER_PCM_FRAME = 4
        const val MAX_CHANNELS = 2
        const val AAC_FRAME_SAMPLES = 1_024
        const val INITIAL_OUTPUT_SCRATCH_BYTES = 2_048
        const val CODEC_TIMEOUT_US = 10_000L
        const val MICROS_PER_SECOND = 1_000_000L
        const val MAX_CSD_PRIME_POLLS = 8
        const val MAX_STALLED_INPUT_POLLS = 3
        const val MAX_EOS_EMPTY_POLLS = 6
    }
}

private const val KEY_CSD_0 = "csd-0"
private const val MAX_PCM_INPUT_BYTES = 16_384

private fun buildAacEncoderFormat(
    sampleRateHz: Int,
    channelCount: Int,
    bitrateBps: Int
): MediaFormat = MediaFormat.createAudioFormat(
    MediaFormat.MIMETYPE_AUDIO_AAC,
    sampleRateHz,
    channelCount
).apply {
    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_PCM_INPUT_BYTES)
}

private fun readFormatCsd0(active: MediaCodec): ByteArray? = try {
    extractCsd0FromFormat(active.outputFormat)
} catch (_: IllegalStateException) {
    null
}

private fun extractCsd0FromFormat(format: MediaFormat?): ByteArray? {
    val buf = format?.getByteBuffer(KEY_CSD_0)?.duplicate() ?: return null
    val remaining = buf.remaining()
    return if (remaining > 0) {
        ByteArray(remaining).also { buf.get(it) }
    } else {
        null
    }
}

private fun copyBufferBytes(outBuf: ByteBuffer, info: MediaCodec.BufferInfo): ByteArray {
    val dup = outBuf.duplicate()
    dup.position(info.offset)
    dup.limit(info.offset + info.size)
    return ByteArray(info.size).also { dup.get(it) }
}

private fun safeReleaseCodec(instance: MediaCodec) {
    try {
        instance.stop()
    } catch (_: IllegalStateException) {
        // Best-effort stop during teardown.
    } finally {
        instance.release()
    }
}
