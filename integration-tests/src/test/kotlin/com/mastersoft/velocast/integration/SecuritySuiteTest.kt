package com.mastersoft.velocast.integration

import com.mastersoft.velocast.client.ControlCommand
import com.mastersoft.velocast.client.ReceivedFrame
import com.mastersoft.velocast.client.ReconnectConfig
import com.mastersoft.velocast.client.SessionConfig
import com.mastersoft.velocast.client.SessionFrameConsumer
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.integration.SecurityTestHelpers.MAX_BYTE_VALUE
import com.mastersoft.velocast.integration.SecurityTestHelpers.SCAN_RADIUS
import com.mastersoft.velocast.integration.SecurityTestHelpers.SOCKET_TIMEOUT_MS
import com.mastersoft.velocast.integration.SecurityTestHelpers.WAIT_TIMEOUT_MS
import com.mastersoft.velocast.integration.SecurityTestHelpers.assertZeroDataAndZeroInjectionOnPreAuthInput
import com.mastersoft.velocast.integration.SecurityTestHelpers.assertZeroDataOnWrongSecretHandshake
import com.mastersoft.velocast.integration.SecurityTestHelpers.assertZeroDataReceivedWhenSilent
import com.mastersoft.velocast.integration.SecurityTestHelpers.awaitCondition
import com.mastersoft.velocast.integration.SecurityTestHelpers.buildControlPacket
import com.mastersoft.velocast.integration.SecurityTestHelpers.buildFrameHeader
import com.mastersoft.velocast.integration.SecurityTestHelpers.buildRunnerEnvironment
import com.mastersoft.velocast.integration.SecurityTestHelpers.createEngine
import com.mastersoft.velocast.integration.SecurityTestHelpers.expectProtocolException
import com.mastersoft.velocast.integration.SecurityTestHelpers.findCleanPortWindowCenter
import com.mastersoft.velocast.integration.SecurityTestHelpers.readControlStream
import com.mastersoft.velocast.integration.SecurityTestHelpers.scanOpenPorts
import com.mastersoft.velocast.integration.SecurityTestHelpers.shutdownEngineAndHarness
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.FrameReader
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Phase
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.protocol.TouchAction
import com.mastersoft.velocast.server.LogLevel
import com.mastersoft.velocast.server.Logger
import com.mastersoft.velocast.server.ServerArgs
import com.mastersoft.velocast.server.ServerRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecuritySuiteTest {
    @Test
    fun unauthenticatedConnectGetsZeroDataAndDoesNotAffectActiveSession() {
        val secret = SessionSecrets.generate()
        val wrongSecret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(
            secret = secret,
            handshakeTimeoutMs = 400L,
            backoffBaseMs = 100L
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        val legitimateFrames = AtomicInteger(0)
        val disrupted = AtomicBoolean(false)
        val becameStreaming = AtomicBoolean(false)
        val engine = createEngine(
            port = harness.port,
            authenticator = clientAuth,
            scope = scope,
            consumer = object : SessionFrameConsumer {
                override fun onVideoFrame(frame: ReceivedFrame) {
                    legitimateFrames.incrementAndGet()
                    frame.release()
                }
            }
        )
        val watcher = scope.launch {
            engine.state.collect { state ->
                if (state is SessionState.Streaming) {
                    becameStreaming.set(true)
                } else if (becameStreaming.get()) {
                    disrupted.set(true)
                }
            }
        }
        try {
            engine.connect()
            awaitCondition(WAIT_TIMEOUT_MS) {
                engine.state.value is SessionState.Streaming && legitimateFrames.get() >= 3
            }

            assertZeroDataReceivedWhenSilent(harness.port)
            Thread.sleep(250L)
            assertZeroDataAndZeroInjectionOnPreAuthInput(harness.port)
            Thread.sleep(450L)
            assertZeroDataOnWrongSecretHandshake(harness.port, wrongSecret)

            assertEquals(0, harness.injectorSink.totalInjectedCount())
            val baseline = legitimateFrames.get()
            awaitCondition(WAIT_TIMEOUT_MS) { legitimateFrames.get() >= baseline + 3 }
            assertFalse("Active session was disrupted by unauthenticated client", disrupted.get())
            assertTrue(engine.state.value is SessionState.Streaming)
        } finally {
            watcher.cancel()
            wrongSecret.fill(0)
            shutdownEngineAndHarness(engine, scope, harness, clientAuth, secret)
        }
    }

    @Test
    fun fuzzStreamParserAndControlChannelWithMalformedInputs() {
        fuzzFrameReaderAdversarialVectors()
        fuzzControlReaderAdversarialVectors()
        fuzzLiveLoopbackHandshakeRejections()
    }

    @Test
    fun replayAndReorderCapturedEncryptedFramesRejected() {
        assertServerToClientDirectionRejected(reorder = false)
        assertServerToClientDirectionRejected(reorder = true)
        assertClientToServerReplayRejected()
        assertClientToServerReorderRejected()
    }

    @Test
    fun portScanDuringIdleAndActiveSessionShowsOnlyIntendedPortOpen() {
        val targetPort = findCleanPortWindowCenter()
        val scanRange = (targetPort - SCAN_RADIUS)..(targetPort + SCAN_RADIUS)
        assertEquals(emptySet<Int>(), scanOpenPorts(scanRange))

        val secret = SessionSecrets.generate()
        val authenticator = HkdfAuthenticator(secret)
        val logger = Logger(minLevel = LogLevel.WARN, stderr = null)
        val env = buildRunnerEnvironment(RecordingInjectorSink(), logger)
        val readyLatch = CountDownLatch(1)
        val runner = ServerRunner(
            args = ServerArgs(port = targetPort, bindAddress = InetAddress.getLoopbackAddress()),
            authenticator = authenticator,
            environment = env,
            clock = JvmServerClock,
            logger = logger,
            stdout = PrintStream(ByteArrayOutputStream()),
            onReady = { readyLatch.countDown() }
        )
        val runnerThread = Thread({ runner.run() }, "velocast-portscan-runner").apply {
            isDaemon = true
            start()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        val frames = AtomicInteger(0)
        val engine = createEngine(
            port = targetPort,
            authenticator = clientAuth,
            scope = scope,
            consumer = object : SessionFrameConsumer {
                override fun onVideoFrame(frame: ReceivedFrame) {
                    frames.incrementAndGet()
                    frame.release()
                }
            }
        )
        try {
            assertTrue(readyLatch.await(WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS))
            assertEquals(setOf(targetPort), scanOpenPorts(scanRange))

            engine.connect()
            awaitCondition(WAIT_TIMEOUT_MS) {
                engine.state.value is SessionState.Streaming && frames.get() >= 3
            }
            assertEquals(setOf(targetPort), scanOpenPorts(scanRange))
        } finally {
            runBlocking { runCatching { engine.disconnect() } }
            engine.close()
            scope.cancel()
            runner.close()
            runnerThread.join(WAIT_TIMEOUT_MS)
            clientAuth.close()
            authenticator.close()
            logger.close()
            secret.fill(0)
        }
    }

    private fun assertServerToClientDirectionRejected(reorder: Boolean) {
        val s2cForwarder = AeadRecordFaultForwarder()
        val secret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(secret = secret, frameIntervalMs = 20L)
        val proxy = FaultInjectingTcpProxy(
            targetPort = harness.port,
            serverToClientForwarder = s2cForwarder
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        val frames = AtomicInteger(0)
        val engine = createEngine(
            port = proxy.listenPort,
            authenticator = clientAuth,
            scope = scope,
            consumer = object : SessionFrameConsumer {
                override fun onVideoFrame(frame: ReceivedFrame) {
                    frames.incrementAndGet()
                    frame.release()
                }
            }
        )
        try {
            engine.connect()
            awaitCondition(WAIT_TIMEOUT_MS) {
                engine.state.value is SessionState.Streaming && frames.get() >= 2 &&
                    s2cForwarder.capturedRecords.isNotEmpty()
            }
            if (reorder) {
                s2cForwarder.triggerReorderNextPair()
            } else {
                s2cForwarder.triggerReplayCapturedRecord()
            }
            awaitCondition(WAIT_TIMEOUT_MS) { engine.state.value is SessionState.Failed }
            val failed = engine.state.value as SessionState.Failed
            assertEquals(ErrorCode.AUTH_FAILED, failed.error.code)
        } finally {
            shutdownEngineAndHarness(engine, scope, harness, clientAuth, secret, proxy)
        }
    }

    private fun assertClientToServerReplayRejected() {
        val c2sForwarder = AeadRecordFaultForwarder()
        val secret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(secret = secret, frameIntervalMs = 25L)
        val proxy = FaultInjectingTcpProxy(
            targetPort = harness.port,
            clientToServerForwarder = c2sForwarder
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        val frames = AtomicInteger(0)
        val engine = createNoReconnectEngine(proxy.listenPort, clientAuth, scope, frames)
        try {
            engine.connect()
            awaitCondition(WAIT_TIMEOUT_MS) {
                engine.state.value is SessionState.Streaming && frames.get() >= 2
            }
            runBlocking {
                engine.sendControl(ControlCommand.Touch(0, TouchAction.DOWN, 0.5f, 0.5f))
                engine.sendControl(ControlCommand.Touch(0, TouchAction.UP, 0.5f, 0.5f))
            }
            awaitCondition(WAIT_TIMEOUT_MS) {
                harness.injectorSink.touchEvents.size == 2 &&
                    c2sForwarder.capturedRecords.isNotEmpty()
            }
            c2sForwarder.triggerReplayCapturedRecord()
            runBlocking { runCatching { engine.sendControl(ControlCommand.Ping(101)) } }
            awaitCondition(WAIT_TIMEOUT_MS) {
                harness.guard.currentActiveSession == null ||
                    engine.state.value is SessionState.Failed
            }
            assertEquals(2, harness.injectorSink.touchEvents.size)
        } finally {
            shutdownEngineAndHarness(engine, scope, harness, clientAuth, secret, proxy)
        }
    }

    private fun assertClientToServerReorderRejected() {
        val c2sForwarder = AeadRecordFaultForwarder()
        val secret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(secret = secret, frameIntervalMs = 25L)
        val proxy = FaultInjectingTcpProxy(
            targetPort = harness.port,
            clientToServerForwarder = c2sForwarder
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientAuth = HkdfAuthenticator(secret)
        val frames = AtomicInteger(0)
        val engine = createNoReconnectEngine(proxy.listenPort, clientAuth, scope, frames)
        try {
            engine.connect()
            awaitCondition(WAIT_TIMEOUT_MS) {
                engine.state.value is SessionState.Streaming && frames.get() >= 2
            }
            c2sForwarder.triggerReorderNextPair()
            runBlocking {
                engine.sendControl(ControlCommand.Touch(0, TouchAction.DOWN, 0.4f, 0.4f))
                engine.sendControl(ControlCommand.Touch(0, TouchAction.UP, 0.4f, 0.4f))
            }
            awaitCondition(WAIT_TIMEOUT_MS) {
                harness.guard.currentActiveSession == null ||
                    engine.state.value is SessionState.Failed
            }
            assertEquals(0, harness.injectorSink.touchEvents.size)
        } finally {
            shutdownEngineAndHarness(engine, scope, harness, clientAuth, secret, proxy)
        }
    }

    private fun createNoReconnectEngine(
        port: Int,
        clientAuth: HkdfAuthenticator,
        scope: CoroutineScope,
        frames: AtomicInteger
    ) = createEngine(
        port = port,
        authenticator = clientAuth,
        scope = scope,
        config = SessionConfig(
            handshakeTimeoutMs = 2_000L,
            reconnect = ReconnectConfig(
                initialDelayMs = 200L,
                maxDelayMs = 500L,
                maxDurationMs = 0L
            )
        ),
        consumer = object : SessionFrameConsumer {
            override fun onVideoFrame(frame: ReceivedFrame) {
                frames.incrementAndGet()
                frame.release()
            }
        }
    )

    private fun fuzzFrameReaderAdversarialVectors() {
        val malformedLengths = listOf(
            0,
            -1,
            Int.MIN_VALUE,
            Int.MAX_VALUE,
            ProtocolV2.MAX_PAYLOAD + 1
        )
        for (len in malformedLengths) {
            val header = buildFrameHeader(MessageType.VIDEO.id, 0, 1, len)
            expectProtocolException("frame length $len") {
                val reader = FrameReader(ByteArrayInputStream(header)).apply {
                    phase = Phase.SESSION
                }
                val h = FrameHeader()
                if (reader.readHeader(h)) reader.readPayload(h)
            }
        }
        val oversizedHandshake = buildFrameHeader(
            MessageType.ERROR.id,
            0,
            0,
            ProtocolV2.MAX_HANDSHAKE_PAYLOAD + 1
        )
        expectProtocolException("oversized handshake frame") {
            FrameReader(ByteArrayInputStream(oversizedHandshake)).readHeader(FrameHeader())
        }
        val knownIds = MessageType.entries.map { it.id }.toSet()
        for (typeId in 0..MAX_BYTE_VALUE) {
            if (typeId !in knownIds) {
                val raw = buildFrameHeader(typeId, 0, 0, 4) + ByteArray(4)
                expectProtocolException("unknown frame type $typeId") {
                    FrameReader(ByteArrayInputStream(raw)).apply { phase = Phase.SESSION }
                        .readHeader(FrameHeader())
                }
            }
        }
        for (typeId in listOf(
            MessageType.TOUCH.id,
            MessageType.KEY.id,
            MessageType.CONFIG_STREAM.id
        )) {
            val raw = buildFrameHeader(typeId, 0, 0, 4) + ByteArray(4)
            expectProtocolException("wrong-direction frame type $typeId") {
                FrameReader(ByteArrayInputStream(raw)).apply { phase = Phase.SESSION }
                    .readHeader(FrameHeader())
            }
        }
    }

    private fun fuzzControlReaderAdversarialVectors() {
        for (ptr in listOf(-1, 32, 33, 127, 255)) {
            val raw =
                buildControlPacket(MessageType.TOUCH.id, ptr, 1, TouchAction.DOWN.id, 0.5f, 0.5f)
            expectProtocolException("pointer $ptr") { readControlStream(raw, Phase.SESSION) }
        }
        val invalidConfigs = listOf(
            Triple(0, 60f, 1.0f),
            Triple(-1, 60f, 1.0f),
            Triple(ProtocolV2.MAX_BITRATE_BPS + 1, 60f, 1.0f),
            Triple(Int.MAX_VALUE, 60f, 1.0f),
            Triple(8_000_000, 14f, 1.0f),
            Triple(8_000_000, 121f, 1.0f),
            Triple(8_000_000, Float.NaN, 1.0f),
            Triple(8_000_000, Float.POSITIVE_INFINITY, 1.0f),
            Triple(8_000_000, 60f, 0.4f),
            Triple(8_000_000, 60f, 1.1f),
            Triple(8_000_000, 60f, Float.MAX_VALUE),
            Triple(8_000_000, 60f, Float.NaN)
        )
        for ((bitrate, fps, scale) in invalidConfigs) {
            val raw = buildControlPacket(MessageType.CONFIG_STREAM.id, 0, 1, bitrate, fps, scale)
            expectProtocolException("config ($bitrate, $fps, $scale)") {
                readControlStream(raw, Phase.SESSION)
            }
        }
        val invalidPayloadLengths = listOf(
            MessageType.TEXT.id to 0,
            MessageType.TEXT.id to (ProtocolV2.MAX_TEXT_BYTES + 1),
            MessageType.TEXT.id to -1,
            MessageType.CLIPBOARD.id to 0,
            MessageType.CLIPBOARD.id to (ProtocolV2.MAX_CONTROL_PAYLOAD + 1),
            MessageType.HELLO.id to (ProtocolV2.MAX_HANDSHAKE_PAYLOAD + 1)
        )
        for ((typeId, len) in invalidPayloadLengths) {
            val raw = buildControlPacket(typeId, 0, 1, len, 0f, 0f)
            val phase = if (typeId == MessageType.HELLO.id) Phase.HANDSHAKE else Phase.SESSION
            expectProtocolException("control len $len type $typeId") {
                readControlStream(raw, phase)
            }
        }
        val knownIds = MessageType.entries.map { it.id }.toSet()
        for (typeId in 0..MAX_BYTE_VALUE) {
            if (typeId !in knownIds) {
                val raw = buildControlPacket(typeId, 0, 0, 0, 0f, 0f)
                expectProtocolException("unknown control type $typeId") {
                    readControlStream(raw, Phase.SESSION)
                }
            }
        }
    }

    private fun fuzzLiveLoopbackHandshakeRejections() {
        val secret = SessionSecrets.generate()
        val harness = IntegrationServerHarness(
            secret = secret,
            handshakeTimeoutMs = 400L,
            backoffBaseMs = 100L
        )
        val payloads = listOf(
            buildControlPacket(0xFE, 0, 0, 0, 0f, 0f),
            buildControlPacket(
                MessageType.HELLO.id,
                0,
                0,
                ProtocolV2.MAX_HANDSHAKE_PAYLOAD + 1,
                0f,
                0f
            ),
            buildControlPacket(MessageType.TOUCH.id, 99, 0, TouchAction.DOWN.id, Float.NaN, 0.5f),
            buildControlPacket(MessageType.CONFIG_STREAM.id, 0, 0, Int.MAX_VALUE, 999f, 99f)
        )
        try {
            for (raw in payloads) {
                Socket().use { socket ->
                    socket.soTimeout = SOCKET_TIMEOUT_MS
                    socket.connect(
                        InetSocketAddress(InetAddress.getLoopbackAddress(), harness.port),
                        1_000
                    )
                    socket.getOutputStream().write(raw)
                    socket.getOutputStream().flush()
                    val reader = FrameReader(socket.getInputStream())
                    val header = FrameHeader()
                    if (runCatching { reader.readHeader(header) }.getOrDefault(false)) {
                        assertTrue(
                            header.type == MessageType.ERROR || header.type == MessageType.BYE
                        )
                    }
                }
            }
            assertEquals(0, harness.injectorSink.totalInjectedCount())
        } finally {
            harness.close()
            secret.fill(0)
        }
    }
}
