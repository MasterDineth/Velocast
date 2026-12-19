package com.mastersoft.velocast.client

import android.util.Log
import com.mastersoft.velocast.protocol.AudioConfig
import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.CodecConfig
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Lifecycle state of [SessionRecorder] (`S18C`). */
sealed interface RecordingState {
    data object Idle : RecordingState
    data object Starting : RecordingState
    data class Recording(val startedAtMs: Long, val includesAudio: Boolean) : RecordingState
    data object Finalizing : RecordingState
}

/** One-shot outcome emitted by [SessionRecorder] when a recording saves or fails (`S18C`). */
sealed interface RecordingResult {
    data class Saved(
        val displayName: String,
        val uriString: String,
        val durationMs: Long,
        val includesAudio: Boolean
    ) : RecordingResult

    data class Failed(val reason: String) : RecordingResult
}

/** Best-effort Logcat warning logger safe under pure-JVM unit tests. */
internal fun defaultLogRecorderWarning(message: String) {
    try {
        Log.w(RECORDER_LOG_TAG, message)
    } catch (_: RuntimeException) {
        // Ignore unmocked android.util.Log in pure-JVM unit tests.
    }
}

private const val RECORDER_LOG_TAG = "SessionRecorder"

/**
 * Zero-reencode MP4 screen recorder muxing incoming H.264/HEVC video frames directly and encoding
 * optional tapped PCM16 audio into universal AAC-LC (`audio/mp4a-latm`) on a dedicated single-thread
 * writer (`S18C`).
 *
 * When [state] is [RecordingState.Idle], [onVideoFrame] and [onAudioPcm] return after a single
 * volatile read with zero allocations or payload copies.
 */
class SessionRecorder(
    clock: SessionClock = SystemSessionClock,
    private val onRequestKeyframe: (reason: String) -> Unit = {},
    aacEncoderFactory: () -> AacEncoderBackend = { AndroidMediaCodecAacEncoder() },
    onWarning: (message: String) -> Unit = ::defaultLogRecorderWarning,
    queueCapacity: Int = DEFAULT_QUEUE_CAPACITY
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val queue = ArrayBlockingQueue<RecorderEvent>(queueCapacity)
    private val gate = RecordingCaptureGate(queue)

    val state: StateFlow<RecordingState> = gate.state
    val results: SharedFlow<RecordingResult> = gate.results

    private val workerThread = Thread(
        MuxerWriterWorker(
            queue = queue,
            clock = clock,
            aacEncoderFactory = aacEncoderFactory,
            onWarning = onWarning,
            onStarted = gate::onWriterStarted,
            onFinished = gate::onWriterFinished
        ),
        WORKER_THREAD_NAME
    ).apply {
        isDaemon = true
        start()
    }

    /** Updates the cached video stream dimensions, auto-finalizing if an active clip changed size. */
    fun onVideoSize(width: Int, height: Int) = gate.onVideoSize(width, height)

    /** Updates the cached video codec CSD, auto-finalizing if codec or dimensions changed mid-clip. */
    fun onCodecConfig(config: CodecConfig) = gate.onCodecConfig(config)

    /** Marks whether audio forwarding is negotiated and healthy for the current session. */
    fun setAudioForwardingActive(active: Boolean) = gate.setAudioForwardingActive(active)

    /** Caches the latest forwarded audio configuration for subsequent recordings. */
    fun onAudioConfig(config: AudioConfig) = gate.onAudioConfig(config)

    /**
     * Hot-path video frame hook called before [VideoFrameQueue.enqueue].
     * Performs zero allocations when not recording.
     */
    fun onVideoFrame(frame: ReceivedFrame) {
        if (!gate.capturing) return
        val isKey = frame.isKeyframe
        val ready = if (gate.keyframeSeen) {
            true
        } else if (isKey) {
            gate.keyframeSeen = true
            true
        } else {
            false
        }
        val length = frame.payloadLength
        if (ready && length > 0) {
            val copy = frame.payload.copyOfRange(0, length)
            queue.offer(RecorderEvent.VideoSample(gate.activeToken, copy, frame.ptsUs, isKey))
        }
    }

    /**
     * Hot-path decoded PCM16 audio tap invoked before viewer mute attenuation.
     * Performs zero allocations when not recording or when audio recording is disabled.
     */
    fun onAudioPcm(pcm: ByteArray, length: Int, ptsUs: Long) {
        if (!gate.capturingAudio || !gate.keyframeSeen) return
        val safeLength = minOf(length, pcm.size)
        if (safeLength > 0) {
            val copy = pcm.copyOfRange(0, safeLength)
            queue.offer(RecorderEvent.PcmAudioSample(gate.activeToken, copy, ptsUs))
        }
    }

    /**
     * Starts a new recording targeting [target], requesting a keyframe from the host.
     * When [includeAudio] is `false`, produces a video-only MP4 even if audio forwarding is active.
     */
    fun startRecording(target: RecordingOutputTarget, includeAudio: Boolean = true): Boolean {
        val started = !closed.get() && gate.tryStart(target, includeAudio)
        if (started) {
            onRequestKeyframe(KEYFRAME_REASON_RECORDING)
        }
        return started
    }

    /** Stops and finalizes the active recording (or discards it if no keyframe arrived yet). */
    fun stopRecording(): Deferred<Unit> = gate.stopRecording()

    /** Finalizes any active recording and resets cached per-connection stream metadata. */
    fun onSessionDisconnected() = gate.onSessionDisconnected()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        gate.onSessionDisconnected()
        offerControlEvent(queue, RecorderEvent.Shutdown)
        try {
            workerThread.join(CLOSE_JOIN_TIMEOUT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private companion object {
        const val DEFAULT_QUEUE_CAPACITY = 128
        const val WORKER_THREAD_NAME = "velocast-mp4-muxer"
        const val KEYFRAME_REASON_RECORDING = "screen_recording"
        const val CLOSE_JOIN_TIMEOUT_MS = 2_000L
    }
}

private class RecordingCaptureGate(private val queue: ArrayBlockingQueue<RecorderEvent>) {
    private val lock = Any()
    private val tokenCounter = AtomicLong(0L)
    private val configCache = StreamConfigCache()

    private val mutableState = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state: StateFlow<RecordingState> = mutableState.asStateFlow()

    private val mutableResults = MutableSharedFlow<RecordingResult>(
        extraBufferCapacity = RESULT_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val results: SharedFlow<RecordingResult> = mutableResults.asSharedFlow()

    @Volatile
    var capturing: Boolean = false

    @Volatile
    var capturingAudio: Boolean = false

    @Volatile
    var keyframeSeen: Boolean = false

    @Volatile
    var activeToken: Long = 0L

    private var activeVideoConfig: RecordingVideoConfig? = null
    private var pendingFinalize: CompletableDeferred<Unit>? = null

    fun onVideoSize(width: Int, height: Int) {
        synchronized(lock) {
            if (configCache.shouldFinalizeForDimensions(activeVideoConfig, width, height)) {
                requestFinalizeLocked()
            }
            configCache.updateVideoSize(width, height)
        }
    }

    fun onCodecConfig(config: CodecConfig) {
        synchronized(lock) {
            val parsed = parseConfigDimensions(config)
            if (configCache.shouldFinalizeForCodec(activeVideoConfig, config.codec, parsed)) {
                requestFinalizeLocked()
            }
            configCache.updateCodecConfig(config, parsed)
        }
    }

    fun setAudioForwardingActive(active: Boolean) {
        synchronized(lock) { configCache.setAudioActive(active) }
    }

    fun onAudioConfig(config: AudioConfig) {
        synchronized(lock) { configCache.updateAudioConfig(config) }
    }

    fun tryStart(target: RecordingOutputTarget, includeAudio: Boolean): Boolean {
        val startEvent: RecorderEvent.Start? = synchronized(lock) {
            if (mutableState.value !is RecordingState.Idle) {
                null
            } else {
                val videoConfig = configCache.snapshotVideoConfig()
                if (videoConfig == null) {
                    safeDiscard(target)
                    null
                } else {
                    val audioConfig = if (includeAudio) configCache.snapshotAudioConfig() else null
                    val token = tokenCounter.incrementAndGet()
                    activeToken = token
                    activeVideoConfig = videoConfig
                    pendingFinalize = null
                    keyframeSeen = false
                    capturingAudio = audioConfig != null
                    capturing = true
                    mutableState.value = RecordingState.Starting
                    RecorderEvent.Start(
                        token = token,
                        target = target,
                        videoConfig = videoConfig,
                        audioConfig = audioConfig
                    )
                }
            }
        }
        if (startEvent != null) {
            offerControlEvent(queue, startEvent)
        }
        return startEvent != null
    }

    fun stopRecording(): Deferred<Unit> = synchronized(lock) { requestFinalizeLocked() }

    fun onSessionDisconnected() {
        synchronized(lock) {
            requestFinalizeLocked()
            configCache.clear()
        }
    }

    fun onWriterStarted(token: Long, startedAtMs: Long, includesAudio: Boolean) {
        synchronized(lock) {
            if (token == activeToken && mutableState.value is RecordingState.Starting) {
                capturingAudio = includesAudio
                mutableState.value = RecordingState.Recording(startedAtMs, includesAudio)
            }
        }
    }

    fun onWriterFinished(token: Long, result: RecordingResult?) {
        var toComplete: CompletableDeferred<Unit>? = null
        synchronized(lock) {
            if (token == activeToken) {
                capturing = false
                capturingAudio = false
                keyframeSeen = false
                activeVideoConfig = null
                mutableState.value = RecordingState.Idle
                toComplete = pendingFinalize
                pendingFinalize = null
            }
        }
        if (result != null) {
            mutableResults.tryEmit(result)
        }
        toComplete?.complete(Unit)
    }

    private fun requestFinalizeLocked(): CompletableDeferred<Unit> {
        val existing = pendingFinalize
        return when {
            existing != null -> existing

            mutableState.value is RecordingState.Idle -> COMPLETED_DEFERRED

            else -> {
                capturing = false
                capturingAudio = false
                keyframeSeen = false
                mutableState.value = RecordingState.Finalizing
                val deferred = CompletableDeferred<Unit>()
                pendingFinalize = deferred
                offerControlEvent(queue, RecorderEvent.Finalize(activeToken, deferred))
                deferred
            }
        }
    }

    private companion object {
        const val RESULT_BUFFER_CAPACITY = 8
        val COMPLETED_DEFERRED: CompletableDeferred<Unit> = CompletableDeferred(Unit)
    }
}

private class StreamConfigCache {
    private var codecConfig: CodecConfig? = null
    private var width: Int = 0
    private var height: Int = 0
    private var audioConfig: AudioConfig? = null
    private var audioActive: Boolean = false

    fun updateVideoSize(newWidth: Int, newHeight: Int) {
        if (newWidth > 0 && newHeight > 0) {
            width = newWidth
            height = newHeight
        }
    }

    fun updateCodecConfig(config: CodecConfig, parsed: StreamDimensions?) {
        codecConfig = config
        if (parsed != null && parsed.width > 0 && parsed.height > 0) {
            width = parsed.width
            height = parsed.height
        }
    }

    fun setAudioActive(active: Boolean) {
        audioActive = active
        if (!active) {
            audioConfig = null
        }
    }

    fun updateAudioConfig(config: AudioConfig) {
        audioConfig = config
    }

    fun shouldFinalizeForDimensions(
        active: RecordingVideoConfig?,
        newWidth: Int,
        newHeight: Int
    ): Boolean = active != null &&
        newWidth > 0 &&
        newHeight > 0 &&
        (active.width != newWidth || active.height != newHeight)

    fun shouldFinalizeForCodec(
        active: RecordingVideoConfig?,
        newCodec: Codec,
        parsed: StreamDimensions?
    ): Boolean = active != null && (
        active.codec != newCodec ||
            (parsed != null && (parsed.width != active.width || parsed.height != active.height))
        )

    fun snapshotVideoConfig(): RecordingVideoConfig? {
        val codec = codecConfig
        return if (codec != null && width > 0 && height > 0) {
            RecordingVideoConfig(codec.codec, width, height, codec.csd)
        } else {
            null
        }
    }

    fun snapshotAudioConfig(): AudioConfig? = if (audioActive) audioConfig else null

    fun clear() {
        codecConfig = null
        width = 0
        height = 0
        audioConfig = null
        audioActive = false
    }
}

private sealed interface RecorderEvent {
    data class Start(
        val token: Long,
        val target: RecordingOutputTarget,
        val videoConfig: RecordingVideoConfig,
        val audioConfig: AudioConfig?
    ) : RecorderEvent

    data class VideoSample(
        val token: Long,
        val data: ByteArray,
        val ptsUs: Long,
        val isKeyframe: Boolean
    ) : RecorderEvent

    data class PcmAudioSample(val token: Long, val data: ByteArray, val ptsUs: Long) : RecorderEvent

    data class Finalize(val token: Long, val done: CompletableDeferred<Unit>) : RecorderEvent
    data object Shutdown : RecorderEvent
}

private class ActiveMuxerContext(
    val token: Long,
    val target: RecordingOutputTarget,
    val videoConfig: RecordingVideoConfig,
    val audioConfig: AudioConfig?
) {
    var muxer: MuxerBackend? = null
    var aacEncoder: AacEncoderBackend? = null
    var videoTrack: Int = -1
    var audioTrack: Int = -1
    var started: Boolean = false
    var startedAtMs: Long = 0L
    var videoBasePtsUs: Long = 0L
    var lastVideoPtsUs: Long = -1L
    var videoFramesWritten: Int = 0
    var audioBaseInitialized: Boolean = false
    var audioBasePtsUs: Long = 0L
    var lastAudioInputPtsUs: Long = -1L
    var lastAudioMuxPtsUs: Long = -1L
}

private class MuxerWriterWorker(
    private val queue: ArrayBlockingQueue<RecorderEvent>,
    private val clock: SessionClock,
    private val aacEncoderFactory: () -> AacEncoderBackend,
    private val onWarning: (String) -> Unit,
    private val onStarted: (token: Long, startedAtMs: Long, includesAudio: Boolean) -> Unit,
    private val onFinished: (token: Long, result: RecordingResult?) -> Unit
) : Runnable {
    private var active: ActiveMuxerContext? = null

    override fun run() {
        var running = true
        while (running) {
            val event = try {
                queue.take()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            when (event) {
                is RecorderEvent.Start -> handleStart(event)

                is RecorderEvent.VideoSample -> handleVideoSample(event)

                is RecorderEvent.PcmAudioSample -> handleAudioSample(event)

                is RecorderEvent.Finalize -> handleFinalize(event)

                RecorderEvent.Shutdown -> {
                    finalizeCurrent(null)
                    running = false
                }
            }
        }
    }

    private fun handleStart(event: RecorderEvent.Start) {
        finalizeCurrent(null)
        active = ActiveMuxerContext(
            token = event.token,
            target = event.target,
            videoConfig = event.videoConfig,
            audioConfig = event.audioConfig
        )
    }

    private fun handleVideoSample(sample: RecorderEvent.VideoSample) {
        val ctx = active
        if (ctx == null || ctx.token != sample.token) return
        val ready = ctx.started || (sample.isKeyframe && openAndStartMuxer(ctx, sample.ptsUs))
        if (!ready) return
        val ptsUs = nextMonotonicPts(sample.ptsUs, ctx.videoBasePtsUs, ctx.lastVideoPtsUs)
        ctx.lastVideoPtsUs = ptsUs
        try {
            ctx.muxer?.writeSampleData(
                trackIndex = ctx.videoTrack,
                data = sample.data,
                offset = 0,
                size = sample.data.size,
                ptsUs = ptsUs,
                isKeyframe = sample.isKeyframe
            )
            ctx.videoFramesWritten += 1
        } catch (e: IllegalStateException) {
            failActive(ctx, e.message ?: "Video write failed")
        } catch (e: IllegalArgumentException) {
            failActive(ctx, e.message ?: "Video write failed")
        }
    }

    private fun handleAudioSample(sample: RecorderEvent.PcmAudioSample) {
        val ctx = active
        val encoder = ctx?.aacEncoder
        val matchingActive = ctx != null &&
            ctx.token == sample.token &&
            ctx.started &&
            ctx.audioTrack >= 0 &&
            encoder != null
        if (!matchingActive) return
        if (!ctx.audioBaseInitialized) {
            ctx.audioBasePtsUs = sample.ptsUs
            ctx.audioBaseInitialized = true
        }
        val inputPtsUs =
            nextMonotonicPts(sample.ptsUs, ctx.audioBasePtsUs, ctx.lastAudioInputPtsUs)
        ctx.lastAudioInputPtsUs = inputPtsUs
        try {
            encoder.encode(sample.data, 0, sample.data.size, inputPtsUs) { data, off, size, pts ->
                writeEncodedAudioSample(ctx, data, off, size, pts)
            }
        } catch (e: IllegalStateException) {
            disableActiveAudioEncoder(ctx, e.message)
        } catch (e: IllegalArgumentException) {
            disableActiveAudioEncoder(ctx, e.message)
        }
    }

    private fun disableActiveAudioEncoder(ctx: ActiveMuxerContext, detail: String?) {
        safeCloseEncoder(ctx.aacEncoder)
        ctx.aacEncoder = null
        onWarning("AAC audio encoding stopped mid-recording: ${detail ?: "codec error"}")
    }

    private fun handleFinalize(event: RecorderEvent.Finalize) {
        val ctx = active
        if (ctx != null && ctx.token == event.token) {
            finalizeCurrent(event.done)
        } else {
            event.done.complete(Unit)
        }
    }

    private fun openAndStartMuxer(ctx: ActiveMuxerContext, firstVideoPtsUs: Long): Boolean = try {
        val muxer = ctx.target.openMuxer()
        ctx.muxer = muxer
        ctx.videoTrack = muxer.addVideoTrack(ctx.videoConfig)
        ctx.audioTrack = trySetupAacAudioTrack(ctx, muxer, ctx.audioConfig)
        muxer.start()
        ctx.started = true
        ctx.videoBasePtsUs = firstVideoPtsUs
        ctx.startedAtMs = clock.monotonicMillis()
        onStarted(ctx.token, ctx.startedAtMs, ctx.audioTrack >= 0)
        true
    } catch (e: IOException) {
        failActive(ctx, e.message ?: "Could not open output")
        false
    } catch (e: IllegalStateException) {
        failActive(ctx, e.message ?: "Could not start muxer")
        false
    } catch (e: IllegalArgumentException) {
        failActive(ctx, e.message ?: "Unsupported stream format")
        false
    } catch (e: SecurityException) {
        failActive(ctx, e.message ?: "Storage access denied")
        false
    }

    private fun trySetupAacAudioTrack(
        ctx: ActiveMuxerContext,
        muxer: MuxerBackend,
        audioConfig: AudioConfig?
    ): Int {
        if (audioConfig == null) return -1
        var encoder: AacEncoderBackend? = null
        return try {
            val created = aacEncoderFactory()
            encoder = created
            val trackConfig = created.start(
                sampleRateHz = audioConfig.sampleRateHz,
                channelCount = audioConfig.channelCount,
                bitrateBps = RecordingAudioConfig.DEFAULT_AAC_BITRATE_BPS
            )
            val trackIndex = muxer.addAudioTrack(trackConfig)
            ctx.aacEncoder = created
            trackIndex
        } catch (e: IOException) {
            safeCloseEncoder(encoder)
            onWarning("AAC audio encoder unavailable, recording video-only: ${e.message}")
            -1
        } catch (e: IllegalStateException) {
            safeCloseEncoder(encoder)
            onWarning("AAC audio track setup failed, recording video-only: ${e.message}")
            -1
        } catch (e: IllegalArgumentException) {
            safeCloseEncoder(encoder)
            onWarning("AAC audio format unsupported, recording video-only: ${e.message}")
            -1
        } catch (e: UnsupportedOperationException) {
            safeCloseEncoder(encoder)
            onWarning("AAC audio track unsupported, recording video-only: ${e.message}")
            -1
        }
    }

    private fun finalizeCurrent(done: CompletableDeferred<Unit>?) {
        val ctx = active
        if (ctx == null) {
            done?.complete(Unit)
            return
        }
        active = null
        val result: RecordingResult? = if (ctx.started && ctx.videoFramesWritten > 0) {
            commitCompletedRecording(ctx)
        } else {
            safeCloseEncoder(ctx.aacEncoder)
            safeCloseMuxer(ctx.muxer)
            safeDiscard(ctx.target)
            null
        }
        onFinished(ctx.token, result)
        done?.complete(Unit)
    }

    private fun commitCompletedRecording(ctx: ActiveMuxerContext): RecordingResult = try {
        flushAudioEncoderBeforeStop(ctx, onWarning)
        ctx.muxer?.stop()
        safeCloseMuxer(ctx.muxer)
        ctx.target.commit()
        val wallMs = (clock.monotonicMillis() - ctx.startedAtMs).coerceAtLeast(0L)
        val ptsMs = (ctx.lastVideoPtsUs / MICROS_PER_MILLI).coerceAtLeast(0L)
        RecordingResult.Saved(
            displayName = ctx.target.displayName,
            uriString = ctx.target.uriString,
            durationMs = maxOf(wallMs, ptsMs),
            includesAudio = ctx.audioTrack >= 0
        )
    } catch (e: IOException) {
        safeCloseMuxer(ctx.muxer)
        safeDiscard(ctx.target)
        RecordingResult.Failed(e.message ?: "Could not save recording")
    } catch (e: IllegalStateException) {
        safeCloseMuxer(ctx.muxer)
        safeDiscard(ctx.target)
        RecordingResult.Failed(e.message ?: "Could not finalize recording")
    } catch (e: SecurityException) {
        safeCloseMuxer(ctx.muxer)
        safeDiscard(ctx.target)
        RecordingResult.Failed(e.message ?: "Storage access denied")
    }

    private fun failActive(ctx: ActiveMuxerContext, reason: String) {
        active = null
        safeCloseEncoder(ctx.aacEncoder)
        ctx.aacEncoder = null
        safeCloseMuxer(ctx.muxer)
        safeDiscard(ctx.target)
        onFinished(ctx.token, RecordingResult.Failed(reason))
    }

    private companion object {
        const val MICROS_PER_MILLI = 1_000L
    }
}

private fun writeEncodedAudioSample(
    ctx: ActiveMuxerContext,
    data: ByteArray,
    offset: Int,
    size: Int,
    encodedPtsUs: Long
) {
    val muxPtsUs = nextMonotonicPts(encodedPtsUs, 0L, ctx.lastAudioMuxPtsUs)
    ctx.lastAudioMuxPtsUs = muxPtsUs
    ctx.muxer?.writeSampleData(
        trackIndex = ctx.audioTrack,
        data = data,
        offset = offset,
        size = size,
        ptsUs = muxPtsUs,
        isKeyframe = false
    )
}

private fun flushAudioEncoderBeforeStop(ctx: ActiveMuxerContext, onWarning: (String) -> Unit) {
    val encoder = ctx.aacEncoder ?: return
    ctx.aacEncoder = null
    try {
        if (ctx.audioTrack >= 0 && ctx.audioBaseInitialized) {
            encoder.finish(ctx.lastAudioInputPtsUs.coerceAtLeast(0L)) { data, off, size, pts ->
                writeEncodedAudioSample(ctx, data, off, size, pts)
            }
        }
    } catch (e: IllegalStateException) {
        onWarning("AAC audio drain on finalize failed: ${e.message}")
    } catch (e: IllegalArgumentException) {
        onWarning("AAC audio drain on finalize failed: ${e.message}")
    } finally {
        safeCloseEncoder(encoder)
    }
}

private fun parseConfigDimensions(config: CodecConfig): StreamDimensions? = when (config.codec) {
    Codec.H264 -> H264SpsParser.parseDimensions(config.csd)
    Codec.H265 -> HevcSpsParser.parseDimensions(config.csd)
}

private fun offerControlEvent(queue: ArrayBlockingQueue<RecorderEvent>, event: RecorderEvent) {
    while (!queue.offer(event)) {
        if (queue.poll() == null) break
    }
}

private fun nextMonotonicPts(samplePtsUs: Long, basePtsUs: Long, lastPtsUs: Long): Long {
    val normalized = (samplePtsUs - basePtsUs).coerceAtLeast(0L)
    return if (lastPtsUs >= 0L && normalized <= lastPtsUs) {
        lastPtsUs + 1L
    } else {
        normalized
    }
}

private fun safeCloseEncoder(encoder: AacEncoderBackend?) {
    if (encoder == null) return
    try {
        encoder.close()
    } catch (_: IOException) {
        // Best-effort close.
    } catch (_: RuntimeException) {
        // Best-effort close.
    }
}

private fun safeCloseMuxer(muxer: MuxerBackend?) {
    if (muxer == null) return
    try {
        muxer.close()
    } catch (_: IOException) {
        // Best-effort close.
    } catch (_: IllegalStateException) {
        // Best-effort close.
    }
}

private fun safeDiscard(target: RecordingOutputTarget) {
    try {
        target.discard()
    } catch (_: IOException) {
        // Best-effort cleanup.
    } catch (_: SecurityException) {
        // Best-effort cleanup.
    }
}
