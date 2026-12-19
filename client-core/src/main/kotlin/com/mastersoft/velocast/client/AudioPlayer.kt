package com.mastersoft.velocast.client

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import com.mastersoft.velocast.protocol.AudioConfig
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Runtime state of forwarded Opus audio playback (`S18B`). */
enum class AudioPlaybackStatus {
    Disabled,
    Waiting,
    Playing,
    Muted,
    Unavailable
}

/** Low-latency PCM playback sink (backed by Android `AudioTrack` or a test double). */
interface AudioTrackSink : Closeable {
    fun start(sampleRateHz: Int, channelCount: Int)
    fun writePcm(pcm: ByteArray, offset: Int, length: Int)
    fun setMuted(muted: Boolean)
    fun flush()
    fun pause()
    fun play()
}

/** Zero-allocation callback receiving decoded 16-bit PCM frames with microsecond PTS. */
fun interface DecodedPcmConsumer {
    fun onPcm(pcm: ByteArray, length: Int, ptsUs: Long)
}

/**
 * Optional zero-allocation PCM16 tap invoked on decoded audio *before* viewer mute attenuation
 * (`S18C`).
 */
fun interface AudioPcmTap {
    fun onPcm(pcm: ByteArray, length: Int, ptsUs: Long)
}

/** Async Opus decoder backend (backed by Android `MediaCodec` or a test double). */
interface OpusDecoderBackend : Closeable {
    fun configure(config: AudioConfig, onPcm: DecodedPcmConsumer, onError: (reason: String) -> Unit)

    fun feedPacket(data: ByteArray, length: Int, ptsUs: Long)
    fun flush()
}

/** Low-latency `AudioTrack` sink using `AudioTrack.PERFORMANCE_MODE_LOW_LATENCY`. */
class AndroidLowLatencyAudioTrackSink : AudioTrackSink {
    private var track: AudioTrack? = null

    @Volatile
    private var muted = false

    override fun start(sampleRateHz: Int, channelCount: Int) {
        close()
        val channelMask = if (channelCount == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        )
        require(minBuf > 0) { "Unsupported AudioTrack format (minBuf=$minBuf)" }
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRateHz)
            .setChannelMask(channelMask)
            .build()
        val created = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        if (created.state != AudioTrack.STATE_INITIALIZED) {
            created.release()
            throw IllegalStateException("AudioTrack failed to initialize (state=${created.state})")
        }
        created.setVolume(if (muted) 0f else 1f)
        created.play()
        track = created
    }

    override fun writePcm(pcm: ByteArray, offset: Int, length: Int) {
        val active = track ?: return
        if (muted || length <= 0) return
        active.write(pcm, offset, length, AudioTrack.WRITE_NON_BLOCKING)
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        track?.setVolume(if (muted) 0f else 1f)
    }

    override fun flush() {
        track?.flush()
    }

    override fun pause() {
        try {
            track?.pause()
            track?.flush()
        } catch (_: IllegalStateException) {
            // Best-effort pause.
        }
    }

    override fun play() {
        try {
            track?.play()
        } catch (_: IllegalStateException) {
            // Best-effort resume.
        }
    }

    override fun close() {
        val active = track ?: return
        track = null
        try {
            active.stop()
        } catch (_: IllegalStateException) {
            // Best-effort stop.
        } finally {
            active.release()
        }
    }
}

/** Asynchronous `MediaCodec` (`audio/opus`) decoder running callbacks on a dedicated thread. */
class AsyncMediaCodecOpusDecoder : OpusDecoderBackend {
    private val lock = Any()
    private val availableInputIndices = ArrayDeque<Int>(INPUT_QUEUE_CAPACITY)
    private var codec: MediaCodec? = null
    private var callbackThread: HandlerThread? = null
    private var pcmScratch = ByteArray(DEFAULT_PCM_SCRATCH_BYTES)

    override fun configure(
        config: AudioConfig,
        onPcm: DecodedPcmConsumer,
        onError: (reason: String) -> Unit
    ) {
        close()
        val thread = HandlerThread(CALLBACK_THREAD_NAME).apply { start() }
        val handler = Handler(thread.looper)
        val created = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        try {
            created.setCallback(createCallback(onPcm, onError), handler)
            created.configure(buildOpusFormat(config), null, null, 0)
            created.start()
            synchronized(lock) {
                callbackThread = thread
                codec = created
            }
        } catch (e: IllegalStateException) {
            created.release()
            thread.quitSafely()
            throw e
        } catch (e: IllegalArgumentException) {
            created.release()
            thread.quitSafely()
            throw e
        }
    }

    override fun feedPacket(data: ByteArray, length: Int, ptsUs: Long) {
        val pair = synchronized(lock) {
            val active = codec
            val index = if (active != null) availableInputIndices.removeFirstOrNull() else null
            if (active != null && index != null) active to index else null
        } ?: return
        try {
            val buf = pair.first.getInputBuffer(pair.second)
            if (buf != null) {
                buf.clear()
                val toCopy = minOf(length, buf.remaining())
                buf.put(data, 0, toCopy)
                pair.first.queueInputBuffer(pair.second, 0, toCopy, ptsUs, 0)
            }
        } catch (_: IllegalStateException) {
            // Decoder stopping or flushed concurrently.
        }
    }

    override fun flush() {
        val active = synchronized(lock) {
            availableInputIndices.clear()
            codec
        } ?: return
        try {
            active.flush()
            active.start()
        } catch (_: IllegalStateException) {
            // Ignore flush race during teardown.
        }
    }

    override fun close() {
        val toClose: Pair<MediaCodec?, HandlerThread?> = synchronized(lock) {
            availableInputIndices.clear()
            val c = codec
            val t = callbackThread
            codec = null
            callbackThread = null
            c to t
        }
        toClose.first?.let { active ->
            try {
                active.stop()
            } catch (_: IllegalStateException) {
                // Best-effort stop.
            } finally {
                active.release()
            }
        }
        toClose.second?.quitSafely()
    }

    private fun buildOpusFormat(config: AudioConfig): MediaFormat = MediaFormat.createAudioFormat(
        MediaFormat.MIMETYPE_AUDIO_OPUS,
        config.sampleRateHz,
        config.channelCount
    ).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(config.csd))
        setByteBuffer("csd-1", longLeBuffer(OPUS_PRE_SKIP_NS))
        setByteBuffer("csd-2", longLeBuffer(OPUS_SEEK_PRE_ROLL_NS))
    }

    private fun longLeBuffer(value: Long): ByteBuffer = ByteBuffer.allocate(LONG_BYTES)
        .order(ByteOrder.LITTLE_ENDIAN)
        .putLong(value)
        .apply { flip() }

    private fun createCallback(
        onPcm: DecodedPcmConsumer,
        onError: (reason: String) -> Unit
    ): MediaCodec.Callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(mc: MediaCodec, index: Int) {
            synchronized(lock) {
                if (codec === mc) {
                    availableInputIndices.addLast(index)
                }
            }
        }

        override fun onOutputBufferAvailable(
            mc: MediaCodec,
            index: Int,
            info: MediaCodec.BufferInfo
        ) {
            try {
                val size = info.size
                if (size > 0) {
                    val outBuf = mc.getOutputBuffer(index)
                    if (outBuf != null) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + size)
                        if (pcmScratch.size < size) {
                            pcmScratch = ByteArray(size)
                        }
                        outBuf.get(pcmScratch, 0, size)
                        onPcm.onPcm(pcmScratch, size, info.presentationTimeUs)
                    }
                }
            } catch (_: IllegalStateException) {
                // Ignored during teardown.
            } finally {
                try {
                    mc.releaseOutputBuffer(index, false)
                } catch (_: IllegalStateException) {
                    // Ignored during teardown.
                }
            }
        }

        override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
            onError(e.diagnosticInfo)
        }

        override fun onOutputFormatChanged(mc: MediaCodec, format: MediaFormat) = Unit
    }

    private companion object {
        const val CALLBACK_THREAD_NAME = "velocast-audio-dec"
        const val INPUT_QUEUE_CAPACITY = 16
        const val DEFAULT_PCM_SCRATCH_BYTES = 8192
        const val LONG_BYTES = 8
        const val OPUS_PRE_SKIP_NS = 6_500_000L
        const val OPUS_SEEK_PRE_ROLL_NS = 80_000_000L
    }
}

/**
 * Coordinates [AudioJitterBuffer], [OpusDecoderBackend], and [AudioTrackSink] for a session (`S18B`).
 */
class AudioPlayer(
    private val scope: CoroutineScope,
    val jitterBuffer: AudioJitterBuffer = AudioJitterBuffer(),
    private val decoderFactory: () -> OpusDecoderBackend = { AsyncMediaCodecOpusDecoder() },
    private val trackSinkFactory: () -> AudioTrackSink = { AndroidLowLatencyAudioTrackSink() },
    private val onStateChanged: (AudioPlaybackStatus, Boolean) -> Unit = { _, _ -> },
    private val consumerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    initialPcmTap: AudioPcmTap? = null
) : Closeable {
    private val lock = Any()
    private val closed = AtomicBoolean(false)
    private var decoder: OpusDecoderBackend? = null
    private var trackSink: AudioTrackSink? = null
    private var consumerJob: Job? = null
    private var configured = false

    @Volatile
    var pcmTap: AudioPcmTap? = initialPcmTap

    private val mutableMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = mutableMuted.asStateFlow()

    private val mutableStatus = MutableStateFlow(AudioPlaybackStatus.Disabled)
    val status: StateFlow<AudioPlaybackStatus> = mutableStatus.asStateFlow()

    init {
        consumerJob = scope.launch(consumerDispatcher) {
            while (true) {
                val frame = jitterBuffer.receiveNext() ?: break
                try {
                    val activeDecoder = synchronized(lock) { decoder }
                    if (activeDecoder != null && frame.payloadLength > 0) {
                        activeDecoder.feedPacket(frame.payload, frame.payloadLength, frame.ptsUs)
                    }
                } finally {
                    frame.release()
                }
            }
        }
    }

    fun onSessionNegotiated(audioEnabled: Boolean) {
        if (closed.get()) return
        val next = if (audioEnabled) AudioPlaybackStatus.Waiting else AudioPlaybackStatus.Disabled
        updateStatus(next)
    }

    fun onAudioConfig(config: AudioConfig) {
        if (closed.get()) return
        val ok = synchronized(lock) {
            releaseBackendsLocked()
            configureBackendsLocked(config)
        }
        val next = when {
            !ok -> AudioPlaybackStatus.Unavailable
            mutableMuted.value -> AudioPlaybackStatus.Muted
            else -> AudioPlaybackStatus.Playing
        }
        updateStatus(next)
    }

    fun onAudioFrame(frame: ReceivedFrame) {
        if (closed.get() || mutableStatus.value == AudioPlaybackStatus.Unavailable) {
            frame.release()
            return
        }
        jitterBuffer.enqueue(frame)
    }

    fun onAudioUnavailable() {
        synchronized(lock) {
            releaseBackendsLocked()
            jitterBuffer.clear()
        }
        updateStatus(AudioPlaybackStatus.Unavailable)
    }

    fun setMuted(muted: Boolean) {
        mutableMuted.value = muted
        synchronized(lock) {
            trackSink?.setMuted(muted)
        }
        val current = mutableStatus.value
        val next = when {
            current == AudioPlaybackStatus.Playing && muted -> AudioPlaybackStatus.Muted
            current == AudioPlaybackStatus.Muted && !muted -> AudioPlaybackStatus.Playing
            else -> current
        }
        updateStatus(next)
    }

    fun setPaused(paused: Boolean) {
        if (paused) {
            jitterBuffer.clear()
            synchronized(lock) { trackSink?.pause() }
        } else {
            synchronized(lock) {
                if (configured) {
                    decoder?.flush()
                    trackSink?.play()
                }
            }
        }
    }

    fun reset() {
        jitterBuffer.clear()
        synchronized(lock) {
            releaseBackendsLocked()
        }
        updateStatus(AudioPlaybackStatus.Disabled)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        jitterBuffer.close()
        consumerJob?.cancel()
        consumerJob = null
        synchronized(lock) {
            releaseBackendsLocked()
        }
        updateStatus(AudioPlaybackStatus.Disabled)
    }

    private fun configureBackendsLocked(config: AudioConfig): Boolean = try {
        val sink = trackSinkFactory()
        sink.setMuted(mutableMuted.value)
        sink.start(config.sampleRateHz, config.channelCount)
        val dec = decoderFactory()
        dec.configure(
            config = config,
            onPcm = DecodedPcmConsumer { pcm, len, ptsUs ->
                pcmTap?.onPcm(pcm, len, ptsUs)
                sink.writePcm(pcm, 0, len)
            },
            onError = { onAudioUnavailable() }
        )
        trackSink = sink
        decoder = dec
        configured = true
        true
    } catch (_: IOException) {
        releaseBackendsLocked()
        jitterBuffer.clear()
        false
    } catch (_: IllegalStateException) {
        releaseBackendsLocked()
        jitterBuffer.clear()
        false
    } catch (_: IllegalArgumentException) {
        releaseBackendsLocked()
        jitterBuffer.clear()
        false
    }

    private fun releaseBackendsLocked() {
        configured = false
        decoder?.close()
        decoder = null
        trackSink?.close()
        trackSink = null
    }

    private fun updateStatus(next: AudioPlaybackStatus) {
        mutableStatus.value = next
        onStateChanged(next, mutableMuted.value)
    }
}

/** Toggles audio mute state on [AudioPlayer]. */
fun AudioPlayer.toggleMute() {
    setMuted(!isMuted.value)
}
