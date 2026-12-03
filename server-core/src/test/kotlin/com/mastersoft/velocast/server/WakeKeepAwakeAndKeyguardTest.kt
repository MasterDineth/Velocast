package com.mastersoft.velocast.server

import android.view.KeyEvent
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.FrameReader
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.KeyAction
import com.mastersoft.velocast.protocol.KeyCodes
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.security.SecureRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeKeepAwakeAndKeyguardTest {

    @Test
    fun sleepingPhoneWakesOnConnectWithKeycodeWakeupNeverPower() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val env = FakeSessionEnvironment(clock, logger).apply {
            initialScreenInteractive = false
            wakeKeyWakesScreen = true
            displayPowerSupported = true
        }
        val socket = FakePeerSocket()
        val session = newSession(socket, env, clock, logger)
        val thread = Thread({ session.run() }, "test-wake-connect").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            cw.ping(42)
            cw.bye()
            socket.clientOut.flush()

            val statuses = readStatusesUntilBye(fr)
            assertFalse(statuses.any { it.kind == StatusKind.SCREEN_OFF })
            assertEquals(
                listOf(
                    KeyEvent.ACTION_DOWN to KeyCodes.WAKEUP,
                    KeyEvent.ACTION_UP to KeyCodes.WAKEUP
                ),
                env.sink.keyCalls.map { it.action to it.keyCode }
            )
            assertFalse(env.sink.keyCalls.any { it.keyCode == KeyCodes.POWER })
            assertTrue(env.createdControllers[0].screenInteractive)
            thread.join(2_000L)
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }

    @Test
    fun reportsScreenOffWhenDisplayStaysOffAndClearsWhenActionWakeSucceeds() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val env = FakeSessionEnvironment(clock, logger).apply {
            initialScreenInteractive = false
            wakeKeyWakesScreen = false
            displayPowerSupported = true
        }
        val socket = FakePeerSocket()
        val session = newSession(socket, env, clock, logger)
        val thread = Thread({ session.run() }, "test-screen-off-status").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            val h = FrameHeader()
            assertTrue(fr.readHeader(h))
            assertEquals(MessageType.STATUS, h.type)
            fr.readPayload(h)
            assertEquals(Status(StatusKind.SCREEN_OFF, 1), Status.decode(fr.payload, 0, h.length))

            env.wakeKeyWakesScreen = true
            cw.action(DeviceAction.DISPLAY_POWER_OFF)
            cw.action(DeviceAction.WAKE)
            cw.bye()
            socket.clientOut.flush()

            val statuses = readStatusesUntilBye(fr)
            assertEquals(
                listOf(
                    Status(StatusKind.DISPLAY_POWER, 0),
                    Status(StatusKind.DISPLAY_POWER, 1),
                    Status(StatusKind.SCREEN_OFF, 0)
                ),
                statuses
            )
            thread.join(2_000L)
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }

    @Test
    fun keepAwakeAcquiresOnStartReleasesOnPauseReacquiresOnResumeAndReleasesOnExit() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val env = FakeSessionEnvironment(clock, logger).apply {
            displayPowerSupported = true
        }
        val socket = FakePeerSocket()
        val session = newSession(socket, env, clock, logger)
        val thread = Thread({ session.run() }, "test-keep-awake").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            val keepAwake = env.createdKeepAwakes.single()
            assertTrue(keepAwake.isActive)
            assertEquals(1, keepAwake.acquireCount.get())

            cw.action(DeviceAction.DISPLAY_POWER_OFF)
            cw.request(MessageType.PAUSE)
            cw.request(MessageType.RESUME)
            cw.bye()
            socket.clientOut.flush()

            val statuses = readStatusesUntilBye(fr)
            assertEquals(
                listOf(
                    Status(StatusKind.DISPLAY_POWER, 0),
                    Status(StatusKind.PAUSED, 1),
                    Status(StatusKind.PAUSED, 0)
                ),
                statuses
            )
            thread.join(2_000L)
            assertFalse(keepAwake.isActive)
            assertEquals(2, keepAwake.acquireCount.get())
            assertEquals(2, keepAwake.releaseCount.get())
            assertEquals(1, keepAwake.closeCount.get())
            assertEquals(1, env.createdPipelines[0].startCount.get())
            assertTrue(env.createdPipelines[0].closed)
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }

    @Test
    fun displayPowerOffKeepsCaptureAndKeepAwakeRunningAndRestoresOnExit() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val env = FakeSessionEnvironment(clock, logger).apply {
            initialDisplayPowerOn = true
            displayPowerSupported = true
        }
        val socket = FakePeerSocket()
        val session = newSession(socket, env, clock, logger)
        val thread = Thread({ session.run() }, "test-display-power-capture").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            cw.action(DeviceAction.DISPLAY_POWER_OFF)
            cw.ping(7)
            socket.clientOut.flush()

            val h = FrameHeader()
            assertTrue(fr.readHeader(h))
            fr.readPayload(h)
            assertEquals(
                Status(StatusKind.DISPLAY_POWER, 0),
                Status.decode(fr.payload, 0, h.length)
            )
            assertTrue(fr.readHeader(h))
            assertEquals(MessageType.PONG, h.type)
            fr.readPayload(h)

            val pipeline = env.createdPipelines.single()
            assertEquals(1, pipeline.startCount.get())
            assertEquals(0, pipeline.pauseCount.get())
            assertFalse(pipeline.closed)
            assertTrue(env.createdKeepAwakes.single().isActive)
            assertFalse(env.createdControllers.single().currentPanelPowerOn)

            cw.bye()
            socket.clientOut.flush()
            thread.join(2_000L)

            assertEquals(listOf(false), env.createdControllers.single().powerChanges)
            assertTrue(env.createdControllers.single().currentPanelPowerOn)
            assertFalse(env.createdKeepAwakes.single().isActive)
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }

    @Test
    fun reportsLockedStatusOnConnectAndUnlockTransitionWithoutLoggingDigits() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val env = FakeSessionEnvironment(clock, logger).apply {
            initialKeyguardLocked = true
        }
        env.sink.onKeyUp = { code ->
            if (code == KeyCodes.ENTER) {
                env.createdKeyguards.lastOrNull()?.locked = false
            }
        }
        val socket = FakePeerSocket()
        val session = newSession(socket, env, clock, logger)
        val thread = Thread({ session.run() }, "test-keyguard-status").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            val h = FrameHeader()
            assertTrue(fr.readHeader(h))
            fr.readPayload(h)
            assertEquals(
                Status(StatusKind.SCREEN_LOCKED, 1),
                Status.decode(fr.payload, 0, h.length)
            )

            for (digit in charArrayOf('4', '2', '8', '9')) {
                val code = KeyCodes.forDigit(digit)
                cw.key(code, KeyAction.DOWN)
                cw.key(code, KeyAction.UP)
            }
            cw.key(KeyCodes.ENTER, KeyAction.DOWN)
            cw.key(KeyCodes.ENTER, KeyAction.UP)
            cw.bye()
            socket.clientOut.flush()

            val statuses = readStatusesUntilBye(fr)
            assertEquals(listOf(Status(StatusKind.SCREEN_LOCKED, 0)), statuses)
            thread.join(2_000L)

            val allLogs = logger.snapshot().joinToString("\n") { it.formatLine() }
            assertFalse(allLogs.contains("4289"))
            for (code in listOf(
                KeyCodes.KEY_4,
                KeyCodes.KEY_2,
                KeyCodes.KEY_8,
                KeyCodes.KEY_9
            )) {
                assertFalse("Log leaked keyCode $code", allLogs.contains("keyCode=$code"))
            }
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }

    @Test
    fun wrongPinEnterWithLockedKeyguardReEmitsScreenLockedStatus() {
        val clock = FakeServerClock(1_000L)
        val logger =
            Logger(minLevel = LogLevel.DEBUG, stderr = PrintStream(ByteArrayOutputStream()))
        val env = FakeSessionEnvironment(clock, logger).apply {
            initialKeyguardLocked = true
        }
        val socket = FakePeerSocket()
        val session = newSession(socket, env, clock, logger)
        val thread = Thread({ session.run() }, "test-wrong-pin-relock").apply { start() }
        try {
            val (cw, fr) = TestClientDriver.authenticate(socket)
            val h = FrameHeader()
            assertTrue(fr.readHeader(h))
            fr.readPayload(h)
            assertEquals(
                Status(StatusKind.SCREEN_LOCKED, 1),
                Status.decode(fr.payload, 0, h.length)
            )

            for (digit in charArrayOf('0', '0', '0', '0')) {
                val code = KeyCodes.forDigit(digit)
                cw.key(code, KeyAction.DOWN)
                cw.key(code, KeyAction.UP)
            }
            cw.key(KeyCodes.ENTER, KeyAction.DOWN)
            cw.key(KeyCodes.ENTER, KeyAction.UP)
            cw.bye()
            socket.clientOut.flush()

            val statuses = readStatusesUntilBye(fr)
            assertEquals(listOf(Status(StatusKind.SCREEN_LOCKED, 1)), statuses)
            thread.join(2_000L)
        } finally {
            session.closeAndAwait()
            thread.join(2_000L)
            logger.close()
        }
    }

    private fun newSession(
        socket: FakePeerSocket,
        env: FakeSessionEnvironment,
        clock: FakeServerClock,
        logger: Logger
    ): ServerSession = ServerSession(
        id = 1L,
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

    private fun readStatusesUntilBye(fr: FrameReader): List<Status> {
        val h = FrameHeader()
        val out = mutableListOf<Status>()
        while (fr.readHeader(h)) {
            fr.readPayload(h)
            if (h.type == MessageType.STATUS) {
                out += Status.decode(fr.payload, 0, h.length)
            } else if (h.type == MessageType.BYE) {
                break
            }
        }
        return out
    }
}
