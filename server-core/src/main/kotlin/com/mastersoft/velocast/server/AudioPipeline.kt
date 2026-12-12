package com.mastersoft.velocast.server

import android.media.MediaCodec
import android.media.MediaFormat
import com.mastersoft.velocast.protocol.AudioConfig
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.server.platform.AudioCaptureFactory
import com.mastersoft.velocast.server.platform.AudioCaptureSource
import com.mastersoft.velocast.server.platform.AudioCaptureUnavailableException
import com.mastersoft.velocast.server.platform.ServerCapabilities
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Lifecycle handle for an optional session audio forwarding pipeline (`S18B`). */
interface AudioPipelineHandle : Closeable {
    fun start()
    fun pause()
    fun resume()
}

/** Encodes raw 16-bit PCM frames into Opus packets (`audio/opus`). */
interface OpusEncoderBackend : Closeable {
    fun start(sampleRateHz: Int, channelCount: Int, bitrateBps: Int)

    fun encodePcm(
        pcm: ByteArray,
        length: Int,
        ptsUs: Long,
        onPacket: (data: ByteArray, length: Int, ptsUs: Long, isConfig: Boolean) -> Unit
    )
}

/** Android `MediaCodec` (`audio/opus`) encoder running synchronously on the audio thread. */
class AndroidMediaCodecOpusEncoder(private val logger: Logger) : OpusEncoderBackend {
    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private var outputScratch = ByteArray(DEFAULT_OUTPUT_SCRATCH_BYTES)

    override fun start(sampleRateHz: Int, channelCount: Int, bitrateBps: Int) {
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_OPUS,
            sampleRateHz,
            channelCount
        ).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_BYTES)
        }
        val created = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        try {
            created.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            created.start()
            codec = created
        } catch (e: IllegalStateException) {
            created.release()
            throw e
        } catch (e: IllegalArgumentException) {
            created.release()
            throw e
        }
    }

    override fun encodePcm(
        pcm: ByteArray,
        length: Int,
        ptsUs: Long,
        onPacket: (data: ByteArray, length: Int, ptsUs: Long, isConfig: Boolean) -> Unit
    ) {
        val active = codec ?: return
        val inIndex = active.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
        if (inIndex >= 0) {
            val inBuf = active.getInputBuffer(inIndex)
            if (inBuf != null) {
                inBuf.clear()
                val toCopy = minOf(length, inBuf.remaining())
                inBuf.put(pcm, 0, toCopy)
                active.queueInputBuffer(inIndex, 0, toCopy, ptsUs, 0)
            }
        }
        drainOutputs(active, onPacket)
    }

    private fun drainOutputs(
        active: MediaCodec,
        onPacket: (data: ByteArray, length: Int, ptsUs: Long, isConfig: Boolean) -> Unit
    ) {
        var outIndex = active.dequeueOutputBuffer(bufferInfo, 0L)
        while (outIndex >= 0) {
            try {
                emitOutputBuffer(active, outIndex, onPacket)
            } finally {
                active.releaseOutputBuffer(outIndex, false)
            }
            outIndex = active.dequeueOutputBuffer(bufferInfo, 0L)
        }
    }

    private fun emitOutputBuffer(
        active: MediaCodec,
        outIndex: Int,
        onPacket: (data: ByteArray, length: Int, ptsUs: Long, isConfig: Boolean) -> Unit
    ) {
        val size = bufferInfo.size
        if (size <= 0) return
        val outBuf = active.getOutputBuffer(outIndex) ?: return
        outBuf.position(bufferInfo.offset)
        outBuf.limit(bufferInfo.offset + size)
        if (outputScratch.size < size) {
            outputScratch = ByteArray(size)
        }
        outBuf.get(outputScratch, 0, size)
        val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
        onPacket(outputScratch, size, bufferInfo.presentationTimeUs, isConfig)
    }

    override fun close() {
        val active = codec ?: return
        codec = null
        try {
            active.stop()
        } catch (e: IllegalStateException) {
            logger.debug(TAG, "Ignoring stop error on Opus encoder close", e)
        } finally {
            active.release()
        }
    }

    private companion object {
        const val TAG = "OpusEncoder"
        const val DEQUEUE_TIMEOUT_US = 10_000L
        const val MAX_INPUT_BYTES = 16 * 1024
        const val DEFAULT_OUTPUT_SCRATCH_BYTES = 4096
    }
}

/**
 * Dedicated-thread audio capture + Opus encoding pipeline (`S18B`).
 *
 * Runs completely independently of [ScreenEncoder] and control dispatch. If audio capture or
 * `audio/opus` encoding is unavailable or denied on the host device, emits a non-fatal
 * `Status(DEGRADED, BIT_AUDIO, "audio")` and terminates cleanly without affecting video mirroring.
 */
class AudioForwardingPipeline(
    private val captureFactory: AudioCaptureFactory,
    private val encoderFactory: () -> OpusEncoderBackend,
    private val frameSink: SessionFrameSink,
    private val clock: ServerClock,
    private val logger: Logger,
    private val sampleRateHz: Int = ProtocolV2.AUDIO_SAMPLE_RATE_HZ,
    private val channelCount: Int = ProtocolV2.AUDIO_CHANNEL_COUNT,
    private val bitrateBps: Int = ProtocolV2.AUDIO_BITRATE_BPS
) : AudioPipelineHandle {
    private val running = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    @Volatile
    private var paused = false

    @Volatile
    private var needsResetFlag = false

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var activeSource: AudioCaptureSource? = null

    override fun start() {
        if (closed.get() || !running.compareAndSet(false, true)) return
        workerThread = Thread(::runLoop, THREAD_NAME).apply {
            isDaemon = true
            start()
        }
    }

    override fun pause() {
        paused = true
    }

    override fun resume() {
        if (paused) {
            needsResetFlag = true
            paused = false
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        running.set(false)
        closeQuietly(activeSource)
        activeSource = null
        val thread = workerThread
        workerThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            thread.interrupt()
            try {
                thread.join(JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun runLoop() {
        val pcmChunkBytes = (sampleRateHz / CHUNKS_PER_SECOND) * channelCount * BYTES_PER_SAMPLE
        var source: AudioCaptureSource? = null
        var encoder: OpusEncoderBackend? = null
        try {
            source = captureFactory.open(sampleRateHz, channelCount, pcmChunkBytes * 2)
            activeSource = source
            encoder = encoderFactory()
            encoder.start(sampleRateHz, channelCount, bitrateBps)
            source.start()
            pumpAudioLoop(source, encoder, pcmChunkBytes)
        } catch (e: AudioCaptureUnavailableException) {
            degradeAudio("Host audio capture unavailable: ${e.message}", e)
        } catch (e: IOException) {
            if (!closed.get()) {
                degradeAudio("Opus encoder I/O error: ${e.message}", e)
            }
        } catch (e: IllegalStateException) {
            if (!closed.get()) {
                degradeAudio("Opus audio pipeline failed: ${e.message}", e)
            }
        } catch (e: IllegalArgumentException) {
            if (!closed.get()) {
                degradeAudio("Opus audio format unsupported: ${e.message}", e)
            }
        } catch (e: RuntimeException) {
            if (!closed.get()) {
                degradeAudio(
                    "Unexpected audio pipeline error (${e.javaClass.simpleName}): ${e.message}",
                    e
                )
            }
        } finally {
            activeSource = null
            closeQuietly(encoder)
            closeQuietly(source)
            running.set(false)
        }
    }

    private fun pumpAudioLoop(
        source: AudioCaptureSource,
        encoder: OpusEncoderBackend,
        pcmChunkBytes: Int
    ) {
        val pcmBuffer = ByteArray(pcmChunkBytes)
        var configSent = false
        var active = true
        while (active && running.get() && !closed.get()) {
            val read = source.read(pcmBuffer, 0, pcmChunkBytes)
            if (read <= 0) {
                if (!closed.get()) {
                    degradeAudio("AudioRecord read ended ($read)", null)
                }
                active = false
            } else if (!paused) {
                configSent = encodeAndEmitChunk(encoder, pcmBuffer, read, configSent)
            }
        }
    }

    private fun encodeAndEmitChunk(
        encoder: OpusEncoderBackend,
        pcmBuffer: ByteArray,
        read: Int,
        initialConfigSent: Boolean
    ): Boolean {
        var configSent = initialConfigSent
        val captureUs = clock.monotonicMicros().coerceAtLeast(0L)
        encoder.encodePcm(pcmBuffer, read, captureUs) { data, length, ptsUs, isConfig ->
            if (isConfig) {
                emitAudioConfig(data.copyOf(length), captureUs)
                configSent = true
            } else {
                if (!configSent) {
                    emitAudioConfig(
                        AudioConfig.buildOpusHead(sampleRateHz, channelCount),
                        captureUs
                    )
                    configSent = true
                }
                val flags = if (needsResetFlag) {
                    needsResetFlag = false
                    FrameFlags.RESET
                } else {
                    0
                }
                frameSink.enqueueAudio(
                    data = data,
                    length = length,
                    flags = flags,
                    ptsUs = ptsUs.coerceAtLeast(0L),
                    captureUs = captureUs
                )
            }
        }
        return configSent
    }

    private fun emitAudioConfig(csd: ByteArray, captureUs: Long) {
        val config = AudioConfig(
            sampleRateHz = sampleRateHz,
            channelCount = channelCount,
            csd = csd
        )
        val encoded = config.encode()
        frameSink.enqueueAudio(
            data = encoded,
            length = encoded.size,
            flags = FrameFlags.CONFIG,
            ptsUs = 0L,
            captureUs = captureUs
        )
    }

    private fun degradeAudio(reason: String, cause: Throwable?) {
        logger.warn(TAG, reason, cause)
        frameSink.enqueuePriority(
            Status(StatusKind.DEGRADED, ServerCapabilities.BIT_AUDIO, ServerCapabilities.CAP_AUDIO)
        )
    }

    private fun closeQuietly(closeable: Closeable?) {
        if (closeable == null) return
        try {
            closeable.close()
        } catch (e: IOException) {
            logger.debug(TAG, "Ignoring audio close error", e)
        }
    }

    private companion object {
        const val TAG = "AudioForwardingPipeline"
        const val THREAD_NAME = "velocast-audio"
        const val CHUNKS_PER_SECOND = 50
        const val BYTES_PER_SAMPLE = 2
        const val JOIN_TIMEOUT_MS = 300L
    }
}
