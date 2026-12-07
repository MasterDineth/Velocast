package com.mastersoft.velocast.integration

import com.mastersoft.velocast.client.ControlCommand
import com.mastersoft.velocast.client.LaunchPhase
import com.mastersoft.velocast.client.MirrorClient
import com.mastersoft.velocast.client.ReceivedFrame
import com.mastersoft.velocast.client.ReconnectConfig
import com.mastersoft.velocast.client.ServerEndpoint
import com.mastersoft.velocast.client.ServerLauncher
import com.mastersoft.velocast.client.SessionConfig
import com.mastersoft.velocast.client.SessionEngine
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.SessionFrameConsumer
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.client.VideoFrameQueue
import com.mastersoft.velocast.protocol.AuthProof
import com.mastersoft.velocast.protocol.ControlWriter
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.ErrorMessage
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.FrameFlags
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.FrameReader
import com.mastersoft.velocast.protocol.Hello
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Phase
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.protocol.TouchAction
import com.mastersoft.velocast.server.FrameQueue
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopbackIntegrationTest {
    @Test
    fun stallOneSecondKeepsServerQueueBoundedAndRecoversWithKeyframe() {
        val secret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(
            secret = secret,
            sendBufferBytes = STALL_SEND_BUF_BYTES,
            frameIntervalMs = 12L,
            framePayloadBytes = STALL_FRAME_BYTES
        )
        val proxy = FaultInjectingTcpProxy(targetPort = harness.port)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val receivedFrames = AtomicInteger(0)
        val clientAuth = HkdfAuthenticator(secret)
        val engine = createEngine(
            proxyPort = proxy.listenPort,
            authenticator = clientAuth,
            scope = scope,
            consumer = object : SessionFrameConsumer {
                override fun onVideoFrame(frame: ReceivedFrame) {
                    receivedFrames.incrementAndGet()
                    frame.release()
                }
            }
        )
        try {
            engine.connect()
            awaitCondition(CONNECT_WAIT_MS) {
                engine.state.value is SessionState.Streaming && receivedFrames.get() >= 5
            }
            val pipeline = requireNotNull(harness.activePipeline.get())
            val keyReqsBefore = pipeline.keyframesRequested.get()

            proxy.stallServerToClient(STALL_DURATION_MS)
            Thread.sleep(STALL_DURATION_MS + STALL_SETTLE_MS)

            val framesAtRecovery = receivedFrames.get()
            awaitCondition(RECOVERY_WAIT_MS) {
                receivedFrames.get() >= framesAtRecovery + 5
            }

            assertTrue(
                "Server FrameQueue exceeded 3 slots: ${pipeline.sink.maxObservedVideoDepth}",
                pipeline.sink.maxObservedVideoDepth <= FrameQueue.DEFAULT_CAPACITY
            )
            assertTrue(
                "Expected dropped frames during 1s stall, got ${pipeline.sink.totalDroppedVideoFrames}",
                pipeline.sink.totalDroppedVideoFrames > 0L
            )
            assertTrue(
                "Expected keyframe request after frame drops",
                pipeline.keyframesRequested.get() > keyReqsBefore
            )
            assertTrue(engine.state.value is SessionState.Streaming)
            assertTrue(engine.isSessionEncrypted)
        } finally {
            shutdownAll(engine, scope, proxy, harness, clientAuth, secret)
        }
    }

    @Test
    fun dropThreeFramesTriggersKeyframeRecoveryUnder500Ms() {
        val secret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(secret = secret, frameIntervalMs = 16L)
        val proxy = FaultInjectingTcpProxy(targetPort = harness.port)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        lateinit var engine: SessionEngine
        val videoQueue = VideoFrameQueue(
            capacity = VideoFrameQueue.DEFAULT_CAPACITY,
            onRequestKeyframe = {
                scope.launch {
                    runCatching { engine.sendControl(ControlCommand.KeyframeRequest) }
                }
            }
        )
        val deliveredTotal = AtomicInteger(0)
        val recoveryFramesAfterDrop = AtomicInteger(0)
        val dropTriggered = AtomicBoolean(false)
        val consumerJob = scope.launch {
            while (true) {
                val frame = videoQueue.receiveNext() ?: break
                val isKey = frame.isKeyframe
                frame.release()
                deliveredTotal.incrementAndGet()
                if (dropTriggered.get() && isKey) recoveryFramesAfterDrop.incrementAndGet()
            }
        }
        engine = createEngine(
            proxyPort = proxy.listenPort,
            authenticator = clientAuth,
            scope = scope,
            consumer = videoQueueConsumer(videoQueue)
        )
        try {
            engine.connect()
            awaitCondition(CONNECT_WAIT_MS) {
                engine.state.value is SessionState.Streaming && deliveredTotal.get() >= 5
            }
            val pipeline = requireNotNull(harness.activePipeline.get())
            val startMs = System.currentTimeMillis()
            dropTriggered.set(true)
            pipeline.simulateDroppedFrames(DROP_THREE_FRAMES)

            awaitCondition(KEYFRAME_RECOVERY_BUDGET_MS) {
                recoveryFramesAfterDrop.get() >= 1
            }
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue(
                "Keyframe recovery took ${elapsedMs}ms (expected < ${KEYFRAME_RECOVERY_BUDGET_MS}ms)",
                elapsedMs < KEYFRAME_RECOVERY_BUDGET_MS
            )
            assertTrue(videoQueue.stats().keyframeRequestsSent >= 1L)
            assertTrue(pipeline.keyframesRequested.get() >= 1L)
        } finally {
            videoQueue.close()
            consumerJob.cancel()
            shutdownAll(engine, scope, proxy, harness, clientAuth, secret)
        }
    }

    @Test
    fun linkDownEightSecondsTransitionsToReconnectingAndRecovers() {
        val secret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(secret = secret, frameIntervalMs = 20L)
        val proxy = FaultInjectingTcpProxy(targetPort = harness.port)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        val framesReceived = AtomicInteger(0)
        val observedStates = CopyOnWriteArrayList<SessionState>()
        val engine = createEngine(
            proxyPort = proxy.listenPort,
            authenticator = clientAuth,
            scope = scope,
            config = SessionConfig(
                heartbeatIntervalMs = 800L,
                socketReadTimeoutMs = 1_500L,
                silenceTimeoutMs = 2_500L,
                handshakeTimeoutMs = 2_000L,
                reconnect = ReconnectConfig(
                    initialDelayMs = 400L,
                    maxDelayMs = 1_500L,
                    maxDurationMs = 30_000L
                )
            ),
            consumer = object : SessionFrameConsumer {
                override fun onVideoFrame(frame: ReceivedFrame) {
                    framesReceived.incrementAndGet()
                    frame.release()
                }
            }
        )
        val collectorJob = scope.launch {
            engine.state.collect { observedStates.add(it) }
        }
        try {
            engine.connect()
            awaitCondition(CONNECT_WAIT_MS) {
                engine.state.value is SessionState.Streaming && framesReceived.get() >= 3
            }

            proxy.setLinkDown(true)
            awaitCondition(LINK_LOSS_DETECT_WAIT_MS) {
                engine.state.value is SessionState.Reconnecting
            }
            val reconnectingState = engine.state.value as SessionState.Reconnecting
            assertTrue(reconnectingState.lastError is SessionError.LinkLost)

            Thread.sleep(LINK_DOWN_DURATION_MS)
            assertTrue(
                "Expected engine to remain Reconnecting during 8s link down, got ${engine.state.value}",
                engine.state.value is SessionState.Reconnecting
            )

            val framesBeforeRecovery = framesReceived.get()
            proxy.setLinkDown(false)
            awaitCondition(RECONNECT_RECOVERY_WAIT_MS) {
                engine.state.value is SessionState.Streaming &&
                    framesReceived.get() >= framesBeforeRecovery + 3
            }
            assertTrue(observedStates.any { it is SessionState.Reconnecting })
            assertTrue(engine.isSessionEncrypted)
        } finally {
            collectorJob.cancel()
            shutdownAll(engine, scope, proxy, harness, clientAuth, secret)
        }
    }

    @Test
    fun handshakeAttackDoesNotDisruptActiveSessionAndTriggersBackoff() {
        val secret = SessionSecrets.generate()
        val wrongSecret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(
            secret = secret,
            handshakeTimeoutMs = 500L,
            backoffBaseMs = 200L
        )
        val proxy = FaultInjectingTcpProxy(targetPort = harness.port)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        val framesReceived = AtomicInteger(0)
        val engineDisrupted = AtomicBoolean(false)
        val streamingStarted = AtomicBoolean(false)
        val engine = createEngine(
            proxyPort = proxy.listenPort,
            authenticator = clientAuth,
            scope = scope,
            consumer = object : SessionFrameConsumer {
                override fun onVideoFrame(frame: ReceivedFrame) {
                    framesReceived.incrementAndGet()
                    frame.release()
                }
            }
        )
        val monitorJob = scope.launch {
            engine.state.collect { state ->
                if (state is SessionState.Streaming) {
                    streamingStarted.set(true)
                } else if (streamingStarted.get()) {
                    engineDisrupted.set(true)
                }
            }
        }
        try {
            engine.connect()
            awaitCondition(CONNECT_WAIT_MS) {
                engine.state.value is SessionState.Streaming && framesReceived.get() >= 3
            }

            sendWrongSecretAuthAttack(harness.port, wrongSecret)

            val loopback = InetAddress.getLoopbackAddress()
            assertTrue(harness.backoffTracker.failureCount(loopback) >= 1)
            assertTrue(harness.backoffTracker.backoffRemainingMs(loopback) > 0L)

            // Immediate retry while backed off is rejected without SERVER_HELLO.
            assertImmediateBackoffRejection(harness.port)
            Thread.sleep(250L)
            sendPreAuthControlPacketAttack(harness.port)

            val framesAfterAttack = framesReceived.get()
            awaitCondition(RECOVERY_WAIT_MS) { framesReceived.get() >= framesAfterAttack + 3 }

            runBlocking {
                engine.sendControl(ControlCommand.Touch(0, TouchAction.DOWN, 0.5f, 0.5f))
                engine.sendControl(ControlCommand.Touch(0, TouchAction.UP, 0.5f, 0.5f))
            }
            awaitCondition(RECOVERY_WAIT_MS) { harness.injectorSink.touchEvents.size >= 2 }

            assertFalse("Legitimate session must stay Streaming", engineDisrupted.get())
            assertTrue(engine.state.value is SessionState.Streaming)
        } finally {
            monitorJob.cancel()
            wrongSecret.fill(0)
            shutdownAll(engine, scope, proxy, harness, clientAuth, secret)
        }
    }

    @Test
    fun versionMismatchFailsCleanlyWithTypedError() {
        val secret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(secret = secret)
        val s2cRewriter = AeadRecordFaultForwarder(mutateServerHelloVersionTo = 1)
        val proxy = FaultInjectingTcpProxy(
            targetPort = harness.port,
            serverToClientForwarder = s2cRewriter
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        val engine = createEngine(
            proxyPort = proxy.listenPort,
            authenticator = clientAuth,
            scope = scope
        )
        try {
            val serverRejectCode = sendOldVersionHelloAndReadError(harness.port)
            assertEquals(ErrorCode.VERSION_MISMATCH, serverRejectCode)

            engine.connect()
            awaitCondition(CONNECT_WAIT_MS) { engine.state.value is SessionState.Failed }
            val failed = engine.state.value as SessionState.Failed
            assertTrue(
                "Expected VersionMismatch, got ${failed.error}",
                failed.error is SessionError.VersionMismatch
            )
        } finally {
            shutdownAll(engine, scope, proxy, harness, clientAuth, secret)
        }
    }

    @Test
    fun delayJitterAndBandwidthCapStreamHealthy() {
        val secret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(secret = secret, frameIntervalMs = 20L)
        val proxy = FaultInjectingTcpProxy(targetPort = harness.port).apply {
            updateConfig {
                it.copy(
                    baseDelayMs = 10L,
                    jitterMs = 8L,
                    bandwidthCapBytesPerSec = BANDWIDTH_CAP_BYTES_PER_SEC
                )
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        val framesReceived = AtomicInteger(0)
        val pongsReceived = AtomicLong(0L)
        val engine = createEngine(
            proxyPort = proxy.listenPort,
            authenticator = clientAuth,
            scope = scope,
            consumer = object : SessionFrameConsumer {
                override fun onVideoFrame(frame: ReceivedFrame) {
                    framesReceived.incrementAndGet()
                    frame.release()
                }

                override fun onPong(
                    pong: com.mastersoft.velocast.protocol.Pong,
                    sentAtMs: Long?,
                    receivedAtMs: Long
                ) {
                    pongsReceived.incrementAndGet()
                }
            }
        )
        try {
            engine.connect()
            awaitCondition(CONNECT_WAIT_MS) {
                engine.state.value is SessionState.Streaming && framesReceived.get() >= 10
            }
            runBlocking {
                engine.sendControl(ControlCommand.Ping(PING_TOKEN))
                engine.sendControl(ControlCommand.Touch(0, TouchAction.DOWN, 0.25f, 0.75f))
                engine.sendControl(ControlCommand.Touch(0, TouchAction.UP, 0.25f, 0.75f))
            }
            awaitCondition(RECOVERY_WAIT_MS) {
                pongsReceived.get() >= 1L && harness.injectorSink.touchEvents.size >= 2
            }
            assertTrue(proxy.bytesServerToClient > 0L)
            assertTrue(proxy.bytesClientToServer > 0L)
        } finally {
            shutdownAll(engine, scope, proxy, harness, clientAuth, secret)
        }
    }

    private fun videoQueueConsumer(videoQueue: VideoFrameQueue): SessionFrameConsumer =
        object : SessionFrameConsumer {
            override fun onVideoFrame(frame: ReceivedFrame) {
                videoQueue.enqueue(frame)
            }

            override fun onStatus(status: Status) {
                if (status.kind == StatusKind.DROPPED_FRAMES && status.value > 0) {
                    videoQueue.notifyExternalDropOrReset(sendKeyframeRequest = true)
                }
            }
        }

    private fun createEngine(
        proxyPort: Int,
        authenticator: HkdfAuthenticator,
        scope: CoroutineScope,
        config: SessionConfig = SessionConfig(handshakeTimeoutMs = 2_000L),
        consumer: SessionFrameConsumer = object : SessionFrameConsumer {}
    ): SessionEngine {
        val launcher = object : ServerLauncher {
            override suspend fun start(onPhase: (LaunchPhase) -> Unit): ServerEndpoint =
                ServerEndpoint(
                    host = "127.0.0.1",
                    port = proxyPort,
                    authenticator = authenticator
                )

            override suspend fun stop() = Unit
        }
        return SessionEngine(
            serverLauncher = launcher,
            transport = MirrorClient(ioDispatcher = Dispatchers.IO),
            parentScope = scope,
            config = config,
            frameConsumer = consumer
        )
    }

    private fun assertImmediateBackoffRejection(port: Int) {
        Socket().use { socket ->
            socket.soTimeout = ATTACK_READ_TIMEOUT_MS
            socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_000)
            val writer = ControlWriter(socket.getOutputStream())
            val nonce = ByteArray(ProtocolV2.NONCE_SIZE) { 0x15 }
            runCatching {
                writer.writePayload(Hello(ProtocolV2.VERSION, Features.SECURE_CHANNEL, nonce))
                socket.getOutputStream().flush()
            }
            val reader = FrameReader(socket.getInputStream())
            val header = FrameHeader()
            assertFalse(
                "Expected immediate backoff close without SERVER_HELLO",
                runCatching { reader.readHeader(header) }.getOrDefault(false)
            )
        }
    }

    private fun sendPreAuthControlPacketAttack(port: Int) {
        Socket().use { socket ->
            socket.soTimeout = ATTACK_READ_TIMEOUT_MS
            socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_000)
            val writer = ControlWriter(socket.getOutputStream())
            writer.phase = Phase.SESSION
            writer.touch(0, TouchAction.DOWN, 0.5f, 0.5f)
            socket.getOutputStream().flush()
            val reader = FrameReader(socket.getInputStream())
            val header = FrameHeader()
            while (runCatching { reader.readHeader(header) }.getOrDefault(false)) {
                assertFalse("Attacker received VIDEO before auth", header.type == MessageType.VIDEO)
                assertFalse(
                    "Attacker received DEVICE_INFO before auth",
                    header.type == MessageType.DEVICE_INFO
                )
                reader.readPayload(header)
            }
        }
    }

    private fun sendWrongSecretAuthAttack(port: Int, wrongSecret: ByteArray) {
        val badAuth = HkdfAuthenticator(wrongSecret)
        try {
            Socket().use { socket ->
                socket.soTimeout = ATTACK_READ_TIMEOUT_MS
                socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_000)
                val writer = ControlWriter(socket.getOutputStream())
                val reader = FrameReader(socket.getInputStream())
                val nonce = ByteArray(ProtocolV2.NONCE_SIZE) { 0x11 }
                val clientHandshake = com.mastersoft.velocast.protocol.ClientHandshake(
                    badAuth,
                    Features.SECURE_CHANNEL,
                    nonce
                )
                writer.writePayload(clientHandshake.hello())
                socket.getOutputStream().flush()
                val header = FrameHeader()
                assertTrue(reader.readHeader(header))
                assertEquals(MessageType.SERVER_HELLO, header.type)
                reader.readPayload(header)
                val proof = clientHandshake.onServerHello(reader.payload, 0, header.length)
                writer.writePayload(proof)
                socket.getOutputStream().flush()

                val gotReply = runCatching { reader.readHeader(header) }.getOrDefault(false)
                if (gotReply) {
                    assertFalse(header.type == MessageType.VIDEO)
                    assertFalse(header.type == MessageType.DEVICE_INFO)
                }
            }
        } finally {
            badAuth.close()
        }
    }

    private fun sendOldVersionHelloAndReadError(port: Int): ErrorCode {
        Socket().use { socket ->
            socket.soTimeout = ATTACK_READ_TIMEOUT_MS
            socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_000)
            val writer = ControlWriter(socket.getOutputStream())
            val reader = FrameReader(socket.getInputStream())
            val hello = Hello(1, Features.SECURE_CHANNEL, ByteArray(ProtocolV2.NONCE_SIZE) { 0x22 })
            writer.writePayload(hello)
            socket.getOutputStream().flush()
            val header = FrameHeader()
            assertTrue(reader.readHeader(header))
            assertEquals(MessageType.ERROR, header.type)
            reader.readPayload(header)
            return ErrorMessage.decode(reader.payload, 0, header.length).code
        }
    }

    private fun awaitCondition(timeoutMs: Long, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate()) {
            if (System.currentTimeMillis() >= deadline) {
                throw AssertionError("Condition timed out after ${timeoutMs}ms")
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }
    }

    private fun shutdownAll(
        engine: SessionEngine,
        scope: CoroutineScope,
        proxy: FaultInjectingTcpProxy,
        harness: IntegrationServerHarness,
        clientAuth: HkdfAuthenticator,
        secret: ByteArray
    ) {
        runBlocking { runCatching { engine.disconnect() } }
        engine.close()
        scope.cancel()
        runCatching { proxy.close() }
        runCatching { harness.close() }
        clientAuth.close()
        secret.fill(0)
    }

    private companion object {
        const val STALL_SEND_BUF_BYTES = 4096
        const val STALL_FRAME_BYTES = 96 * 1024
        const val STALL_DURATION_MS = 1_000L
        const val STALL_SETTLE_MS = 200L
        const val DROP_THREE_FRAMES = 3
        const val KEYFRAME_RECOVERY_BUDGET_MS = 500L
        const val LINK_LOSS_DETECT_WAIT_MS = 5_000L
        const val LINK_DOWN_DURATION_MS = 8_000L
        const val RECONNECT_RECOVERY_WAIT_MS = 8_000L
        const val CONNECT_WAIT_MS = 5_000L
        const val RECOVERY_WAIT_MS = 3_000L
        const val ATTACK_READ_TIMEOUT_MS = 1_500
        const val BANDWIDTH_CAP_BYTES_PER_SEC = 512L * 1024L
        const val PING_TOKEN = 777
        const val POLL_INTERVAL_MS = 15L
    }
}
