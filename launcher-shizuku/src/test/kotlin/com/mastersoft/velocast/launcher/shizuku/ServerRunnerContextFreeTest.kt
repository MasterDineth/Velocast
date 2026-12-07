package com.mastersoft.velocast.launcher.shizuku

import com.mastersoft.velocast.protocol.AuthMode
import com.mastersoft.velocast.protocol.ClientHandshake
import com.mastersoft.velocast.protocol.ControlWriter
import com.mastersoft.velocast.protocol.DeviceInfo
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.ErrorMessage
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.FrameReader
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.LaunchMode
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Phase
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.server.AndroidSessionEnvironment
import com.mastersoft.velocast.server.BitrateMode
import com.mastersoft.velocast.server.HostServerLaunchConfig
import com.mastersoft.velocast.server.InjectorSink
import com.mastersoft.velocast.server.InputInjector
import com.mastersoft.velocast.server.LaunchedServerEndpoint
import com.mastersoft.velocast.server.LogLevel
import com.mastersoft.velocast.server.Logger
import com.mastersoft.velocast.server.MediaPipeline
import com.mastersoft.velocast.server.ServerArgs
import com.mastersoft.velocast.server.ServerClock
import com.mastersoft.velocast.server.ServerLauncher
import com.mastersoft.velocast.server.ServerRunner
import com.mastersoft.velocast.server.ServerSession
import com.mastersoft.velocast.server.SessionEnvironment
import com.mastersoft.velocast.server.SessionFrameSink
import com.mastersoft.velocast.server.SessionGuard
import com.mastersoft.velocast.server.TcpPeerSocket
import java.lang.reflect.Modifier
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies that the `:server-core` API surface used by [ServerUserService] and
 * [ServerUserServiceRuntime] requires zero Android `Context`, `Application`, `BroadcastReceiver`,
 * or `ContentResolver` types, and executes a live `PAIRING_SECRET` session without any `Context`.
 */
class ServerRunnerContextFreeTest {

    @Test
    fun `server-core and UserService API surface exposes no Context Receiver or ContentResolver`() {
        val inspectedClasses = listOf(
            ServerRunner::class.java,
            ServerArgs::class.java,
            ServerLauncher::class.java,
            HostServerLaunchConfig::class.java,
            LaunchedServerEndpoint::class.java,
            SessionGuard::class.java,
            ServerSession::class.java,
            SessionEnvironment::class.java,
            AndroidSessionEnvironment::class.java,
            ServerClock::class.java,
            Logger::class.java,
            ServerUserServiceRuntime::class.java,
            ServerUserService::class.java
        )

        val forbiddenTypeNames = setOf(
            "android.content.Context",
            "android.app.Application",
            "android.content.BroadcastReceiver",
            "android.content.ContentResolver",
            "android.app.Activity",
            "android.app.Service"
        )

        for (clazz in inspectedClasses) {
            assertClassExposesNoForbiddenTypes(clazz, forbiddenTypeNames)
        }

        val noArgCtor = ServerUserService::class.java.getConstructor()
        assertTrue(Modifier.isPublic(noArgCtor.modifiers))
        val destroyMethod = ServerUserService::class.java.getMethod("destroy")
        assertTrue(Modifier.isPublic(destroyMethod.modifiers))
    }

    @Test
    fun `ServerUserServiceRuntime starts ServerRunner and shuts down cleanly on destroy`() {
        val exitCount = AtomicInteger(0)
        val clock = TestServerClock()
        val runtime = ServerUserServiceRuntime(
            clockFactory = { clock },
            environmentFactory = { clk, _, _ -> HeadlessTestEnvironment(clk) },
            bypassHiddenApis = {},
            pidProvider = { 7777 },
            uidProvider = { 2000 },
            exitHandler = { exitCount.incrementAndGet() }
        )

        val pairingSecret = SessionSecrets.generate()
        val clientSecret = pairingSecret.copyOf()
        val wrongSecret = SessionSecrets.generate()

        try {
            val boundPort = runtime.startServer(
                bindAddress = "127.0.0.1",
                port = 0,
                pairingSecret = pairingSecret,
                logLevelOrdinal = LogLevel.INFO.ordinal,
                bitrateModeOrdinal = BitrateMode.CBR.ordinal,
                sendBufferBytes = TcpPeerSocket.DEFAULT_SEND_BUFFER_BYTES
            )

            assertTrue(boundPort > 0)
            assertTrue(runtime.isServerRunning())
            assertTrue(pairingSecret.all { it == 0.toByte() })
            assertEquals(
                "RUNNING port=$boundPort method=shizuku active=0 pid=7777",
                runtime.queryStatusLine()
            )

            assertWrongSecretRejected(boundPort, wrongSecret)
            // Clear the 1 s per-IP auth failure back-off deterministically using TestServerClock.
            clock.advanceBy(1_500L)
            assertValidSecretHandshakeSucceeds(boundPort, clientSecret)

            runtime.destroy()
            assertFalse(runtime.isServerRunning())
            assertEquals("STOPPED", runtime.queryStatusLine())
            assertEquals(1, exitCount.get())
        } finally {
            clientSecret.fill(0)
            wrongSecret.fill(0)
            runtime.stopServer()
        }
    }

    private fun assertClassExposesNoForbiddenTypes(
        clazz: Class<*>,
        forbiddenTypeNames: Set<String>
    ) {
        for (ctor in clazz.constructors) {
            for (param in ctor.parameterTypes) {
                assertFalse(
                    "${clazz.name} constructor must not depend on ${param.name}",
                    param.name in forbiddenTypeNames
                )
            }
        }
        for (method in clazz.declaredMethods) {
            assertFalse(
                "${clazz.name}.${method.name} return type must not depend on " +
                    method.returnType.name,
                method.returnType.name in forbiddenTypeNames
            )
            for (param in method.parameterTypes) {
                assertFalse(
                    "${clazz.name}.${method.name} parameter must not depend on ${param.name}",
                    param.name in forbiddenTypeNames
                )
            }
        }
        for (field in clazz.declaredFields) {
            assertFalse(
                "${clazz.name}.${field.name} field must not depend on ${field.type.name}",
                field.type.name in forbiddenTypeNames
            )
        }
    }

    private fun assertWrongSecretRejected(boundPort: Int, wrongSecret: ByteArray) {
        Socket().use { badSocket ->
            badSocket.connect(InetSocketAddress("127.0.0.1", boundPort), SOCKET_TIMEOUT_MS)
            badSocket.soTimeout = SOCKET_TIMEOUT_MS
            val badAuth = HkdfAuthenticator(wrongSecret, AuthMode.PAIRING_SECRET)
            try {
                val cw = ControlWriter(badSocket.getOutputStream())
                val fr = FrameReader(badSocket.getInputStream())
                val nonce = ByteArray(ProtocolV2.NONCE_SIZE).also { SecureRandom().nextBytes(it) }
                val badHandshake = ClientHandshake(badAuth, Features.SECURE_CHANNEL, nonce)
                cw.writePayload(badHandshake.hello())
                badSocket.getOutputStream().flush()

                val hdr = FrameHeader()
                assertTrue(fr.readHeader(hdr))
                fr.readPayload(hdr)
                assertEquals(MessageType.SERVER_HELLO, hdr.type)

                cw.writePayload(badHandshake.onServerHello(fr.payload, 0, hdr.length))
                badSocket.getOutputStream().flush()

                assertTrue(fr.readHeader(hdr))
                fr.readPayload(hdr)
                assertEquals(MessageType.ERROR, hdr.type)
                assertEquals(
                    ErrorCode.AUTH_FAILED,
                    ErrorMessage.decode(fr.payload, 0, hdr.length).code
                )
            } finally {
                badAuth.close()
            }
        }
    }

    private fun assertValidSecretHandshakeSucceeds(boundPort: Int, clientSecret: ByteArray) {
        Socket().use { goodSocket ->
            goodSocket.connect(InetSocketAddress("127.0.0.1", boundPort), SOCKET_TIMEOUT_MS)
            goodSocket.soTimeout = SOCKET_TIMEOUT_MS
            val goodAuth = HkdfAuthenticator(clientSecret, AuthMode.PAIRING_SECRET)
            try {
                val cw = ControlWriter(goodSocket.getOutputStream())
                val fr = FrameReader(goodSocket.getInputStream())
                val nonce = ByteArray(ProtocolV2.NONCE_SIZE).also { SecureRandom().nextBytes(it) }
                val handshake = ClientHandshake(goodAuth, Features.SECURE_CHANNEL, nonce)
                cw.writePayload(handshake.hello())
                goodSocket.getOutputStream().flush()

                val hdr = FrameHeader()
                assertTrue(fr.readHeader(hdr))
                fr.readPayload(hdr)
                assertEquals(MessageType.SERVER_HELLO, hdr.type)

                cw.writePayload(handshake.onServerHello(fr.payload, 0, hdr.length))
                goodSocket.getOutputStream().flush()

                assertTrue(fr.readHeader(hdr))
                fr.readPayload(hdr)
                assertEquals(MessageType.AUTH_PROOF, hdr.type)
                handshake.onServerProof(fr.payload, 0, hdr.length)

                val keys = checkNotNull(handshake.deriveSessionKeys())
                try {
                    cw.cipher = keys.newClientOutboundCipher()
                    fr.cipher = keys.newClientInboundCipher()
                } finally {
                    keys.close()
                }
                cw.phase = Phase.SESSION
                fr.phase = Phase.SESSION

                assertTrue(fr.readHeader(hdr))
                fr.readPayload(hdr)
                assertEquals(MessageType.DEVICE_INFO, hdr.type)
                assertEquals(
                    "ContextFreePhone",
                    DeviceInfo.decode(fr.payload, 0, hdr.length).model
                )
            } finally {
                goodAuth.close()
            }
        }
    }

    private class TestServerClock : ServerClock {
        private val mono = AtomicLong(1_000L)
        fun advanceBy(ms: Long) {
            mono.addAndGet(ms)
        }

        override fun monotonicMillis(): Long = mono.get()
        override fun monotonicMicros(): Long = mono.get() * 1_000L
        override fun uptimeMillis(): Long = mono.get()
        override fun wallTimeMillis(): Long = 1_700_000_000_000L + mono.get()
    }

    private class HeadlessTestEnvironment(private val clock: ServerClock) : SessionEnvironment {
        override val capabilities: Int = Features.SECURE_CHANNEL

        override fun queryDeviceInfo(): DeviceInfo = DeviceInfo(
            sdkInt = 35,
            launchMode = LaunchMode.SHELL,
            display = DisplayGeometry(1080, 2400, 0),
            manufacturer = "TestMfg",
            model = "ContextFreePhone"
        )

        override fun createInjector(display: DisplayGeometry): InputInjector = InputInjector(
            displayWidth = display.width,
            displayHeight = display.height,
            sink = object : InjectorSink {
                override fun injectTouch(
                    downTimeMs: Long,
                    eventTimeMs: Long,
                    action: Int,
                    pointerCount: Int,
                    pointerIds: IntArray,
                    xCoords: FloatArray,
                    yCoords: FloatArray
                ) = Unit

                override fun injectKey(
                    downTimeMs: Long,
                    eventTimeMs: Long,
                    action: Int,
                    keyCode: Int
                ) = Unit

                override fun expandNotificationShade() = Unit
                override fun collapseNotificationShade() = Unit
                override fun toggleScreenRotation() = Unit
            },
            clock = clock,
            logger = Logger(minLevel = LogLevel.ERROR)
        )

        override fun createMediaPipeline(
            display: DisplayGeometry,
            sink: SessionFrameSink,
            negotiatedFeatures: Int,
            onGeometryChanged: (DisplayGeometry) -> Unit
        ): MediaPipeline = object : MediaPipeline {
            override fun start() = Unit
            override fun pause() = Unit
            override fun resume() = Unit
            override fun requestKeyframe() = Unit
            override fun reconfigure(bitrateBps: Int, fps: Int, scale: Float) = Unit
            override fun close() = Unit
        }
    }

    private companion object {
        const val SOCKET_TIMEOUT_MS = 2_000
    }
}
