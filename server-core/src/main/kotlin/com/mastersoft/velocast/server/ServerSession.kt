package com.mastersoft.velocast.server

import com.mastersoft.velocast.protocol.AuthProof
import com.mastersoft.velocast.protocol.Authenticator
import com.mastersoft.velocast.protocol.Bye
import com.mastersoft.velocast.protocol.ClipboardMessage
import com.mastersoft.velocast.protocol.ControlPacket
import com.mastersoft.velocast.protocol.ControlReader
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.ErrorMessage
import com.mastersoft.velocast.protocol.FrameWriter
import com.mastersoft.velocast.protocol.KeyAction
import com.mastersoft.velocast.protocol.KeyCodes
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Phase
import com.mastersoft.velocast.protocol.PingRttTokenCodec
import com.mastersoft.velocast.protocol.Pong
import com.mastersoft.velocast.protocol.ProtocolException
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SeqTracker
import com.mastersoft.velocast.protocol.ServerHandshake
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.protocol.TextInput
import com.mastersoft.velocast.protocol.TouchAction
import com.mastersoft.velocast.server.platform.ClipboardBackend
import com.mastersoft.velocast.server.platform.DeviceStateController
import com.mastersoft.velocast.server.platform.KeepAwakeController
import com.mastersoft.velocast.server.platform.SavedDeviceState
import com.mastersoft.velocast.server.platform.ServerCapabilities
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class SessionState {
    Handshaking,
    Active,
    Closing
}

/**
 * Single owner of a client connection's lifecycle and resources (sockets, protocol reader/writer,
 * [InputInjector], [MediaPipeline], rotation watcher, and [CleanUpGuardian]).
 */
class ServerSession(
    val id: Long,
    val peerSocket: PeerSocket,
    private val authenticator: Authenticator,
    private val environment: SessionEnvironment,
    private val clock: ServerClock,
    private val logger: Logger,
    private val handshakeTimer: HandshakeTimer,
    private val handshakeTimeoutMs: Long,
    private val sessionIdleTimeoutMs: Long,
    private val random: SecureRandom,
    private val onActivate: (ServerSession) -> Boolean,
    private val onAuthFailed: (InetAddress) -> Unit,
    private val onClosed: (ServerSession) -> Unit
) {
    private val stateLock = Any()

    @Volatile
    var state: SessionState = SessionState.Handshaking
        private set

    private val closedLatch = CountDownLatch(1)
    private val authFailureRecorded = AtomicBoolean(false)
    private val controlReader = ControlReader(peerSocket.inputStream)
    private val frameWriter = FrameWriter(peerSocket.outputStream)
    private val frameSink = SessionFrameSink(frameWriter, peerSocket.outputStream)
    private val seqTracker = SeqTracker()
    private val packet = ControlPacket()

    private var handshakeTimeoutHandle: AutoCloseable? = null
    private var negotiatedFeatures: Int = 0
    private var inputInjector: InputInjector? = null
    private var mediaPipeline: MediaPipeline? = null
    private var audioPipeline: AudioPipelineHandle? = null
    private var rotationWatcherHandle: Closeable? = null
    private var stateController: DeviceStateController? = null
    private var initialDeviceState: SavedDeviceState? = null
    private var cleanUpGuardian: CleanUpGuardian? = null
    private var keepAwakeController: KeepAwakeController? = null
    private var clipboardListenerHandle: Closeable? = null

    fun run() {
        try {
            val established = performHandshake()
            if (established && state == SessionState.Active) {
                runActiveSession()
            }
        } finally {
            cleanupResources()
        }
    }

    fun requestClose() {
        val timerToCancel = synchronized(stateLock) {
            if (state == SessionState.Closing) return
            state = SessionState.Closing
            handshakeTimeoutHandle.also { handshakeTimeoutHandle = null }
        }
        SessionIoHelpers.closeQuietly(timerToCancel, "handshake timer", id, logger)
        SessionIoHelpers.closeQuietly(peerSocket, "peer socket", id, logger)
    }

    fun closeAndAwait() {
        requestClose()
        try {
            closedLatch.await()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            logger.warn(TAG, "Interrupted awaiting session $id close", e)
        }
    }

    internal fun markActiveFromGuard(): Boolean = synchronized(stateLock) {
        if (state != SessionState.Handshaking) {
            false
        } else {
            state = SessionState.Active
            true
        }
    }

    private fun performHandshake(): Boolean {
        val serverNonce = ByteArray(ProtocolV2.NONCE_SIZE).also { random.nextBytes(it) }
        val handshake = ServerHandshake(authenticator, environment.capabilities, serverNonce)
        val deadlineMs = clock.monotonicMillis() + handshakeTimeoutMs
        val failOnce = {
            SessionIoHelpers.recordFailureOnce(
                authFailureRecorded,
                peerSocket.remoteAddress,
                onAuthFailed
            )
        }

        val timer = handshakeTimer.schedule(handshakeTimeoutMs) {
            val shouldFail = synchronized(stateLock) { state == SessionState.Handshaking }
            if (shouldFail) {
                logger.warn(TAG, "Session $id handshake deadline (${handshakeTimeoutMs}ms) expired")
                failOnce()
                requestClose()
            }
        }
        synchronized(stateLock) {
            if (state == SessionState.Closing) {
                SessionIoHelpers.closeQuietly(timer, "handshake timer", id, logger)
                return false
            }
            handshakeTimeoutHandle = timer
        }

        return try {
            executeHandshakeExchange(handshake, deadlineMs)
        } catch (e: ProtocolException) {
            logger.warn(TAG, "Session $id handshake rejected (${e.code})", e)
            failOnce()
            SessionIoHelpers.sendErrorQuietly(
                frameSink,
                e.code,
                e.message ?: e.code.name,
                id,
                logger
            )
            requestClose()
            false
        } catch (e: SocketTimeoutException) {
            logger.warn(TAG, "Session $id handshake timed out", e)
            failOnce()
            requestClose()
            false
        } catch (e: IOException) {
            if (state != SessionState.Closing) {
                logger.warn(TAG, "Session $id handshake I/O error", e)
                failOnce()
            }
            requestClose()
            false
        } finally {
            cancelHandshakeTimer()
        }
    }

    private fun executeHandshakeExchange(handshake: ServerHandshake, deadlineMs: Long): Boolean {
        var serverProof: AuthProof? = null
        val helloOk = SessionIoHelpers.readExpectedHandshakeMessage(
            peerSocket = peerSocket,
            controlReader = controlReader,
            packet = packet,
            expectedType = MessageType.HELLO,
            clock = clock,
            deadlineMs = deadlineMs,
            onCleanEof = {
                SessionIoHelpers.recordFailureOnce(
                    authFailureRecorded,
                    peerSocket.remoteAddress,
                    onAuthFailed
                )
            },
            onBye = { SessionIoHelpers.sendByeQuietly(frameSink, null, id, logger) }
        )
        if (helloOk) {
            val serverHello = handshake.onHello(controlReader.payload, 0, packet.payloadLength)
            frameSink.writeMessage(serverHello)
            val proofOk = SessionIoHelpers.readExpectedHandshakeMessage(
                peerSocket = peerSocket,
                controlReader = controlReader,
                packet = packet,
                expectedType = MessageType.AUTH_PROOF,
                clock = clock,
                deadlineMs = deadlineMs,
                onCleanEof = {
                    throw ProtocolException(ErrorCode.TRUNCATED, "Stream ended before AUTH_PROOF")
                },
                onBye = { SessionIoHelpers.sendByeQuietly(frameSink, null, id, logger) }
            )
            if (proofOk) {
                serverProof =
                    handshake.onClientProof(controlReader.payload, 0, packet.payloadLength)
            }
        }
        cancelHandshakeTimer()

        var established = false
        if (serverProof != null) {
            if (onActivate(this)) {
                SessionIoHelpers.activateAuthenticatedStreams(
                    serverProof = serverProof,
                    handshake = handshake,
                    controlReader = controlReader,
                    frameSink = frameSink,
                    sessionId = id,
                    logger = logger,
                    onWriteError = { requestClose() }
                )
                negotiatedFeatures = handshake.negotiatedFeatures
                established = true
            } else {
                SessionIoHelpers.sendByeQuietly(frameSink, null, id, logger)
            }
        }
        return established
    }

    private fun runActiveSession() {
        try {
            peerSocket.setSoTimeout(sessionIdleTimeoutMs.toInt())
            val deviceInfo = environment.queryDeviceInfo()
            frameSink.enqueuePriority(deviceInfo)

            val resources = setupActiveResources(deviceInfo.display.rotation, deviceInfo.display)
                ?: return

            val initialCaps = SessionCommandHelpers.reportInitialCapabilities(
                environment = environment,
                injector = resources.injector,
                hasRotationWatcher = resources.watcher != null,
                savedState = resources.savedState,
                frameSink = frameSink
            )
            resources.rescue.reportInitialRescueStatuses()
            resources.pipeline.start()
            resources.audioPipeline?.start()
            logger.info(TAG, "Session $id active for ${peerSocket.remoteAddress.hostAddress}")
            readSessionCommands(resources, initialCaps)
        } catch (e: ProtocolException) {
            logger.warn(TAG, "Session $id protocol violation: ${e.code}", e)
            SessionIoHelpers.sendErrorQuietly(
                frameSink,
                e.code,
                e.message ?: e.code.name,
                id,
                logger
            )
        } catch (e: UnsupportedPlatformException) {
            logger.error(TAG, "Session $id platform capability unsupported", e)
            SessionIoHelpers.sendErrorQuietly(
                frameSink,
                ErrorCode.SERVER_START_FAILED,
                e.message ?: "Unsupported platform",
                id,
                logger
            )
        } catch (e: SocketTimeoutException) {
            logger.info(TAG, "Session $id idle timeout (${sessionIdleTimeoutMs}ms)", e)
        } catch (e: IOException) {
            if (state != SessionState.Closing) {
                logger.info(TAG, "Session $id connection ended", e)
            }
        }
    }

    private fun setupActiveResources(
        initialRotation: Int,
        display: com.mastersoft.velocast.protocol.DisplayGeometry
    ): ActiveResources? {
        val built = SessionSetupHelpers.buildActiveResources(
            id,
            initialRotation,
            display,
            negotiatedFeatures,
            environment,
            frameSink,
            logger
        )
        val installed = synchronized(stateLock) {
            if (state == SessionState.Active) {
                inputInjector = built.resources.injector
                mediaPipeline = built.resources.pipeline
                audioPipeline = built.resources.audioPipeline
                rotationWatcherHandle = built.resources.watcher
                stateController = built.controller
                initialDeviceState = built.resources.savedState
                cleanUpGuardian = built.guardian
                keepAwakeController = built.keepAwake
                clipboardListenerHandle = built.clipboardListener
                true
            } else {
                false
            }
        }
        return if (installed) {
            built.resources
        } else {
            SessionSetupHelpers.closeAbortedSetup(built, id, logger)
            null
        }
    }

    private fun readSessionCommands(resources: ActiveResources, initialCaps: ServerCapabilities) {
        val dispatcher = SessionCommandDispatcher(
            sessionId = id,
            controlReader = controlReader,
            packet = packet,
            frameSink = frameSink,
            clock = clock,
            logger = logger,
            textProcessor = TextInputProcessor(VirtualKeyboardCharKeyMapper(logger = logger)),
            clipboardSync = resources.clipboardSync,
            pollClipboardOnPing = !resources.hasClipboardListener,
            initialInjectionDegraded = !initialCaps.inputInjection
        )
        var keepReading = true
        while (keepReading && state == SessionState.Active && !peerSocket.isClosed) {
            val hasNext = controlReader.read(packet)
            if (!hasNext) {
                keepReading = false
            } else {
                seqTracker.onSeq(packet.seq)
                keepReading = dispatcher.dispatch(
                    resources.injector,
                    resources.pipeline,
                    resources.audioPipeline,
                    resources.rescue,
                    resources.clipboard
                )
            }
        }
    }

    private fun cancelHandshakeTimer() {
        val timer = synchronized(stateLock) {
            handshakeTimeoutHandle.also { handshakeTimeoutHandle = null }
        }
        SessionIoHelpers.closeQuietly(timer, "handshake timer", id, logger)
    }

    private fun cleanupResources() {
        val timer: AutoCloseable?
        val injector: InputInjector?
        val pipeline: MediaPipeline?
        val audio: AudioPipelineHandle?
        val watcher: Closeable?
        val controller: DeviceStateController?
        val savedState: SavedDeviceState?
        val guardian: CleanUpGuardian?
        val keepAwake: KeepAwakeController?
        val clipboardListener: Closeable?
        synchronized(stateLock) {
            state = SessionState.Closing
            timer = handshakeTimeoutHandle.also { handshakeTimeoutHandle = null }
            injector = inputInjector.also { inputInjector = null }
            pipeline = mediaPipeline.also { mediaPipeline = null }
            audio = audioPipeline.also { audioPipeline = null }
            watcher = rotationWatcherHandle.also { rotationWatcherHandle = null }
            controller = stateController.also { stateController = null }
            savedState = initialDeviceState.also { initialDeviceState = null }
            guardian = cleanUpGuardian.also { cleanUpGuardian = null }
            keepAwake = keepAwakeController.also { keepAwakeController = null }
            clipboardListener = clipboardListenerHandle.also { clipboardListenerHandle = null }
        }
        SessionIoHelpers.closeQuietly(timer, "handshake timer", id, logger)
        SessionIoHelpers.closeQuietly(clipboardListener, "clipboard listener", id, logger)
        if (injector != null) {
            try {
                injector.cancelAllPointers()
            } catch (e: IllegalStateException) {
                logger.warn(TAG, "Error cancelling pointers on session $id teardown", e)
            } catch (e: InjectionDeniedException) {
                logger.debug(TAG, "Pointer cancel denied on session $id teardown", e)
            }
        }
        SessionIoHelpers.closeQuietly(watcher, "rotation watcher", id, logger)
        SessionIoHelpers.closeQuietly(audio, "audio pipeline", id, logger)
        SessionIoHelpers.closeQuietly(pipeline, "media pipeline", id, logger)
        SessionIoHelpers.closeQuietly(keepAwake, "keep-awake controller", id, logger)
        SessionIoHelpers.restoreDeviceState(controller, savedState, guardian, id, logger)
        frameSink.flushAndClose()
        controlReader.cipher?.close()
        controlReader.cipher = null
        SessionIoHelpers.closeQuietly(peerSocket, "peer socket", id, logger)
        onClosed(this)
        closedLatch.countDown()
    }

    private companion object {
        const val TAG = "ServerSession"
    }
}

private class ActiveResources(
    val injector: InputInjector,
    val pipeline: MediaPipeline,
    val audioPipeline: AudioPipelineHandle?,
    val watcher: Closeable?,
    val clipboard: ClipboardBackend?,
    val clipboardSync: ServerClipboardSync,
    val hasClipboardListener: Boolean,
    val savedState: SavedDeviceState?,
    val rescue: SessionRescueCoordinator
)

private class BuiltActiveResources(
    val resources: ActiveResources,
    val controller: DeviceStateController?,
    val keepAwake: KeepAwakeController?,
    val guardian: CleanUpGuardian?,
    val clipboardListener: Closeable?
)

private object SessionSetupHelpers {
    @Suppress("LongParameterList")
    fun buildActiveResources(
        sessionId: Long,
        initialRotation: Int,
        display: com.mastersoft.velocast.protocol.DisplayGeometry,
        negotiatedFeatures: Int,
        environment: SessionEnvironment,
        frameSink: SessionFrameSink,
        logger: Logger
    ): BuiltActiveResources {
        val injector = environment.createInjector(display)
        val controller = environment.createStateController()
        val keepAwake = environment.createKeepAwakeController()
        val rescue = SessionRescueCoordinator(
            sessionId = sessionId,
            injector = injector,
            controller = controller,
            keepAwake = keepAwake,
            keyguard = environment.createKeyguardBackend(),
            environment = environment,
            frameSink = frameSink,
            logger = logger
        )
        rescue.wakeOnConnectIfNeeded()
        val savedState = rescue.captureAndActivateKeepAwake()
        val guardian = savedState?.let {
            environment.startCleanUpGuardian(it, controller?.displayPowerSupported == true)
        }
        val lastRotation = AtomicInteger(initialRotation)
        val pipeline = environment.createMediaPipeline(
            display = display,
            sink = frameSink,
            negotiatedFeatures = negotiatedFeatures
        ) { geom ->
            injector.updateDisplaySize(geom.width, geom.height)
            if (lastRotation.getAndSet(geom.rotation) != geom.rotation) {
                frameSink.enqueuePriority(Status(StatusKind.ROTATION, geom.rotation))
            }
        }
        val audioPipeline = environment.audioPipelineFactory?.invoke(frameSink, negotiatedFeatures)
        val watcher = environment.registerRotationWatcher { pipeline.notifyRotationChanged() }
        val clipboard = environment.createClipboardBackend()
        val clipboardSync = ServerClipboardSync()
        val clipboardListener = clipboardSync.attachListener(clipboard, frameSink)
        frameSink.setOnFrameDropped { pipeline.requestKeyframe() }
        val resources = ActiveResources(
            injector = injector,
            pipeline = pipeline,
            audioPipeline = audioPipeline,
            watcher = watcher,
            clipboard = clipboard,
            clipboardSync = clipboardSync,
            hasClipboardListener = clipboardListener != null,
            savedState = savedState,
            rescue = rescue
        )
        return BuiltActiveResources(resources, controller, keepAwake, guardian, clipboardListener)
    }

    fun closeAbortedSetup(built: BuiltActiveResources, sessionId: Long, logger: Logger) {
        SessionIoHelpers.closeQuietly(
            built.clipboardListener,
            "clipboard listener",
            sessionId,
            logger
        )
        SessionIoHelpers.closeQuietly(
            built.resources.watcher,
            "rotation watcher",
            sessionId,
            logger
        )
        SessionIoHelpers.closeQuietly(
            built.resources.audioPipeline,
            "audio pipeline",
            sessionId,
            logger
        )
        SessionIoHelpers.closeQuietly(built.resources.pipeline, "media pipeline", sessionId, logger)
        SessionIoHelpers.closeQuietly(built.keepAwake, "keep-awake controller", sessionId, logger)
        SessionIoHelpers.disarmGuardianQuietly(built.guardian, sessionId, logger)
    }
}

private class SessionCommandDispatcher(
    private val sessionId: Long,
    private val controlReader: ControlReader,
    private val packet: ControlPacket,
    private val frameSink: SessionFrameSink,
    private val clock: ServerClock,
    private val logger: Logger,
    private val textProcessor: TextInputProcessor,
    private val clipboardSync: ServerClipboardSync,
    private val pollClipboardOnPing: Boolean,
    initialInjectionDegraded: Boolean
) {
    private var injectionDeniedDuringMove = false
    private var injectionDegradedReported = initialInjectionDegraded

    fun dispatch(
        injector: InputInjector,
        pipeline: MediaPipeline,
        audioPipeline: AudioPipelineHandle?,
        rescue: SessionRescueCoordinator,
        clipboard: ClipboardBackend?
    ): Boolean {
        when (packet.type) {
            MessageType.TOUCH -> dispatchTouch(injector, rescue)

            MessageType.KEY -> dispatchKey(injector, rescue)

            MessageType.TEXT -> dispatchText(injector, clipboard)

            MessageType.CLIPBOARD -> dispatchClipboard(injector, clipboard)

            MessageType.CONFIG_STREAM -> {
                pipeline.reconfigure(packet.param, packet.x.toInt(), packet.y)
            }

            MessageType.KEYFRAME_REQ -> pipeline.requestKeyframe()

            MessageType.PAUSE -> {
                injector.cancelAllPointers()
                audioPipeline?.pause()
                pipeline.pause()
                rescue.onSessionPaused()
                frameSink.enqueuePriority(Status(StatusKind.PAUSED, 1))
            }

            MessageType.RESUME -> {
                rescue.onSessionResumed()
                pipeline.resume()
                audioPipeline?.resume()
                frameSink.enqueuePriority(Status(StatusKind.PAUSED, 0))
            }

            MessageType.ACTION -> dispatchAction(injector, rescue)

            MessageType.PING -> dispatchPing(pipeline, rescue, clipboard)

            MessageType.BYE -> {
                logger.info(TAG, "Session $sessionId received BYE (code=${packet.param})")
                SessionIoHelpers.sendByeQuietly(frameSink, null, sessionId, logger)
                return false
            }

            else -> {
                throw ProtocolException(
                    ErrorCode.UNEXPECTED_MESSAGE,
                    "Unexpected message type ${packet.type} in session phase"
                )
            }
        }
        return true
    }

    private fun dispatchPing(
        pipeline: MediaPipeline,
        rescue: SessionRescueCoordinator,
        clipboard: ClipboardBackend?
    ) {
        frameSink.enqueuePriority(Pong(packet.param, clock.monotonicMicros()))
        PingRttTokenCodec.decodeRttMsOrNull(packet.param)?.let { rttMs ->
            pipeline.onClientRttSample(rttMs)
        }
        rescue.pollAndReportRescueStatus()
        if (pollClipboardOnPing) {
            clipboardSync.onHostClipboardPossiblyChanged(clipboard, frameSink)
        }
    }

    private fun dispatchKey(injector: InputInjector, rescue: SessionRescueCoordinator) {
        val action = packet.keyAction()
        runWithInjectionGuard(isMove = false) {
            injector.injectKey(packet.param, action)
        }
        if (action == KeyAction.UP) {
            if (packet.param == KeyCodes.ENTER) {
                rescue.onEnterKeyReleased()
            } else {
                rescue.pollOnInputReleased()
            }
        }
    }

    private fun dispatchTouch(injector: InputInjector, rescue: SessionRescueCoordinator) {
        val action = packet.touchAction()
        if (action == TouchAction.UP || action == TouchAction.CANCEL) {
            injectionDeniedDuringMove = false
        }
        runWithInjectionGuard(isMove = action == TouchAction.MOVE) {
            injector.handleTouch(packet.pointer, action, packet.x, packet.y)
        }
        if (action == TouchAction.UP || action == TouchAction.CANCEL) {
            rescue.pollOnInputReleased()
        }
    }

    private fun dispatchText(injector: InputInjector, clipboard: ClipboardBackend?) {
        val textInput = TextInput.decode(controlReader.payload, 0, packet.payloadLength)
        var route: TextRoute? = null
        runWithInjectionGuard(isMove = false) {
            route = textProcessor.injectText(textInput.text, injector, clipboard) { written ->
                clipboardSync.onClientSetClipboard(written)
            }
        }
        if (route == TextRoute.CLIPBOARD_UNAVAILABLE) {
            frameSink.enqueuePriority(
                Status(
                    StatusKind.DEGRADED,
                    ServerCapabilities.BIT_CLIPBOARD,
                    ServerCapabilities.CAP_CLIPBOARD
                )
            )
        }
        logger.debug(
            TAG,
            "Session $sessionId processed TEXT (${textInput.text.length} chars, route=$route)"
        )
    }

    private fun dispatchClipboard(injector: InputInjector, clipboard: ClipboardBackend?) {
        val clip = ClipboardMessage.decode(controlReader.payload, 0, packet.payloadLength)
        val ok = if (clipboard != null && clipboard.isSupported) {
            clipboardSync.onClientSetClipboard(clip.text)
            clipboard.setText(clip.text)
        } else {
            false
        }
        if (!ok) {
            frameSink.enqueuePriority(
                Status(
                    StatusKind.DEGRADED,
                    ServerCapabilities.BIT_CLIPBOARD,
                    ServerCapabilities.CAP_CLIPBOARD
                )
            )
        } else if (clip.paste) {
            runWithInjectionGuard(isMove = false) {
                injector.injectKey(InputInjector.KEYCODE_PASTE, KeyAction.DOWN, false)
                injector.injectKey(InputInjector.KEYCODE_PASTE, KeyAction.UP, false)
            }
        }
    }

    private fun dispatchAction(injector: InputInjector, rescue: SessionRescueCoordinator) {
        when (val action = packet.deviceAction()) {
            DeviceAction.DISPLAY_POWER_ON -> rescue.handleDisplayPowerAction(turnOn = true)

            DeviceAction.DISPLAY_POWER_OFF -> rescue.handleDisplayPowerAction(turnOn = false)

            DeviceAction.WAKE -> rescue.handleWakeAction { denied ->
                handleInjectionDenied(isMove = false, denied)
            }

            else -> runWithInjectionGuard(isMove = false) {
                injector.performAction(action)
            }
        }
    }

    private inline fun runWithInjectionGuard(isMove: Boolean, block: () -> Unit) {
        try {
            block()
        } catch (e: InjectionDeniedException) {
            handleInjectionDenied(isMove, e)
        }
    }

    private fun handleInjectionDenied(isMove: Boolean, error: InjectionDeniedException) {
        if (!injectionDegradedReported) {
            injectionDegradedReported = true
            frameSink.enqueuePriority(
                Status(StatusKind.DEGRADED, 0, ServerCapabilities.CAP_INPUT_INJECTION)
            )
        }
        if (!isMove || !injectionDeniedDuringMove) {
            if (isMove) injectionDeniedDuringMove = true
            logger.warn(TAG, "Session $sessionId input injection denied", error)
            val detail = SessionIoHelpers.truncateErrorDetail(
                error.message ?: "Input injection denied"
            )
            frameSink.enqueuePriority(ErrorMessage(ErrorCode.INJECTION_DENIED, false, detail))
        }
    }

    private companion object {
        const val TAG = "ServerSession"
    }
}

private object SessionCommandHelpers {
    fun reportInitialCapabilities(
        environment: SessionEnvironment,
        injector: InputInjector,
        hasRotationWatcher: Boolean,
        savedState: SavedDeviceState?,
        frameSink: SessionFrameSink
    ): ServerCapabilities {
        val caps = environment.probeCapabilities(injector, hasRotationWatcher)
        val powerVal = if (savedState?.displayPowerOn != false) 1 else 0
        frameSink.enqueuePriority(
            Status(StatusKind.DISPLAY_POWER, powerVal, caps.toStatusDetail())
        )
        for (degraded in caps.degradedStatuses()) {
            frameSink.enqueuePriority(degraded)
        }
        return caps
    }
}

private object SessionIoHelpers {
    private const val TAG = "ServerSession"

    @Suppress("LongParameterList")
    fun activateAuthenticatedStreams(
        serverProof: AuthProof,
        handshake: ServerHandshake,
        controlReader: ControlReader,
        frameSink: SessionFrameSink,
        sessionId: Long,
        logger: Logger,
        onWriteError: () -> Unit
    ) {
        frameSink.writeMessage(serverProof)
        val sessionKeys = handshake.deriveSessionKeys()
        val outboundCipher = try {
            if (sessionKeys != null) {
                controlReader.cipher = sessionKeys.newServerInboundCipher()
                sessionKeys.newServerOutboundCipher()
            } else {
                null
            }
        } finally {
            sessionKeys?.close()
        }
        controlReader.phase = Phase.SESSION
        frameSink.activateSession(
            sessionId = sessionId,
            logger = logger,
            cipher = outboundCipher,
            onWriteError = { onWriteError() }
        )
    }

    fun recordFailureOnce(
        recorded: AtomicBoolean,
        address: InetAddress,
        onAuthFailed: (InetAddress) -> Unit
    ) {
        if (recorded.compareAndSet(false, true)) {
            onAuthFailed(address)
        }
    }

    fun readExpectedHandshakeMessage(
        peerSocket: PeerSocket,
        controlReader: ControlReader,
        packet: ControlPacket,
        expectedType: MessageType,
        clock: ServerClock,
        deadlineMs: Long,
        onCleanEof: () -> Unit,
        onBye: () -> Unit
    ): Boolean {
        applyRemainingTimeout(peerSocket, clock, deadlineMs)
        var accepted = false
        if (!controlReader.read(packet)) {
            onCleanEof()
        } else if (packet.type == MessageType.BYE) {
            onBye()
        } else if (packet.type != expectedType) {
            throw ProtocolException(ErrorCode.UNEXPECTED_MESSAGE, "Expected $expectedType")
        } else {
            accepted = true
        }
        return accepted
    }

    private fun applyRemainingTimeout(
        peerSocket: PeerSocket,
        clock: ServerClock,
        deadlineMs: Long
    ) {
        val remaining = deadlineMs - clock.monotonicMillis()
        if (remaining <= 0L) {
            throw SocketTimeoutException("Handshake deadline exceeded")
        }
        peerSocket.setSoTimeout(remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }

    fun sendErrorQuietly(
        frameSink: SessionFrameSink,
        code: ErrorCode,
        detail: String,
        sessionId: Long,
        logger: Logger
    ) {
        try {
            val safeDetail = truncateErrorDetail(logger.redactor.redact(detail))
            frameSink.writeMessage(ErrorMessage(code, true, safeDetail))
        } catch (e: IOException) {
            logger.debug(TAG, "Failed sending ERROR ($code) on session $sessionId", e)
        } catch (e: ProtocolException) {
            logger.warn(TAG, "Failed formatting ERROR ($code) on session $sessionId", e)
        }
    }

    fun sendByeQuietly(
        frameSink: SessionFrameSink,
        code: ErrorCode?,
        sessionId: Long,
        logger: Logger
    ) {
        try {
            frameSink.writeMessage(Bye(code))
        } catch (e: IOException) {
            logger.debug(TAG, "Failed sending BYE on session $sessionId", e)
        }
    }

    fun restoreDeviceState(
        controller: DeviceStateController?,
        savedState: SavedDeviceState?,
        guardian: CleanUpGuardian?,
        sessionId: Long,
        logger: Logger
    ) {
        if (controller != null && savedState != null) {
            try {
                controller.restoreState(savedState)
            } catch (e: SecurityException) {
                logger.warn(TAG, "Failed restoring device state on session $sessionId teardown", e)
            } catch (e: IllegalStateException) {
                logger.warn(TAG, "Failed restoring device state on session $sessionId teardown", e)
            }
        }
        disarmGuardianQuietly(guardian, sessionId, logger)
    }

    fun disarmGuardianQuietly(guardian: CleanUpGuardian?, sessionId: Long, logger: Logger) {
        if (guardian == null) return
        try {
            guardian.disarm()
            guardian.close()
        } catch (e: IOException) {
            logger.warn(TAG, "Error disarming CleanUp guardian on session $sessionId", e)
        }
    }

    fun closeQuietly(resource: AutoCloseable?, label: String, sessionId: Long, logger: Logger) {
        if (resource == null) return
        try {
            resource.close()
        } catch (e: IOException) {
            logger.debug(TAG, "Error closing $label on session $sessionId", e)
        } catch (e: IllegalStateException) {
            logger.warn(TAG, "Error closing $label on session $sessionId", e)
        }
    }

    fun truncateErrorDetail(detail: String): String {
        val clean = detail.replace("\u0000", "")
        val max = ProtocolV2.MAX_ERROR_DETAIL_BYTES
        if (clean.toByteArray(Charsets.UTF_8).size <= max) return clean
        val sb = StringBuilder()
        var bytes = 0
        for (ch in clean) {
            val charBytes = ch.toString().toByteArray(Charsets.UTF_8).size
            if (bytes + charBytes > max) break
            sb.append(ch)
            bytes += charBytes
        }
        return sb.toString()
    }
}
