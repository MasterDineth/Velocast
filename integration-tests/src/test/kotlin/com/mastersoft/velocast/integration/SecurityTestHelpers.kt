package com.mastersoft.velocast.integration

import com.mastersoft.velocast.client.LaunchPhase
import com.mastersoft.velocast.client.MirrorClient
import com.mastersoft.velocast.client.ServerEndpoint
import com.mastersoft.velocast.client.ServerLauncher
import com.mastersoft.velocast.client.SessionConfig
import com.mastersoft.velocast.client.SessionEngine
import com.mastersoft.velocast.client.SessionFrameConsumer
import com.mastersoft.velocast.protocol.ClientHandshake
import com.mastersoft.velocast.protocol.ControlReader
import com.mastersoft.velocast.protocol.ControlWriter
import com.mastersoft.velocast.protocol.DeviceInfo
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.FrameReader
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.KeyAction
import com.mastersoft.velocast.protocol.KeyCodes
import com.mastersoft.velocast.protocol.LaunchMode
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Phase
import com.mastersoft.velocast.protocol.ProtocolException
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.TouchAction
import com.mastersoft.velocast.server.InputInjector
import com.mastersoft.velocast.server.Logger
import com.mastersoft.velocast.server.MediaPipeline
import com.mastersoft.velocast.server.SessionEnvironment
import com.mastersoft.velocast.server.SessionFrameSink
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

internal object SecurityTestHelpers {
    const val WAIT_TIMEOUT_MS = 5_000L
    const val SOCKET_TIMEOUT_MS = 1_200
    const val MAX_BYTE_VALUE = 255
    const val SCAN_RADIUS = 5
    private const val SCAN_CONNECT_TIMEOUT_MS = 80
    private const val PORT_SCAN_SEARCH_START = 39_100
    private const val PORT_SCAN_SEARCH_END = 42_000
    private const val PORT_SCAN_STEP = 20
    private const val ANDROID_API_36 = 36
    private const val DISPLAY_WIDTH = 1080
    private const val DISPLAY_HEIGHT = 2400
    private const val POLL_INTERVAL_MS = 15L

    fun assertZeroDataReceivedWhenSilent(port: Int) {
        Socket().use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MS
            socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_000)
            val byteRead = runCatching { socket.getInputStream().read() }.getOrDefault(-1)
            assertEquals(-1, byteRead)
        }
    }

    fun assertZeroDataAndZeroInjectionOnPreAuthInput(port: Int) {
        Socket().use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MS
            socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_000)
            val writer = ControlWriter(socket.getOutputStream())
            writer.phase = Phase.SESSION
            runCatching {
                writer.touch(0, TouchAction.DOWN, 0.5f, 0.5f)
                writer.key(KeyCodes.ENTER, KeyAction.DOWN)
                socket.getOutputStream().flush()
            }
            val reader = FrameReader(socket.getInputStream())
            val header = FrameHeader()
            while (runCatching { reader.readHeader(header) }.getOrDefault(false)) {
                assertFalse(header.type == MessageType.VIDEO)
                assertFalse(header.type == MessageType.DEVICE_INFO)
                reader.readPayload(header)
            }
        }
    }

    fun assertZeroDataOnWrongSecretHandshake(port: Int, wrongSecret: ByteArray) {
        val badAuth = HkdfAuthenticator(wrongSecret)
        try {
            Socket().use { socket ->
                socket.soTimeout = SOCKET_TIMEOUT_MS
                socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_000)
                val writer = ControlWriter(socket.getOutputStream())
                val reader = FrameReader(socket.getInputStream())
                val handshake = ClientHandshake(
                    badAuth,
                    Features.SECURE_CHANNEL,
                    ByteArray(ProtocolV2.NONCE_SIZE) { 0x33 }
                )
                writer.writePayload(handshake.hello())
                socket.getOutputStream().flush()
                val header = FrameHeader()
                assertTrue(reader.readHeader(header))
                assertEquals(MessageType.SERVER_HELLO, header.type)
                reader.readPayload(header)
                writer.writePayload(handshake.onServerHello(reader.payload, 0, header.length))
                socket.getOutputStream().flush()
                while (runCatching { reader.readHeader(header) }.getOrDefault(false)) {
                    assertFalse(header.type == MessageType.VIDEO)
                    assertFalse(header.type == MessageType.DEVICE_INFO)
                    reader.readPayload(header)
                }
            }
        } finally {
            badAuth.close()
        }
    }

    fun expectProtocolException(label: String, block: () -> Unit) {
        try {
            block()
            fail("Expected ProtocolException for $label")
        } catch (_: ProtocolException) {
            // Expected strict validation rejection.
        }
    }

    fun readControlStream(bytes: ByteArray, phase: Phase) {
        val reader = ControlReader(ByteArrayInputStream(bytes)).apply { this.phase = phase }
        reader.read(com.mastersoft.velocast.protocol.ControlPacket())
    }

    fun buildFrameHeader(type: Int, flags: Int, seq: Int, length: Int): ByteArray =
        ByteBuffer.allocate(ProtocolV2.FRAME_HEADER_SIZE)
            .put(type.toByte())
            .put(flags.toByte())
            .putShort(seq.toShort())
            .putInt(length)
            .putLong(0L)
            .putLong(0L)
            .array()

    fun buildControlPacket(
        type: Int,
        pointer: Int,
        seq: Int,
        param: Int,
        x: Float,
        y: Float
    ): ByteArray = ByteBuffer.allocate(ProtocolV2.CONTROL_PACKET_SIZE)
        .put(type.toByte())
        .put(pointer.toByte())
        .putShort(seq.toShort())
        .putInt(param)
        .putFloat(x)
        .putFloat(y)
        .array()

    fun findCleanPortWindowCenter(): Int {
        val loopback = InetAddress.getLoopbackAddress()
        for (center in PORT_SCAN_SEARCH_START..PORT_SCAN_SEARCH_END step PORT_SCAN_STEP) {
            val range = (center - SCAN_RADIUS)..(center + SCAN_RADIUS)
            if (scanOpenPorts(range).isEmpty()) {
                val canBind = runCatching {
                    ServerSocket().use { s ->
                        s.reuseAddress = true
                        s.bind(InetSocketAddress(loopback, center))
                    }
                    true
                }.getOrDefault(false)
                if (canBind) return center
            }
        }
        throw AssertionError("Could not locate clean port window")
    }

    fun scanOpenPorts(range: IntRange): Set<Int> {
        val open = LinkedHashSet<Int>()
        val loopback = InetAddress.getLoopbackAddress()
        for (port in range) {
            val connected = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress(loopback, port), SCAN_CONNECT_TIMEOUT_MS)
                }
                true
            }.getOrDefault(false)
            if (connected) open.add(port)
        }
        return open
    }

    fun buildRunnerEnvironment(
        injectorSink: RecordingInjectorSink,
        logger: Logger
    ): SessionEnvironment = object : SessionEnvironment {
        override val capabilities: Int = Features.SECURE_CHANNEL

        override fun queryDeviceInfo(): DeviceInfo = DeviceInfo(
            sdkInt = ANDROID_API_36,
            launchMode = LaunchMode.SHELL,
            display = DisplayGeometry(DISPLAY_WIDTH, DISPLAY_HEIGHT, 0),
            manufacturer = "VeloCast",
            model = "PortScanHarness"
        )

        override fun createInjector(display: DisplayGeometry): InputInjector = InputInjector(
            displayWidth = display.width,
            displayHeight = display.height,
            sink = injectorSink,
            clock = JvmServerClock,
            logger = logger
        )

        override fun createMediaPipeline(
            display: DisplayGeometry,
            sink: SessionFrameSink,
            negotiatedFeatures: Int,
            onGeometryChanged: (DisplayGeometry) -> Unit
        ): MediaPipeline = FakeCaptureMediaPipeline(
            initialDisplay = display,
            sink = sink,
            clock = JvmServerClock,
            frameIntervalMs = 20L
        )
    }

    fun createEngine(
        port: Int,
        authenticator: HkdfAuthenticator,
        scope: CoroutineScope,
        config: SessionConfig = SessionConfig(handshakeTimeoutMs = 2_000L),
        consumer: SessionFrameConsumer = object : SessionFrameConsumer {}
    ): SessionEngine {
        val launcher = object : ServerLauncher {
            override suspend fun start(onPhase: (LaunchPhase) -> Unit): ServerEndpoint =
                ServerEndpoint(host = "127.0.0.1", port = port, authenticator = authenticator)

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

    fun awaitCondition(timeoutMs: Long, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate()) {
            if (System.currentTimeMillis() >= deadline) {
                throw AssertionError("Condition timed out after ${timeoutMs}ms")
            }
            Thread.sleep(POLL_INTERVAL_MS)
        }
    }

    fun shutdownEngineAndHarness(
        engine: SessionEngine,
        scope: CoroutineScope,
        harness: IntegrationServerHarness,
        clientAuth: HkdfAuthenticator,
        secret: ByteArray,
        proxy: FaultInjectingTcpProxy? = null
    ) {
        runBlocking { runCatching { engine.disconnect() } }
        engine.close()
        scope.cancel()
        runCatching { proxy?.close() }
        runCatching { harness.close() }
        clientAuth.close()
        secret.fill(0)
    }
}
