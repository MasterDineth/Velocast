package com.mastersoft.velocast.client

import android.view.Surface
import com.mastersoft.velocast.protocol.AudioConfig
import com.mastersoft.velocast.protocol.ClipboardMessage
import com.mastersoft.velocast.protocol.CodecConfig
import com.mastersoft.velocast.protocol.ControlPacket
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.KeyAction
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Pong
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.protocol.VideoSize
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Facade wiring [SessionEngine], [MirrorClient], [VideoFrameQueue], [VideoDecoder],
 * [TouchPipeline], [ViewportMapper], and [SessionMetrics] into a single client-core session
 * controller.
 */
class ClientMediaSession(
    serverLauncher: ServerLauncher,
    private val scope: CoroutineScope,
    config: SessionConfig = SessionConfig(),
    private val clock: SessionClock = SystemSessionClock,
    codecFactory: DecoderCodecFactory = MediaCodecDecoderFactory,
    val frameBufferPool: FrameBufferPool = FrameBufferPool(),
    val controlPacketPool: ControlPacketPool = ControlPacketPool(),
    private val transport: StreamTransport = MirrorClient(
        frameBufferPool = frameBufferPool,
        controlPacketPool = controlPacketPool,
        clock = clock
    ),
    private val onVideoSizeChanged: (width: Int, height: Int) -> Unit = { _, _ -> },
    private val onFrameRendered: () -> Unit = {},
    unlockPinStore: UnlockPinStore? = null,
    unlockTimings: UnlockTimings = UnlockTimings(),
    val clipboardSync: ClipboardSyncController? = null,
    audioDecoderFactory: () -> OpusDecoderBackend = { AsyncMediaCodecOpusDecoder() },
    audioTrackSinkFactory: () -> AudioTrackSink = { AndroidLowLatencyAudioTrackSink() },
    aacEncoderFactory: () -> AacEncoderBackend = { AndroidMediaCodecAacEncoder() }
) {
    val metrics = SessionMetrics(clock = clock)
    val viewportMapper = ViewportMapper()
    val touchPipeline =
        TouchPipeline(transport = transport, scope = scope, viewportMapper = viewportMapper)

    private val keyframeSignal = Channel<Unit>(Channel.CONFLATED)
    private val keyframePacket = ControlPacket().apply { type = MessageType.KEYFRAME_REQ }
    private val oneShotFrameListener = java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(
        null
    )

    private var decoderConsumerJob: Job? = null
    private var keyframeSenderJob: Job? = null

    val frameQueue: VideoFrameQueue = VideoFrameQueue(
        clock = clock,
        onRequestKeyframe = { requestKeyframe("queue_overflow") },
        onFrameDropped = { metrics.recordQueueDrop() },
        onFrameSkipped = { metrics.recordSkippedNonKeyframe() }
    )

    val recorder: SessionRecorder = SessionRecorder(
        clock = clock,
        onRequestKeyframe = { reason -> requestKeyframe(reason) },
        aacEncoderFactory = aacEncoderFactory,
        onWarning = { warning ->
            defaultLogRecorderWarning(warning)
            metrics.recordDiagnosticsEvent("RECORD", warning)
        }
    )

    val audioPlayer: AudioPlayer = AudioPlayer(
        scope = scope,
        jitterBuffer = AudioJitterBuffer(clock = clock),
        decoderFactory = audioDecoderFactory,
        trackSinkFactory = audioTrackSinkFactory,
        onStateChanged = { audioStatus, muted ->
            if (audioStatus == AudioPlaybackStatus.Unavailable) {
                recorder.setAudioForwardingActive(false)
            }
            sessionEngineRef?.updateAudioState(audioStatus, muted)
        },
        initialPcmTap = AudioPcmTap { pcm, length, ptsUs ->
            recorder.onAudioPcm(pcm, length, ptsUs)
        }
    )

    @Volatile
    private var sessionEngineRef: SessionEngine? = null

    val decoder: VideoDecoder = VideoDecoder(
        codecFactory = codecFactory,
        clock = clock,
        metrics = metrics,
        onNeedKeyframe = { requestKeyframe("decoder_recovery") },
        onVideoSizeChanged = { width, height ->
            viewportMapper.updateStreamDimensions(width, height)
            onVideoSizeChanged(width, height)
        },
        onFrameRendered = {
            oneShotFrameListener.getAndSet(null)?.invoke()
            onFrameRendered()
        },
        onFatalError = { error ->
            scope.launch { sessionEngine.failWith(error) }
        }
    )

    private val frameConsumer = object : SessionFrameConsumer {
        override fun onVideoSize(videoSize: VideoSize) {
            viewportMapper.updateVideoSize(videoSize)
            decoder.onVideoSize(videoSize)
            recorder.onVideoSize(videoSize.streamWidth, videoSize.streamHeight)
            onVideoSizeChanged(videoSize.streamWidth, videoSize.streamHeight)
        }

        override fun onCodecConfig(config: CodecConfig, flags: Int) {
            decoder.onCodecConfig(config, flags)
            recorder.onCodecConfig(config)
        }

        override fun onVideoFrame(frame: ReceivedFrame) {
            metrics.recordVideoFrameReceived(frame.payloadLength)
            recorder.onVideoFrame(frame)
            frameQueue.enqueue(frame)
        }

        override fun onAudioConfig(config: AudioConfig, flags: Int) {
            recorder.onAudioConfig(config)
            audioPlayer.onAudioConfig(config)
        }

        override fun onAudioFrame(frame: ReceivedFrame) {
            audioPlayer.onAudioFrame(frame)
        }

        override fun onStatus(status: Status) {
            if (status.kind == StatusKind.DROPPED_FRAMES && status.value > 0) {
                metrics.recordQueueDrop(status.value.toLong())
                frameQueue.notifyExternalDropOrReset(sendKeyframeRequest = true)
            } else if (status.kind == StatusKind.DEGRADED && status.detail.trim() == "audio") {
                recorder.setAudioForwardingActive(false)
                audioPlayer.onAudioUnavailable()
            }
        }

        override fun onClipboard(clipboard: ClipboardMessage) {
            clipboardSync?.onHostClipboardReceived(clipboard)
        }

        override fun onPongMicros(pong: Pong, sentAtUs: Long?, receivedAtUs: Long) {
            if (sentAtUs != null) {
                metrics.recordPong(t0Us = sentAtUs, t1Us = receivedAtUs, serverUs = pong.serverUs)
            }
        }
    }

    private val lifecycleHooks = object : SessionLifecycleHooks {
        override fun onDataChannelSelected(mode: DataChannelMode, reason: String?) {
            metrics.recordDataChannel(mode, reason)
        }

        override fun onSessionNegotiated(negotiatedFeatures: Int) {
            val audioEnabled = (negotiatedFeatures and Features.AUDIO_OPUS) != 0
            audioPlayer.onSessionNegotiated(audioEnabled)
            recorder.setAudioForwardingActive(audioEnabled)
        }

        override suspend fun onBeforePause() {
            recorder.stopRecording().await()
            touchPipeline.flushCancelOnPauseOrDisconnect()
            frameQueue.clear(requestKeyframeAfter = false)
            audioPlayer.setPaused(true)
        }

        override fun onAfterResume() {
            audioPlayer.setPaused(false)
        }

        override suspend fun onBeforeDisconnect() {
            recorder.stopRecording().await()
            touchPipeline.flushCancelOnPauseOrDisconnect()
        }

        override fun onConnectionLost() {
            recorder.onSessionDisconnected()
            touchPipeline.resetOnTransportLost()
            frameQueue.clear(requestKeyframeAfter = false)
            audioPlayer.reset()
            metrics.resetConnectionSync()
            clipboardSync?.resetSessionState()
        }

        override fun onSessionEnded() {
            recorder.onSessionDisconnected()
            touchPipeline.resetOnTransportLost()
            frameQueue.clear(requestKeyframeAfter = false)
            audioPlayer.reset()
            metrics.resetConnectionSync()
            clipboardSync?.resetSessionState()
        }
    }

    val sessionEngine: SessionEngine = SessionEngine(
        serverLauncher = serverLauncher,
        transport = transport,
        parentScope = scope,
        config = config,
        clock = clock,
        surfaceController = SurfaceController { decoder.releaseSurface() },
        frameConsumer = frameConsumer,
        lifecycleHooks = lifecycleHooks,
        unlockPinStore = unlockPinStore,
        unlockTimings = unlockTimings,
        onUnlockDiagnostics = { detail -> metrics.recordDiagnosticsEvent("UNLOCK", detail) }
    )

    val state: StateFlow<SessionState> = sessionEngine.state
    val decoderState: StateFlow<DecoderState> = decoder.state
    val metricsState: StateFlow<SessionMetricsSnapshot> = metrics.state
    val audioStatus: StateFlow<AudioPlaybackStatus> = audioPlayer.status
    val isAudioMuted: StateFlow<Boolean> = audioPlayer.isMuted
    val recordingState: StateFlow<RecordingState> = recorder.state
    val recordingResults: SharedFlow<RecordingResult> = recorder.results

    init {
        sessionEngineRef = sessionEngine
        decoderConsumerJob = scope.launch {
            while (true) {
                val frame = frameQueue.receiveNext() ?: break
                decoder.feedFrame(frame)
            }
        }
        keyframeSenderJob = scope.launch {
            for (signal in keyframeSignal) {
                if (sessionEngine.state.value is SessionState.Streaming) {
                    try {
                        transport.writeControlPacket(keyframePacket)
                    } catch (_: IOException) {
                        // Liveness watchdog handles broken transport.
                    }
                }
            }
        }
    }

    fun bindSurface(surface: Surface?) {
        if (surface != null) {
            decoder.start(surface)
            decoder.attachSurface(surface)
        } else {
            decoder.releaseSurface()
        }
    }

    fun connect() {
        sessionEngine.connect()
    }

    suspend fun pause() {
        sessionEngine.pause()
    }

    suspend fun resume() {
        sessionEngine.resume()
    }

    fun retryNow() {
        sessionEngine.retryNow()
    }

    fun requestKeyframe(reason: String = "manual") {
        metrics.recordKeyframeRequest(reason)
        keyframeSignal.trySend(Unit)
    }

    fun sendKeyPress(keyCode: Int) {
        scope.launch {
            if (sessionEngine.state.value !is SessionState.Streaming) return@launch
            try {
                val packet = ControlPacket().apply {
                    type = MessageType.KEY
                    seq = 0
                    param = keyCode
                    x = 0f
                    y = 0f
                    pointer = KeyAction.DOWN.id
                }
                transport.writeControlPacket(packet)
                packet.pointer = KeyAction.UP.id
                transport.writeControlPacket(packet)
            } catch (_: IOException) {
                // Handled by session liveness monitor.
            }
        }
    }

    fun sendDeviceAction(action: DeviceAction) {
        scope.launch {
            if (sessionEngine.state.value !is SessionState.Streaming) return@launch
            try {
                val packet = ControlPacket().apply {
                    type = MessageType.ACTION
                    pointer = 0
                    seq = 0
                    param = action.id
                    x = 0f
                    y = 0f
                }
                transport.writeControlPacket(packet)
            } catch (_: IOException) {
                // Handled by session liveness monitor.
            }
        }
    }

    var nextFrameRenderedListener: (() -> Unit)?
        get() = oneShotFrameListener.get()
        set(value) {
            oneShotFrameListener.set(value)
        }

    suspend fun reconfigureStream(config: StreamConfig) {
        if (sessionEngine.state.value !is SessionState.Streaming) return
        try {
            transport.writeControl(
                ControlCommand.ConfigStream(config.bitrateBps, config.fps.toFloat(), config.scale)
            )
        } catch (_: IOException) {
            // Handled by session liveness monitor.
        }
    }

    suspend fun disconnect() {
        sessionEngine.disconnect()
    }

    fun close() {
        recorder.close()
        sessionEngine.close()
        touchPipeline.close()
        audioPlayer.close()
        frameQueue.close()
        decoder.stop()
        decoderConsumerJob?.cancel()
        keyframeSenderJob?.cancel()
        keyframeSignal.close()
    }
}

/** Sets forwarded audio mute state on [ClientMediaSession] (`S18B`). */
fun ClientMediaSession.setAudioMuted(muted: Boolean) {
    audioPlayer.setMuted(muted)
}

/** Toggles forwarded audio mute state on [ClientMediaSession] (`S18B`). */
fun ClientMediaSession.toggleAudioMute() {
    audioPlayer.toggleMute()
}

/**
 * Starts zero-reencode MP4 screen recording to [outputTarget] (`S18C`).
 * When [includeAudio] is `false`, omits the AAC audio track even if audio forwarding is active.
 */
fun ClientMediaSession.startRecording(
    outputTarget: RecordingOutputTarget,
    includeAudio: Boolean = true
): Boolean = recorder.startRecording(outputTarget, includeAudio)

/** Stops and finalizes the active screen recording, if any (`S18C`). */
fun ClientMediaSession.stopRecording() {
    recorder.stopRecording()
}
