package com.mastersoft.velocast.server

import android.view.KeyEvent
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.KeyAction
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.protocol.TextInput
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextInputMappingTest {

    @Test
    fun asciiKeyMapMapsLowercaseDigitsWhitespaceAndUnshiftedPunctuation() {
        val lowerA = AsciiKeyMap.mapAsciiChar('a')
        assertEquals(
            listOf(
                KeyStroke(KeyAction.DOWN, KeyEvent.KEYCODE_A, 0),
                KeyStroke(KeyAction.UP, KeyEvent.KEYCODE_A, 0)
            ),
            lowerA
        )

        val digit7 = AsciiKeyMap.mapAsciiChar('7')
        assertEquals(
            listOf(
                KeyStroke(KeyAction.DOWN, KeyEvent.KEYCODE_7, 0),
                KeyStroke(KeyAction.UP, KeyEvent.KEYCODE_7, 0)
            ),
            digit7
        )

        val space = AsciiKeyMap.mapAsciiChar(' ')
        assertEquals(KeyEvent.KEYCODE_SPACE, space?.first()?.keyCode)

        val newline = AsciiKeyMap.mapAsciiChar('\n')
        assertEquals(KeyEvent.KEYCODE_ENTER, newline?.first()?.keyCode)

        val slash = AsciiKeyMap.mapAsciiChar('/')
        assertEquals(
            listOf(
                KeyStroke(KeyAction.DOWN, KeyEvent.KEYCODE_SLASH, 0),
                KeyStroke(KeyAction.UP, KeyEvent.KEYCODE_SLASH, 0)
            ),
            slash
        )
    }

    @Test
    fun asciiKeyMapWrapsUppercaseAndShiftedSymbolsWithShiftMetaState() {
        val shiftMeta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        val upperZ = AsciiKeyMap.mapAsciiChar('Z')
        assertEquals(
            listOf(
                KeyStroke(KeyAction.DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, shiftMeta),
                KeyStroke(KeyAction.DOWN, KeyEvent.KEYCODE_Z, shiftMeta),
                KeyStroke(KeyAction.UP, KeyEvent.KEYCODE_Z, shiftMeta),
                KeyStroke(KeyAction.UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0)
            ),
            upperZ
        )

        val shiftedSymbols = mapOf(
            '!' to KeyEvent.KEYCODE_1,
            '@' to KeyEvent.KEYCODE_2,
            '#' to KeyEvent.KEYCODE_3,
            '$' to KeyEvent.KEYCODE_4,
            '%' to KeyEvent.KEYCODE_5,
            '^' to KeyEvent.KEYCODE_6,
            '&' to KeyEvent.KEYCODE_7,
            '*' to KeyEvent.KEYCODE_8,
            '(' to KeyEvent.KEYCODE_9,
            ')' to KeyEvent.KEYCODE_0,
            '_' to KeyEvent.KEYCODE_MINUS,
            '+' to KeyEvent.KEYCODE_EQUALS,
            '{' to KeyEvent.KEYCODE_LEFT_BRACKET,
            '}' to KeyEvent.KEYCODE_RIGHT_BRACKET,
            '|' to KeyEvent.KEYCODE_BACKSLASH,
            ':' to KeyEvent.KEYCODE_SEMICOLON,
            '"' to KeyEvent.KEYCODE_APOSTROPHE,
            '<' to KeyEvent.KEYCODE_COMMA,
            '>' to KeyEvent.KEYCODE_PERIOD,
            '?' to KeyEvent.KEYCODE_SLASH,
            '~' to KeyEvent.KEYCODE_GRAVE
        )
        for ((ch, expectedCode) in shiftedSymbols) {
            val strokes = AsciiKeyMap.mapAsciiChar(ch)
            assertNotNull("Expected strokes for '$ch'", strokes)
            assertEquals(4, strokes!!.size)
            assertEquals(KeyEvent.KEYCODE_SHIFT_LEFT, strokes[0].keyCode)
            assertEquals(shiftMeta, strokes[0].metaState)
            assertEquals(expectedCode, strokes[1].keyCode)
            assertEquals(KeyAction.DOWN, strokes[1].action)
            assertEquals(shiftMeta, strokes[1].metaState)
            assertEquals(expectedCode, strokes[2].keyCode)
            assertEquals(KeyAction.UP, strokes[2].action)
            assertEquals(KeyEvent.KEYCODE_SHIFT_LEFT, strokes[3].keyCode)
            assertEquals(0, strokes[3].metaState)
        }
    }

    @Test
    fun nonAsciiCharactersReturnNullFromAsciiMapperAndRouteToClipboardPaste() {
        assertNull(AsciiKeyMap.mapAsciiChar('é'))
        assertNull(AsciiKeyMap.mapAsciiChar('日'))

        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val sink = FakeInjectorSink()
        val injector = InputInjector(1080, 2400, sink, clock, logger)
        val clipboard = FakeClipboardBackend(isSupported = true)
        val processor = TextInputProcessor(AsciiKeyMap)

        val mixedUnicode = "Hello café 日本語 🌍"
        val recordedClipboardCallbacks = mutableListOf<String>()
        val route = processor.injectText(mixedUnicode, injector, clipboard) {
            recordedClipboardCallbacks.add(it)
        }

        assertEquals(TextRoute.CLIPBOARD_PASTE, route)
        assertEquals(listOf(mixedUnicode), clipboard.writtenTexts)
        assertEquals(listOf(mixedUnicode), recordedClipboardCallbacks)
        assertEquals(
            listOf(
                KeyEvent.ACTION_DOWN to InputInjector.KEYCODE_PASTE,
                KeyEvent.ACTION_UP to InputInjector.KEYCODE_PASTE
            ),
            sink.keyCalls.map { it.action to it.keyCode }
        )
        logger.close()
    }

    @Test
    fun pureAsciiRoutesToVirtualKeyboardKeyEventsWithoutTouchingClipboard() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val sink = FakeInjectorSink()
        val injector = InputInjector(1080, 2400, sink, clock, logger)
        val clipboard = FakeClipboardBackend(isSupported = true)
        val processor = TextInputProcessor(VirtualKeyboardCharKeyMapper(AsciiKeyMap, logger))

        val route = processor.injectText("Hi!", injector, clipboard)

        assertEquals(TextRoute.ASCII_KEY_EVENTS, route)
        assertTrue(clipboard.writtenTexts.isEmpty())
        val expectedShift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        assertEquals(
            listOf(
                Triple(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, expectedShift),
                Triple(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_H, expectedShift),
                Triple(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_H, expectedShift),
                Triple(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0),
                Triple(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_I, 0),
                Triple(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_I, 0),
                Triple(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, expectedShift),
                Triple(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_1, expectedShift),
                Triple(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_1, expectedShift),
                Triple(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0)
            ),
            sink.keyCalls.map { Triple(it.action, it.keyCode, it.metaState) }
        )
        logger.close()
    }

    @Test
    fun serverSessionHandlesAsciiAndUnicodeTextAndNeverLogsTypedText() {
        val clock = FakeServerClock(1_000L)
        val logOut = ByteArrayOutputStream()
        val logger = Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(logOut))
        val env = FakeSessionEnvironment(clock, logger)
        val socket = FakePeerSocket()
        val session = ServerSession(
            id = 42L,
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
        val thread = Thread({ session.run() }, "test-text-session").apply { start() }
        try {
            val (cw, _) = TestClientDriver.authenticate(socket)
            val asciiSecret = "A1!"
            val unicodeSecret = "café-secret-λ"
            cw.writePayload(TextInput(asciiSecret))
            cw.writePayload(TextInput(unicodeSecret))
            cw.bye()
            socket.clientOut.flush()
            thread.join(2_000L)

            val clipboard = env.createdClipboards.single()
            assertEquals(listOf(unicodeSecret), clipboard.writtenTexts)
            assertTrue(
                env.sink.keyCalls.any {
                    it.keyCode == KeyEvent.KEYCODE_A &&
                        (it.metaState and KeyEvent.META_SHIFT_ON) != 0
                }
            )
            assertTrue(env.sink.keyCalls.any { it.keyCode == InputInjector.KEYCODE_PASTE })

            val logText = logOut.toString(Charsets.UTF_8.name())
            assertFalse(logText.contains(asciiSecret))
            assertFalse(logText.contains(unicodeSecret))
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }

    @Test
    fun serverSessionEmitsDegradedClipboardStatusWhenNonAsciiHasNoClipboard() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val env = FakeSessionEnvironment(clock, logger).apply { clipboardSupported = false }
        val socket = FakePeerSocket()
        val session = ServerSession(
            id = 43L,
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
        val thread = Thread({ session.run() }, "test-text-no-clip").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            cw.writePayload(TextInput("emoji 🚀"))
            socket.clientOut.flush()

            val h = FrameHeader()
            assertTrue(fr.readHeader(h))
            fr.readPayload(h)
            assertEquals(MessageType.STATUS, h.type)
            val status = Status.decode(fr.payload, 0, h.length)
            assertEquals(StatusKind.DEGRADED, status.kind)
            assertEquals("clipboard", status.detail)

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
