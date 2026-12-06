package com.mastersoft.velocast.server

import android.media.MediaCodec
import android.view.Surface
import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.CodecConfig
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.protocol.Validators
import com.mastersoft.velocast.protocol.VideoSize
import com.mastersoft.velocast.server.platform.CaptureSession
import com.mastersoft.velocast.server.platform.FakeContext
import com.mastersoft.velocast.server.platform.PlatformContext
import com.mastersoft.velocast.server.platform.VirtualDisplayBridge
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.roundToInt

/**
 * Abstraction over display geometry queries and mirror surface capture so [ScreenEncoder] can be
 * verified in both unit tests and unprivileged instrumentation tests.
 */
interface CaptureBackend {
    fun queryDisplayGeometry(): DisplayGeometry
    fun startCapture(surface: Surface, width: Int, height: Int): Closeable
}

class VirtualDisplayCaptureBackend(
    private val logger: Logger,
    private val platformContext: PlatformContext = FakeContext()
) : CaptureBackend {
    override fun queryDisplayGeometry(): DisplayGeometry =
        VirtualDisplayBridge(logger, platformContext).queryDefaultDisplayGeometry()

    override fun startCapture(surface: Surface, width: Int, height: Int): Closeable {
        val bridge = VirtualDisplayBridge(logger, platformContext)
        bridge.startMirroring(surface, width, height)
        return bridge
    }
}

/** Initial stream options for [ScreenEncoder]. */
data class StreamOptions(
    val bitrateBps: Int = DEFAULT_BITRATE_BPS,
    val fps: Int = DEFAULT_FPS,
    val resolutionScale: Float = DEFAULT_SCALE,
    val bitrateMode: BitrateMode = BitrateMode.DEFAULT,
    val codec: Codec = Codec.H264,
    val preferredCodecName: String? = null,
    val adaptiveBitrate: Boolean = true
) {
    init {
        Validators.bitrateBps(bitrateBps)
        Validators.fps(fps.toFloat())
        Validators.scale(resolutionScale)
    }

    companion object {
        const val DEFAULT_BITRATE_BPS = 8_000_000
        const val DEFAULT_FPS = 60
        const val DEFAULT_SCALE = 1.0f
    }
}

/**
 * Hardware H.264/AVC and optional H.265/HEVC encoder pipeline backed by [LiveEncoderCodec],
 * [CaptureBackend], and non-blocking [SessionFrameSink] (FUN-01, FUN-02, PERF-01, PERF-04,
 * PERF-05, PERF-08, PERF-09, PERF-11).
 */
class ScreenEncoder(
    initialDisplay: DisplayGeometry,
    private val frameSink: SessionFrameSink,
    private val clock: ServerClock,
    private val logger: Logger,
    options: StreamOptions = StreamOptions(),
    private val captureBackend: CaptureBackend = VirtualDisplayCaptureBackend(logger),
    private val encoderFactory: EncoderSessionFactory = AndroidEncoderSessionFactory,
    private val onGeometryChanged: (DisplayGeometry) -> Unit = {}
) : MediaPipeline {
    private val stateLock = ReentrantLock()
    private val stateChanged = stateLock.newCondition()
    private var displayGeometry: DisplayGeometry = initialDisplay
    private var bitrateBps: Int = options.bitrateBps
    private var fps: Int = options.fps
    private var resolutionScale: Float = options.resolutionScale
    private val bitrateMode: BitrateMode = options.bitrateMode
    private var activeCodecChoice: Codec = options.codec
    private var preferredCodecName: String? = options.preferredCodecName
    private val adaptiveBitrateEnabled: Boolean = options.adaptiveBitrate

    private var started = false
    private var stopped = false
    private var paused = false
    private var reconfigureRequested = false
    private var pendingRotation = false
    private var pendingIdrChange: PendingIdrChange? = null
    private val pendingSyncFrame = AtomicBoolean(false)
    private val lastCaptureUs = AtomicLong(0L)
    private var activeCodec: LiveEncoderCodec? = null
    private var activeEncodeWidth = 0
    private var activeEncodeHeight = 0
    private var reusableCapture: Closeable? = null
    private var workerThread: Thread? = null
    private val abrLock = Any()
    private val abrController = AdaptiveBitrateController(options.bitrateBps)
    private val latestClientRttMs = AtomicLong(-1L)

    private val rotationStateMachine = RotationStateMachine(
        initialGeometry = initialDisplay,
        clock = clock,
        queryGeometry = { captureBackend.queryDisplayGeometry() }
    )

    override fun start() {
        stateLock.withLock {
            if (started || stopped) return
            started = true
            workerThread = Thread(::runLoop, "velocast-encoder-${nextId.getAndIncrement()}").apply {
                isDaemon = true
                start()
            }
        }
    }

    override fun pause() {
        stateLock.withLock {
            if (stopped || paused) return
            paused = true
            stateChanged.signalAll()
        }
        frameSink.clearMediaQueue()
    }

    override fun resume() {
        pendingSyncFrame.set(true)
        stateLock.withLock {
            if (stopped || !paused) return
            paused = false
            stateChanged.signalAll()
        }
    }

    override fun notifyRotationChanged() {
        rotationStateMachine.notifyRotationChanged()
    }

    override fun onClientRttSample(rttMs: Long) {
        if (rttMs > 0L) {
            latestClientRttMs.set(rttMs)
        }
    }

    override fun requestKeyframe() {
        pendingSyncFrame.set(true)
        val codec = stateLock.withLock { activeCodec } ?: return
        codec.requestSyncFrame()
    }

    override fun reconfigure(bitrateBps: Int, fps: Int, scale: Float) {
        Validators.bitrateBps(bitrateBps)
        Validators.fps(fps.toFloat())
        Validators.scale(scale)

        synchronized(abrLock) {
            abrController.updateCeiling(bitrateBps)
            abrController.resetBaseline(bitrateBps, frameSink.totalDroppedVideoFrames)
        }
        val action = planReconfigureLocked(bitrateBps, fps, scale)
        EncoderStateHelpers.executeReconfigureAction(
            plan = action,
            pendingSyncFrame = pendingSyncFrame,
            frameSink = frameSink,
            onHotSwapFallback = {
                stateLock.withLock {
                    pendingIdrChange = null
                    reconfigureRequested = true
                    stateChanged.signalAll()
                }
            }
        )
    }

    override fun close() {
        val threadToJoin: Thread?
        val leftoverCapture: Closeable?
        stateLock.withLock {
            if (stopped) return
            stopped = true
            threadToJoin = workerThread
            leftoverCapture = reusableCapture.also { reusableCapture = null }
            stateChanged.signalAll()
        }
        EncoderGeometryHelpers.closeQuietly(leftoverCapture, logger)
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try {
                threadToJoin.join()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                logger.warn(TAG, "Interrupted waiting for encoder shutdown", e)
            }
        }
    }

    private fun planReconfigureLocked(bitrateBps: Int, fps: Int, scale: Float): ReconfigurePlan =
        stateLock.withLock {
            val fpsChanged = fps != this.fps
            val targetW =
                EncoderGeometryHelpers.alignTo16((displayGeometry.width * scale).roundToInt())
            val targetH =
                EncoderGeometryHelpers.alignTo16((displayGeometry.height * scale).roundToInt())
            val sizeChanged = activeEncodeWidth > 0 &&
                (targetW != activeEncodeWidth || targetH != activeEncodeHeight)
            val scaleChanged = kotlin.math.abs(scale - this.resolutionScale) > SCALE_EPSILON
            val bitrateChanged = bitrateBps != this.bitrateBps

            this.bitrateBps = bitrateBps
            this.fps = fps
            this.resolutionScale = scale

            val codec = activeCodec
            when {
                codec == null -> ReconfigurePlan.NoOp

                !fpsChanged && !scaleChanged && !sizeChanged ->
                    if (bitrateChanged) {
                        ReconfigurePlan.BitrateOnly(codec, bitrateBps)
                    } else {
                        ReconfigurePlan.NoOp
                    }

                !sizeChanged || codec.supportsDynamicScaleAtIdr -> {
                    pendingIdrChange = PendingIdrChange(
                        bitrateBps = bitrateBps,
                        fps = fps,
                        scale = scale,
                        width = targetW,
                        height = targetH,
                        sizeChanged = sizeChanged
                    )
                    ReconfigurePlan.ApplyAtIdr(codec)
                }

                else -> {
                    pendingIdrChange = null
                    reconfigureRequested = true
                    stateChanged.signalAll()
                    ReconfigurePlan.HotSwap
                }
            }
        }

    private fun runLoop() {
        var isReset = false
        var keepRunning = true
        try {
            while (keepRunning &&
                EncoderStateHelpers.waitUntilActiveOrStopped(
                    stateLock,
                    stateChanged,
                    { stopped },
                    { paused },
                    logger
                )
            ) {
                val config = stateLock.withLock {
                    EncoderConfig(
                        display = displayGeometry,
                        bitrateBps = bitrateBps,
                        fps = fps,
                        scale = resolutionScale,
                        codec = activeCodecChoice,
                        preferredCodecName = preferredCodecName
                    )
                }
                keepRunning = executePassSafely(config, isReset)
                if (keepRunning) {
                    stateLock.withLock {
                        reconfigureRequested = false
                        pendingRotation = false
                    }
                    isReset = true
                }
            }
        } finally {
            val leftover = stateLock.withLock {
                reusableCapture.also { reusableCapture = null }
            }
            EncoderGeometryHelpers.closeQuietly(leftover, logger)
        }
    }

    private val passContext = PassExecutionContext(
        frameSink = frameSink,
        clock = clock,
        logger = logger,
        captureBackend = captureBackend,
        encoderFactory = encoderFactory,
        bitrateMode = bitrateMode,
        rotationStateMachine = rotationStateMachine,
        pendingSyncFrame = pendingSyncFrame,
        lastCaptureUs = lastCaptureUs,
        onGeometryChanged = onGeometryChanged,
        shouldContinue = {
            stateLock.withLock {
                !stopped && !paused && !reconfigureRequested && !pendingRotation
            }
        },
        shouldPreserveCapture = {
            stateLock.withLock {
                !stopped && !paused && !pendingRotation && reconfigureRequested
            }
        },
        takeReusableCapture = {
            stateLock.withLock { reusableCapture.also { reusableCapture = null } }
        },
        stashReusableCapture = { capture ->
            val toClose = stateLock.withLock {
                val keepSaving = !stopped && !paused && !pendingRotation
                if (keepSaving && reconfigureRequested) {
                    reusableCapture.also { reusableCapture = capture }
                } else {
                    capture
                }
            }
            EncoderGeometryHelpers.closeQuietly(toClose, logger)
        },
        consumePendingIdrChange = {
            stateLock.withLock { pendingIdrChange.also { pendingIdrChange = null } }
        },
        requestHotSwap = {
            stateLock.withLock {
                pendingIdrChange = null
                reconfigureRequested = true
                stateChanged.signalAll()
            }
        },
        tickAdaptiveBitrate = { codec ->
            EncoderStateHelpers.evaluateAdaptiveBitrate(
                enabled = adaptiveBitrateEnabled,
                codec = codec,
                abrLock = abrLock,
                abrController = abrController,
                latestClientRttMs = latestClientRttMs,
                clock = clock,
                frameSink = frameSink
            ) { newBps -> stateLock.withLock { bitrateBps = newBps } }
        },
        onDisplayUpdated = { live ->
            stateLock.withLock { displayGeometry.also { displayGeometry = live } }
        },
        onRotationDetected = { rotated ->
            stateLock.withLock {
                displayGeometry = rotated
                pendingRotation = true
            }
            onGeometryChanged(rotated)
        },
        onActiveCodecChanged = { codec, w, h ->
            stateLock.withLock {
                activeCodec = codec
                activeEncodeWidth = w
                activeEncodeHeight = h
            }
        }
    )

    private fun executePassSafely(config: EncoderConfig, sendReset: Boolean): Boolean = try {
        EncoderPassRunner(passContext).runSingleCodecPass(config, sendReset)
        true
    } catch (e: UnsupportedPlatformException) {
        logger.error(TAG, "Display bridge unsupported on this device", e)
        false
    } catch (e: MediaCodec.CodecException) {
        logger.error(TAG, "MediaCodec failure; stopping encoder", e)
        false
    } catch (e: IllegalStateException) {
        logger.error(TAG, "Encoder illegal state; stopping encoder", e)
        false
    } catch (e: IOException) {
        logger.info(TAG, "Video stream write ended", e)
        false
    }

    companion object {
        private const val TAG = "ScreenEncoder"
        private const val SCALE_EPSILON = 0.02f
        private val nextId = AtomicInteger(1)
    }
}

private sealed interface ReconfigurePlan {
    data object NoOp : ReconfigurePlan
    data class BitrateOnly(val codec: LiveEncoderCodec, val bitrateBps: Int) : ReconfigurePlan
    data class ApplyAtIdr(val codec: LiveEncoderCodec) : ReconfigurePlan
    data object HotSwap : ReconfigurePlan
}

private data class PendingIdrChange(
    val bitrateBps: Int,
    val fps: Int,
    val scale: Float,
    val width: Int,
    val height: Int,
    val sizeChanged: Boolean
)

private data class EncoderConfig(
    val display: DisplayGeometry,
    val bitrateBps: Int,
    val fps: Int,
    val scale: Float,
    val codec: Codec,
    val preferredCodecName: String?
)

private class PassExecutionContext(
    val frameSink: SessionFrameSink,
    val clock: ServerClock,
    val logger: Logger,
    val captureBackend: CaptureBackend,
    val encoderFactory: EncoderSessionFactory,
    val bitrateMode: BitrateMode,
    val rotationStateMachine: RotationStateMachine,
    val pendingSyncFrame: AtomicBoolean,
    val lastCaptureUs: AtomicLong,
    val onGeometryChanged: (DisplayGeometry) -> Unit,
    val shouldContinue: () -> Boolean,
    val shouldPreserveCapture: () -> Boolean,
    val takeReusableCapture: () -> Closeable?,
    val stashReusableCapture: (Closeable?) -> Unit,
    val consumePendingIdrChange: () -> PendingIdrChange?,
    val requestHotSwap: () -> Unit,
    val tickAdaptiveBitrate: (LiveEncoderCodec) -> Unit,
    val onDisplayUpdated: (DisplayGeometry) -> DisplayGeometry,
    val onRotationDetected: (DisplayGeometry) -> Unit,
    val onActiveCodecChanged: (LiveEncoderCodec?, Int, Int) -> Unit
)

private class EncoderPassRunner(private val ctx: PassExecutionContext) {
    fun runSingleCodecPass(config: EncoderConfig, sendReset: Boolean) {
        var codec: LiveEncoderCodec? = null
        var inputSurface: Surface? = null
        var captureHandle: Closeable? = ctx.takeReusableCapture()

        try {
            val liveDisplay = ctx.captureBackend.queryDisplayGeometry()
            val previousDisplay = ctx.onDisplayUpdated(liveDisplay)
            ctx.rotationStateMachine.updateBaseline(liveDisplay)
            if (liveDisplay != previousDisplay) {
                ctx.onGeometryChanged(liveDisplay)
            }

            val encodeWidth =
                EncoderGeometryHelpers.alignTo16((liveDisplay.width * config.scale).roundToInt())
            val encodeHeight =
                EncoderGeometryHelpers.alignTo16((liveDisplay.height * config.scale).roundToInt())

            codec = ctx.encoderFactory.createAndConfigure(
                encodeWidth = encodeWidth,
                encodeHeight = encodeHeight,
                bitrateBps = config.bitrateBps,
                fps = config.fps,
                bitrateMode = ctx.bitrateMode,
                requestedCodec = config.codec,
                preferredCodecName = config.preferredCodecName,
                logger = ctx.logger
            )
            inputSurface = codec.createInputSurface()
            captureHandle = EncoderGeometryHelpers.acquireOrRetargetCapture(
                ctx = ctx,
                existing = captureHandle,
                surface = inputSurface,
                width = encodeWidth,
                height = encodeHeight
            )
            codec.start()
            ctx.onActiveCodecChanged(codec, encodeWidth, encodeHeight)
            if (ctx.pendingSyncFrame.getAndSet(false)) {
                codec.requestSyncFrame()
            }

            EncoderGeometryHelpers.enqueueInitialStatus(ctx.frameSink, codec.settings)
            drainLoop(codec, liveDisplay, encodeWidth, encodeHeight, config.fps, sendReset)
        } finally {
            ctx.onActiveCodecChanged(null, 0, 0)
            if (ctx.shouldPreserveCapture()) {
                ctx.stashReusableCapture(captureHandle)
            } else {
                EncoderGeometryHelpers.closeQuietly(captureHandle, ctx.logger)
            }
            codec?.stopAndRelease(inputSurface)
        }
    }

    private fun drainLoop(
        codec: LiveEncoderCodec,
        display: DisplayGeometry,
        encodeWidth: Int,
        encodeHeight: Int,
        initialFps: Int,
        sendReset: Boolean
    ) {
        val bufferInfo = EncoderBufferInfo()
        val passState = DrainPassState(
            codecType = codec.settings.codec,
            encodeWidth = encodeWidth,
            encodeHeight = encodeHeight,
            activeFps = initialFps,
            sendReset = sendReset
        )

        while (ctx.shouldContinue()) {
            val rotated = ctx.rotationStateMachine.pollIfDue()
            if (rotated != null) {
                ctx.onRotationDetected(rotated)
                break
            }

            val outputIndex = codec.dequeueOutput(bufferInfo, DEQUEUE_TIMEOUT_US)
            if (outputIndex >= 0) {
                processOutputBuffer(codec, outputIndex, bufferInfo, display, passState)
                codec.releaseOutputBuffer(outputIndex)
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                handleOutputFormatChanged(codec, display, passState)
            }
            val nowMs = ctx.clock.monotonicMillis()
            if (nowMs - passState.lastAbrTickMs >= ABR_TICK_MS) {
                passState.lastAbrTickMs = nowMs
                ctx.tickAdaptiveBitrate(codec)
            }
        }
    }

    private fun handleOutputFormatChanged(
        codec: LiveEncoderCodec,
        display: DisplayGeometry,
        passState: DrainPassState
    ) {
        val csd = codec.extractCsdFromOutputFormat() ?: return
        passState.cachedCsd = csd
        if (!passState.sentHeader) {
            EncoderGeometryHelpers.emitStreamHeaders(
                ctx.frameSink,
                display,
                csd,
                passState,
                passState.sendReset
            )
        }
    }

    private fun processOutputBuffer(
        codec: LiveEncoderCodec,
        outputIndex: Int,
        bufferInfo: EncoderBufferInfo,
        display: DisplayGeometry,
        passState: DrainPassState
    ) {
        val outputBuffer = codec.getOutputBuffer(outputIndex)
        if (outputBuffer == null || bufferInfo.size <= 0) return

        val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
        val isKey = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
        if (isConfig) {
            val bytes = EncoderGeometryHelpers.readBytes(outputBuffer, bufferInfo)
            val changed = passState.cachedCsd?.contentEquals(bytes) != true
            passState.cachedCsd = bytes
            if (!passState.sentHeader || changed) {
                EncoderGeometryHelpers.emitStreamHeaders(
                    ctx.frameSink,
                    display,
                    bytes,
                    passState,
                    passState.sendReset
                )
            }
        } else if (!isKey || applyPendingIdrReconfigure(codec, display, passState)) {
            if (ensureHeadersEmitted(codec, outputBuffer, bufferInfo, isKey, display, passState)) {
                if (!passState.sentFirstFrame && !isKey) {
                    codec.requestSyncFrame()
                } else if (!shouldDropForFpsPace(bufferInfo, isKey, passState)) {
                    enqueueEncodedFrame(codec, outputBuffer, bufferInfo, isKey, passState)
                }
            }
        }
    }

    private fun applyPendingIdrReconfigure(
        codec: LiveEncoderCodec,
        display: DisplayGeometry,
        passState: DrainPassState
    ): Boolean {
        val pending = ctx.consumePendingIdrChange() ?: return true
        val applied = codec.tryApplyAtIdr(
            width = pending.width,
            height = pending.height,
            fps = pending.fps,
            bitrateBps = pending.bitrateBps,
            sizeChanged = pending.sizeChanged
        )
        if (applied) {
            passState.activeFps = pending.fps
            if (pending.sizeChanged) {
                passState.encodeWidth = pending.width
                passState.encodeHeight = pending.height
                val csd = codec.extractCsdFromOutputFormat() ?: passState.cachedCsd
                if (csd != null) {
                    passState.cachedCsd = csd
                    EncoderGeometryHelpers.emitStreamHeaders(
                        ctx.frameSink,
                        display,
                        csd,
                        passState,
                        isReset = false
                    )
                }
            }
            ctx.frameSink.enqueuePriority(Status(StatusKind.BITRATE, pending.bitrateBps))
            ctx.frameSink.enqueuePriority(Status(StatusKind.FPS, pending.fps))
        } else {
            ctx.requestHotSwap()
        }
        return applied
    }

    private fun shouldDropForFpsPace(
        info: EncoderBufferInfo,
        isKey: Boolean,
        passState: DrainPassState
    ): Boolean {
        if (isKey || passState.lastEnqueuedPtsUs < 0L || passState.activeFps >= MAX_UNPACED_FPS) {
            return false
        }
        val minIntervalUs = (MICROS_PER_SEC / passState.activeFps) * FPS_PACE_NUM / FPS_PACE_DEN
        return (info.presentationTimeUs - passState.lastEnqueuedPtsUs) < minIntervalUs
    }

    private fun ensureHeadersEmitted(
        codec: LiveEncoderCodec,
        outputBuffer: ByteBuffer,
        info: EncoderBufferInfo,
        isKey: Boolean,
        display: DisplayGeometry,
        passState: DrainPassState
    ): Boolean {
        if (passState.sentHeader) return true
        val fallbackFromFrame = if (isKey) {
            val bytes = EncoderGeometryHelpers.readBytes(outputBuffer, info)
            when (passState.codecType) {
                Codec.H264 -> H264NalHelper.extractSpsPps(bytes, 0, bytes.size)
                Codec.H265 -> HevcNalHelper.extractVpsSpsPps(bytes, 0, bytes.size)
            }
        } else {
            null
        }
        val fallbackCsd = fallbackFromFrame
            ?: passState.cachedCsd
            ?: codec.extractCsdFromOutputFormat()
        if (fallbackCsd != null) {
            passState.cachedCsd = fallbackCsd
            EncoderGeometryHelpers.emitStreamHeaders(
                ctx.frameSink,
                display,
                fallbackCsd,
                passState,
                passState.sendReset
            )
        }
        return passState.sentHeader
    }

    private fun enqueueEncodedFrame(
        codec: LiveEncoderCodec,
        outputBuffer: ByteBuffer,
        bufferInfo: EncoderBufferInfo,
        isKey: Boolean,
        passState: DrainPassState
    ) {
        val csdToPrepend = EncoderGeometryHelpers.resolveCsdToPrepend(
            outputBuffer,
            bufferInfo,
            isKey,
            passState
        )
        val totalLen = (csdToPrepend?.size ?: 0) + bufferInfo.size
        val slot = ctx.frameSink.acquireVideoSlot(totalLen)
        var writePos = ProtocolV2.FRAME_HEADER_SIZE
        if (csdToPrepend != null) {
            csdToPrepend.copyInto(slot.buffer, writePos)
            writePos += csdToPrepend.size
        }
        outputBuffer.position(bufferInfo.offset)
        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
        outputBuffer.get(slot.buffer, writePos, bufferInfo.size)

        val resetBit = if (passState.sendReset && !passState.sentFirstFrame && isKey) {
            FrameFlags.RESET
        } else {
            0
        }
        slot.payloadLength = totalLen
        slot.flags = (if (isKey) FrameFlags.KEYFRAME else 0) or resetBit
        slot.ptsUs = bufferInfo.presentationTimeUs.coerceAtLeast(0L)
        slot.captureUs = EncoderGeometryHelpers.nextMonotonicCaptureUs(ctx.clock, ctx.lastCaptureUs)

        ctx.frameSink.enqueueVideo(slot)
        passState.sentFirstFrame = true
        passState.lastEnqueuedPtsUs = slot.ptsUs

        if (isKey) {
            ctx.pendingSyncFrame.set(false)
            passState.nonKeyAfterSyncRequest = 0
        } else if (ctx.pendingSyncFrame.get()) {
            passState.nonKeyAfterSyncRequest++
            if (passState.nonKeyAfterSyncRequest >= SYNC_RETRY_FRAMES) {
                passState.nonKeyAfterSyncRequest = 0
                codec.requestSyncFrame()
            }
        }
    }

    private companion object {
        const val DEQUEUE_TIMEOUT_US = 50_000L
        const val SYNC_RETRY_FRAMES = 2
        const val MAX_UNPACED_FPS = 60
        const val MICROS_PER_SEC = 1_000_000L
        const val FPS_PACE_NUM = 85L
        const val FPS_PACE_DEN = 100L
        const val ABR_TICK_MS = 200L
    }
}

private class DrainPassState(
    val codecType: Codec,
    var encodeWidth: Int,
    var encodeHeight: Int,
    var activeFps: Int,
    val sendReset: Boolean,
    var cachedCsd: ByteArray? = null,
    var sentHeader: Boolean = false,
    var sentFirstFrame: Boolean = false,
    var nonKeyAfterSyncRequest: Int = 0,
    var lastEnqueuedPtsUs: Long = -1L,
    var lastAbrTickMs: Long = 0L
)

private object EncoderGeometryHelpers {
    private const val TAG = "ScreenEncoder"
    private const val ALIGN_16_MASK = 15
    private const val ALIGN_16_MIN = 16

    fun alignTo16(value: Int): Int = (value and ALIGN_16_MASK.inv()).coerceAtLeast(ALIGN_16_MIN)

    fun closeQuietly(handle: Closeable?, logger: Logger) {
        if (handle == null) return
        try {
            handle.close()
        } catch (e: IOException) {
            logger.warn(TAG, "Error closing capture handle", e)
        } catch (e: IllegalStateException) {
            logger.warn(TAG, "Illegal state closing capture handle", e)
        }
    }

    fun readBytes(buffer: ByteBuffer, info: EncoderBufferInfo): ByteArray {
        val out = ByteArray(info.size)
        buffer.position(info.offset)
        buffer.limit(info.offset + info.size)
        buffer.get(out)
        return out
    }

    fun acquireOrRetargetCapture(
        ctx: PassExecutionContext,
        existing: Closeable?,
        surface: Surface,
        width: Int,
        height: Int
    ): Closeable {
        if (existing is CaptureSession && existing.retarget(surface, width, height)) {
            return existing
        }
        closeQuietly(existing, ctx.logger)
        return ctx.captureBackend.startCapture(surface, width, height)
    }

    fun enqueueInitialStatus(frameSink: SessionFrameSink, settings: SelectedEncoderSettings) {
        frameSink.enqueuePriority(
            Status(StatusKind.BITRATE, settings.bitrateBps, settings.toStatusDetail())
        )
        frameSink.enqueuePriority(Status(StatusKind.FPS, settings.fps))
    }

    fun resolveCsdToPrepend(
        outputBuffer: ByteBuffer,
        bufferInfo: EncoderBufferInfo,
        isKey: Boolean,
        passState: DrainPassState
    ): ByteArray? {
        val cached = if (isKey) passState.cachedCsd else null
        val alreadyHasParamSets = when (passState.codecType) {
            Codec.H264 -> H264NalHelper.containsSpsAndPps(
                outputBuffer,
                bufferInfo.offset,
                bufferInfo.size
            )

            Codec.H265 -> HevcNalHelper.containsVpsSpsPps(
                outputBuffer,
                bufferInfo.offset,
                bufferInfo.size
            )
        }
        return if (cached != null && !alreadyHasParamSets) cached else null
    }

    fun emitStreamHeaders(
        frameSink: SessionFrameSink,
        display: DisplayGeometry,
        csd: ByteArray,
        passState: DrainPassState,
        isReset: Boolean
    ) {
        frameSink.beginStreamGeneration(
            videoSize = VideoSize(passState.encodeWidth, passState.encodeHeight, display),
            codecConfig = CodecConfig(passState.codecType, csd),
            isReset = isReset
        )
        passState.sentHeader = true
    }

    fun nextMonotonicCaptureUs(clock: ServerClock, lastCaptureUs: AtomicLong): Long {
        val now = clock.monotonicMicros().coerceAtLeast(0L)
        while (true) {
            val prev = lastCaptureUs.get()
            val next = maxOf(prev, now)
            if (lastCaptureUs.compareAndSet(prev, next)) {
                return next
            }
        }
    }
}

private object EncoderStateHelpers {
    private const val TAG = "ScreenEncoder"

    fun executeReconfigureAction(
        plan: ReconfigurePlan,
        pendingSyncFrame: AtomicBoolean,
        frameSink: SessionFrameSink,
        onHotSwapFallback: () -> Unit
    ) {
        when (plan) {
            ReconfigurePlan.NoOp -> Unit

            is ReconfigurePlan.BitrateOnly -> {
                if (plan.codec.tryUpdateBitrate(plan.bitrateBps)) {
                    frameSink.enqueuePriority(Status(StatusKind.BITRATE, plan.bitrateBps))
                } else {
                    onHotSwapFallback()
                }
            }

            is ReconfigurePlan.ApplyAtIdr -> {
                pendingSyncFrame.set(true)
                plan.codec.requestSyncFrame()
            }

            ReconfigurePlan.HotSwap -> Unit
        }
    }

    @Suppress("LongParameterList")
    fun evaluateAdaptiveBitrate(
        enabled: Boolean,
        codec: LiveEncoderCodec,
        abrLock: Any,
        abrController: AdaptiveBitrateController,
        latestClientRttMs: AtomicLong,
        clock: ServerClock,
        frameSink: SessionFrameSink,
        onBitrateUpdated: (Int) -> Unit
    ) {
        if (!enabled) return
        val targetBps = synchronized(abrLock) {
            val rtt = latestClientRttMs.getAndSet(-1L).takeIf { it > 0L }
            abrController.evaluate(
                nowMs = clock.monotonicMillis(),
                queueDepth = frameSink.queuedVideoDepth,
                totalDroppedFrames = frameSink.totalDroppedVideoFrames,
                latestRttMs = rtt
            )
        }
        if (targetBps != null && codec.tryUpdateBitrate(targetBps)) {
            onBitrateUpdated(targetBps)
            frameSink.enqueuePriority(Status(StatusKind.BITRATE, targetBps))
        }
    }

    fun waitUntilActiveOrStopped(
        stateLock: ReentrantLock,
        stateChanged: Condition,
        isStopped: () -> Boolean,
        isPaused: () -> Boolean,
        logger: Logger
    ): Boolean {
        stateLock.withLock {
            while (!isStopped() && isPaused()) {
                try {
                    stateChanged.await()
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    logger.debug(TAG, "Encoder wait interrupted", e)
                    return false
                }
            }
            return !isStopped()
        }
    }
}
