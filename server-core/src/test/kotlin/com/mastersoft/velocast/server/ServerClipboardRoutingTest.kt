package com.mastersoft.velocast.server

import android.view.KeyEvent
import com.mastersoft.velocast.protocol.ClipboardMessage
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.TextInput
import com.mastersoft.velocast.server.platform.ClipboardBackend
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerClipboardRoutingTest {

    private fun buildSession(
        socket: FakePeerSocket,
        env: SessionEnvironment,
        clock: ServerClock,
        logger: Logger
    ) = ServerSession(
        id = 51L,
        peerSocket = socket,
        authenticator = HkdfAuthenticator(TestClientDriver.DEFAULT_SECRET),
        environment = env,
        clock = clock,
        logger = logger,
        handshakeTimer = FakeHandshakeTimer(),
        handshakeTimeoutMs = 3_000L,
        sessionIdleTimeoutMs = 5_000L,
        random = SecureRandom(),
        onActivate = { it.markActiveFromGuard() },
        onAuthFailed = {},
        onClosed = {}
    )

    @Test
    fun clientClipboardPasteSetsClipboardAndInjectsPasteWithoutEchoingBackToViewer() {
        val clock = FakeServerClock(1_000L)
        val logOut = ByteArrayOutputStream()
        val logger = Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(logOut))
        val env = FakeSessionEnvironment(clock, logger)
        val socket = FakePeerSocket()
        val session = buildSession(socket, env, clock, logger)
        val thread = Thread({ session.run() }, "test-clip-routing").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            val clipboard = env.createdClipboards.single()
            assertEquals(1, clipboard.listenerRegisteredCount)

            val viewerSecret = "viewer-clipboard-secret-123"
            cw.writePayload(ClipboardMessage(paste = true, text = viewerSecret))
            cw.ping(7)
            socket.clientOut.flush()

            val h = FrameHeader()
            assertTrue(fr.readHeader(h))
            fr.readPayload(h)
            assertEquals(MessageType.PONG, h.type)

            clipboard.simulateHostClipboardChange(viewerSecret)
            val hostSecret = "host-clipboard-secret-456"
            clipboard.simulateHostClipboardChange(hostSecret)

            assertTrue(fr.readHeader(h))
            fr.readPayload(h)
            assertEquals(MessageType.CLIPBOARD, h.type)
            assertEquals(
                ClipboardMessage(paste = false, text = hostSecret),
                ClipboardMessage.decode(fr.payload, 0, h.length)
            )
            assertEquals(listOf(viewerSecret), clipboard.writtenTexts)
            assertEquals(
                listOf(
                    KeyEvent.ACTION_DOWN to InputInjector.KEYCODE_PASTE,
                    KeyEvent.ACTION_UP to InputInjector.KEYCODE_PASTE
                ),
                env.sink.keyCalls.map { it.action to it.keyCode }
            )

            cw.bye()
            socket.clientOut.flush()
            thread.join(2_000L)
            assertEquals(1, clipboard.listenerClosedCount)
            val logs = logOut.toString(Charsets.UTF_8.name())
            assertFalse(logs.contains(viewerSecret))
            assertFalse(logs.contains(hostSecret))
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }

    @Test
    fun fallsBackToPollingHostClipboardOnPingWhenListenerIsUnavailable() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val env = FakeSessionEnvironment(clock, logger)
        val noListenerClipboard = FakeClipboardBackend(isSupported = true).apply {
            supportsListener = false
            currentText = "initial-host-clip"
        }
        val customEnv = object : SessionEnvironment by env {
            override fun createClipboardBackend() = noListenerClipboard
        }
        val socket = FakePeerSocket()
        val session = ServerSession(
            id = 52L,
            peerSocket = socket,
            authenticator = HkdfAuthenticator(TestClientDriver.DEFAULT_SECRET),
            environment = customEnv,
            clock = clock,
            logger = logger,
            handshakeTimer = FakeHandshakeTimer(),
            handshakeTimeoutMs = 3_000L,
            sessionIdleTimeoutMs = 5_000L,
            random = SecureRandom(),
            onActivate = { it.markActiveFromGuard() },
            onAuthFailed = {},
            onClosed = {}
        )
        val thread = Thread({ session.run() }, "test-clip-poll").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            assertEquals(0, noListenerClipboard.listenerRegisteredCount)

            cw.ping(1)
            socket.clientOut.flush()

            val h = FrameHeader()
            var receivedClip: ClipboardMessage? = null
            repeat(2) {
                assertTrue(fr.readHeader(h))
                fr.readPayload(h)
                if (h.type == MessageType.CLIPBOARD) {
                    receivedClip = ClipboardMessage.decode(fr.payload, 0, h.length)
                }
            }
            assertEquals(ClipboardMessage(paste = false, text = "initial-host-clip"), receivedClip)

            cw.bye()
            socket.clientOut.flush()
            thread.join(2_000L)
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }

    @Test
    fun suppressesEchoWhenSetTextSynchronouslyFiresPrimaryClipListener() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val env = FakeSessionEnvironment(clock, logger)
        val delegate = FakeClipboardBackend(isSupported = true)
        val immediateCallbackClipboard = object : ClipboardBackend by delegate {
            override fun setText(text: String): Boolean {
                val ok = delegate.setText(text)
                delegate.simulateHostClipboardChange(text)
                return ok
            }
        }
        val customEnv = object : SessionEnvironment by env {
            override fun createClipboardBackend() = immediateCallbackClipboard
        }
        val socket = FakePeerSocket()
        val session = ServerSession(
            id = 53L,
            peerSocket = socket,
            authenticator = HkdfAuthenticator(TestClientDriver.DEFAULT_SECRET),
            environment = customEnv,
            clock = clock,
            logger = logger,
            handshakeTimer = FakeHandshakeTimer(),
            handshakeTimeoutMs = 3_000L,
            sessionIdleTimeoutMs = 5_000L,
            random = SecureRandom(),
            onActivate = { it.markActiveFromGuard() },
            onAuthFailed = {},
            onClosed = {}
        )
        val thread = Thread({ session.run() }, "test-clip-sync-echo").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            assertEquals(1, delegate.listenerRegisteredCount)

            val clipText = "sync-callback-clip"
            cw.writePayload(ClipboardMessage(paste = false, text = clipText))
            cw.ping(10)
            socket.clientOut.flush()

            val h = FrameHeader()
            assertTrue(fr.readHeader(h))
            fr.readPayload(h)
            assertEquals(MessageType.PONG, h.type)

            val unicodeText = "café"
            cw.writePayload(TextInput(unicodeText))
            cw.ping(11)
            socket.clientOut.flush()

            assertTrue(fr.readHeader(h))
            fr.readPayload(h)
            assertEquals(MessageType.PONG, h.type)
            assertEquals(listOf(clipText, unicodeText), delegate.writtenTexts)

            cw.bye()
            socket.clientOut.flush()
            thread.join(2_000L)
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }
}
