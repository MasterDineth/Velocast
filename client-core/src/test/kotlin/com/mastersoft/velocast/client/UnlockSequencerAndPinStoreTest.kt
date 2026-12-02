package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.AuthMode
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.JvmAesGcmEnvelopeCipher
import com.mastersoft.velocast.protocol.KeyAction
import com.mastersoft.velocast.protocol.KeyCodes
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SecretRedactor
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.protocol.TouchAction
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class UnlockSequencerAndPinStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeUnlockInjector(override var isEncryptedChannel: Boolean = true) :
        UnlockInjector {
        val events = mutableListOf<String>()

        override suspend fun wake() {
            events += "WAKE"
        }

        override suspend fun swipeUp(
            pointerId: Int,
            startX: Float,
            startY: Float,
            endX: Float,
            endY: Float,
            steps: Int,
            stepDelayMs: Long
        ) {
            events += "SWIPE_UP(ptr=$pointerId,steps=$steps)"
        }

        override suspend fun pressKey(keyCode: Int) {
            events += "KEY($keyCode)"
        }
    }

    private fun encryptedSessionHarness(): Pair<FakeServerLauncher, FakeStreamTransport> {
        val secret = ByteArray(32) { idx -> (idx + 1).toByte() }
        val serverAuth = HkdfAuthenticator(secret, AuthMode.SESSION_SECRET)
        val clientAuth = HkdfAuthenticator(secret, AuthMode.SESSION_SECRET)
        val transport = FakeStreamTransport(serverAuthenticator = serverAuth)
        val launcher = FakeServerLauncher(
            defaultEndpoint = defaultTestEndpoint(authenticator = clientAuth),
            emitPhases = false
        )
        return launcher to transport
    }

    @Test
    fun `UnlockSequencer sends wake swipe digits ENTER once and zeroes PIN buffer`() = runTest {
        val injector = FakeUnlockInjector(isEncryptedChannel = true)
        val diagnostics = mutableListOf<String>()
        val sequencer = UnlockSequencer(
            timings = UnlockTimings(
                afterWakeDelayMs = 10L,
                swipeStepDelayMs = 5L,
                afterSwipeDelayMs = 10L,
                betweenDigitsDelayMs = 5L,
                swipeSteps = 3
            ),
            delayFn = {},
            onDiagnostics = { diagnostics += it }
        )

        val pinChars = charArrayOf('0', '4', '8', '9')
        var providerCalls = 0
        val first = sequencer.attemptOnce(
            pinProvider = {
                providerCalls += 1
                pinChars
            },
            injector = injector
        )
        assertEquals(UnlockAttemptResult.Submitted, first)
        assertTrue(pinChars.all { it == '\u0000' })
        assertEquals(
            listOf(
                "WAKE",
                "SWIPE_UP(ptr=${ProtocolV2.MAX_POINTER_ID},steps=3)",
                "KEY(${KeyCodes.KEY_0})",
                "KEY(${KeyCodes.KEY_4})",
                "KEY(${KeyCodes.KEY_8})",
                "KEY(${KeyCodes.KEY_9})",
                "KEY(${KeyCodes.ENTER})"
            ),
            injector.events
        )

        val second = sequencer.attemptOnce(
            pinProvider = {
                providerCalls += 1
                charArrayOf('0', '4', '8', '9')
            },
            injector = injector
        )
        assertEquals(UnlockAttemptResult.AlreadyAttempted, second)
        assertEquals(1, providerCalls)
        assertEquals(7, injector.events.size)

        val joinedDiag = diagnostics.joinToString("\n")
        assertTrue(joinedDiag.contains("pin=****"))
        assertFalse(joinedDiag.contains("0489"))
        val redactedKey = ControlCommand.Key(KeyCodes.KEY_4, KeyAction.DOWN).toString()
        assertTrue(redactedKey.contains(SecretRedactor.REDACTED_MARKER))
        assertFalse(redactedKey.contains("${KeyCodes.KEY_4}"))
    }

    @Test
    fun `UnlockSequencer refuses unencrypted channel and handles credential auth gating`() =
        runTest {
            val unencrypted = FakeUnlockInjector(isEncryptedChannel = false)
            val diag = mutableListOf<String>()
            val seq1 = UnlockSequencer(delayFn = {}, onDiagnostics = { diag += it })
            var calls = 0
            val blocked = seq1.attemptOnce(
                pinProvider = {
                    calls += 1
                    charArrayOf('1', '2', '3', '4')
                },
                injector = unencrypted
            )
            assertEquals(UnlockAttemptResult.BlockedUnencrypted, blocked)
            assertEquals(0, calls)
            assertTrue(unencrypted.events.isEmpty())

            val encrypted = FakeUnlockInjector(isEncryptedChannel = true)
            val seq2 = UnlockSequencer(delayFn = {}, onDiagnostics = { diag += it })
            val authReq = seq2.attemptOnce(
                pinProvider = {
                    throw PinAuthenticationRequiredException("locked keystore")
                },
                injector = encrypted
            )
            assertEquals(UnlockAttemptResult.CredentialAuthRequired, authReq)
            assertFalse(seq2.hasAttempted)
            assertTrue(encrypted.events.isEmpty())

            val unlockedPin = charArrayOf('2', '4', '6', '8')
            val afterAuth = seq2.attemptOnce(
                pinProvider = { unlockedPin },
                injector = encrypted
            )
            assertEquals(UnlockAttemptResult.Submitted, afterAuth)
            assertTrue(seq2.hasAttempted)
            assertTrue(unlockedPin.all { it == '\u0000' })

            val third = seq2.attemptOnce(
                pinProvider = { charArrayOf('2', '4', '6', '8') },
                injector = encrypted
            )
            assertEquals(UnlockAttemptResult.AlreadyAttempted, third)
        }

    @Test
    fun `SessionEngine unlocks once on SCREEN_LOCKED reaches Succeeded and never logs PIN`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = TestSchedulerClock(testScheduler)
            val (launcher, transport) = encryptedSessionHarness()
            val pinStore = InMemoryUnlockPinStore()
            pinStore.savePin(
                deviceId = "old-pixel",
                pinDigits = charArrayOf('0', '4', '8', '9'),
                authPolicy = UnlockPinAuthPolicy.KeystoreOnly,
                securityWarningAcknowledged = true
            )
            val metrics = SessionMetrics(clock = clock)
            val engine = SessionEngine(
                serverLauncher = launcher,
                transport = transport,
                parentScope = backgroundScope,
                config = SessionConfig(targetId = "old-pixel"),
                clock = clock,
                unlockPinStore = pinStore,
                unlockTimings = UnlockTimings(0L, 0L, 0L, 0L, 2),
                onUnlockDiagnostics = { metrics.recordDiagnosticsEvent("UNLOCK", it) }
            )

            engine.connect()
            runCurrent()
            assertTrue(transport.isSessionEncrypted)

            transport.enqueuePayload(Status(StatusKind.SCREEN_LOCKED, 1))
            runCurrent()

            val unlockCommands = transport.sentCommands.filter {
                it is ControlCommand.Action ||
                    it is ControlCommand.Touch ||
                    it is ControlCommand.Key
            }
            assertEquals(ControlCommand.Action(DeviceAction.WAKE), unlockCommands.first())
            val keyDownCodes = unlockCommands.filterIsInstance<ControlCommand.Key>()
                .filter { it.action == KeyAction.DOWN }
                .map { it.keyCode }
            assertEquals(
                listOf(
                    KeyCodes.KEY_0,
                    KeyCodes.KEY_4,
                    KeyCodes.KEY_8,
                    KeyCodes.KEY_9,
                    KeyCodes.ENTER
                ),
                keyDownCodes
            )
            val submittedState = engine.state.value as SessionState.Streaming
            assertEquals(UnlockAttemptState.Submitted, submittedState.unlockAttemptState)

            transport.enqueuePayload(Status(StatusKind.SCREEN_LOCKED, 0))
            runCurrent()
            val unlockedState = engine.state.value as SessionState.Streaming
            assertFalse(unlockedState.isScreenLocked)
            assertEquals(UnlockAttemptState.Succeeded, unlockedState.unlockAttemptState)

            val allDiag = metrics.diagnosticsLog.snapshot().joinToString("\n") { it.message }
            assertFalse(allDiag.contains("0489"))
            assertTrue(allDiag.contains("pin=${SecretRedactor.REDACTED_MARKER}"))

            engine.disconnect()
        }

    @Test
    fun `SessionEngine wrong PIN moves to LockedAfterAttempt and never retries across reconnect`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = TestSchedulerClock(testScheduler)
            val (launcher, transport) = encryptedSessionHarness()
            val pinStore = InMemoryUnlockPinStore()
            pinStore.savePin(
                deviceId = "old-pixel",
                pinDigits = charArrayOf('9', '9', '9', '9'),
                authPolicy = UnlockPinAuthPolicy.KeystoreOnly,
                securityWarningAcknowledged = true
            )
            val engine = SessionEngine(
                serverLauncher = launcher,
                transport = transport,
                parentScope = backgroundScope,
                config = SessionConfig(
                    targetId = "old-pixel",
                    reconnect = ReconnectConfig(
                        initialDelayMs = 100L,
                        maxDelayMs = 100L,
                        maxDurationMs = 5_000L
                    )
                ),
                clock = clock,
                unlockPinStore = pinStore,
                unlockTimings = UnlockTimings(0L, 0L, 0L, 0L, 2)
            )

            engine.connect()
            runCurrent()

            transport.enqueuePayload(Status(StatusKind.SCREEN_LOCKED, 1))
            runCurrent()
            val initialKeyCount = transport.sentCommands.count { it is ControlCommand.Key }
            assertEquals(10, initialKeyCount)

            transport.enqueuePayload(Status(StatusKind.SCREEN_LOCKED, 1))
            runCurrent()
            assertEquals(
                UnlockAttemptState.LockedAfterAttempt,
                (engine.state.value as SessionState.Streaming).unlockAttemptState
            )

            transport.enqueueFailure(IOException("transient wifi drop"))
            runCurrent()
            advanceTimeBy(100L)
            runCurrent()
            assertTrue(engine.state.value is SessionState.Streaming)
            assertEquals(
                UnlockAttemptState.LockedAfterAttempt,
                (engine.state.value as SessionState.Streaming).unlockAttemptState
            )

            transport.enqueuePayload(Status(StatusKind.SCREEN_LOCKED, 1))
            runCurrent()
            assertEquals(initialKeyCount, transport.sentCommands.count { it is ControlCommand.Key })

            engine.disconnect()
        }

    @Test
    fun `SessionEngine does nothing when Unlock Helper opt-in is disabled`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = TestSchedulerClock(testScheduler)
            val pinStore = InMemoryUnlockPinStore()
            pinStore.savePin(
                deviceId = "dev-1",
                pinDigits = charArrayOf('1', '2', '3', '4'),
                authPolicy = UnlockPinAuthPolicy.RequireUserAuthentication(),
                securityWarningAcknowledged = true
            )
            pinStore.setEnabled("dev-1", false)

            val transportDisabled = FakeStreamTransport()
            val engineDisabled = SessionEngine(
                serverLauncher = FakeServerLauncher(emitPhases = false),
                transport = transportDisabled,
                parentScope = backgroundScope,
                config = SessionConfig(targetId = "dev-1"),
                clock = clock,
                unlockPinStore = pinStore,
                unlockTimings = UnlockTimings(0L, 0L, 0L, 0L, 1)
            )
            engineDisabled.connect()
            runCurrent()
            transportDisabled.enqueuePayload(Status(StatusKind.SCREEN_LOCKED, 1))
            runCurrent()
            assertEquals(
                UnlockAttemptState.Idle,
                (engineDisabled.state.value as SessionState.Streaming).unlockAttemptState
            )
            assertEquals(0, transportDisabled.sentCommands.count { it is ControlCommand.Key })
            engineDisabled.disconnect()
        }

    @Test
    fun `SessionEngine reports CredentialAuthRequired and BlockedUnencrypted safely`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = TestSchedulerClock(testScheduler)
            val pinStore = InMemoryUnlockPinStore()
            pinStore.savePin(
                deviceId = "dev-1",
                pinDigits = charArrayOf('1', '2', '3', '4'),
                authPolicy = UnlockPinAuthPolicy.RequireUserAuthentication(),
                securityWarningAcknowledged = true
            )

            pinStore.simulatedAuthRequired = true
            val (launcherAuth, transportAuth) = encryptedSessionHarness()
            val engineAuth = SessionEngine(
                serverLauncher = launcherAuth,
                transport = transportAuth,
                parentScope = backgroundScope,
                config = SessionConfig(targetId = "dev-1"),
                clock = clock,
                unlockPinStore = pinStore,
                unlockTimings = UnlockTimings(0L, 0L, 0L, 0L, 1)
            )
            engineAuth.connect()
            runCurrent()
            transportAuth.enqueuePayload(Status(StatusKind.SCREEN_LOCKED, 1))
            runCurrent()
            assertEquals(
                UnlockAttemptState.CredentialAuthRequired,
                (engineAuth.state.value as SessionState.Streaming).unlockAttemptState
            )
            assertEquals(0, transportAuth.sentCommands.count { it is ControlCommand.Key })
            engineAuth.disconnect()

            pinStore.simulatedAuthRequired = false
            val transportPlain = FakeStreamTransport(serverCapabilities = 0)
            val enginePlain = SessionEngine(
                serverLauncher = FakeServerLauncher(emitPhases = false),
                transport = transportPlain,
                parentScope = backgroundScope,
                config = SessionConfig(wantedFeatures = 0, targetId = "dev-1"),
                clock = clock,
                unlockPinStore = pinStore,
                unlockTimings = UnlockTimings(0L, 0L, 0L, 0L, 1)
            )
            enginePlain.connect()
            runCurrent()
            transportPlain.enqueuePayload(Status(StatusKind.SCREEN_LOCKED, 1))
            runCurrent()
            assertEquals(
                UnlockAttemptState.BlockedUnencrypted,
                (enginePlain.state.value as SessionState.Streaming).unlockAttemptState
            )
            assertEquals(0, transportPlain.sentCommands.count { it is ControlCommand.Key })
            enginePlain.disconnect()
        }

    @Test
    fun `SCREEN_OFF updates state independently and wake or display power never send POWER key`() =
        runTest(UnconfinedTestDispatcher()) {
            val transport = FakeStreamTransport()
            val engine = SessionEngine(
                serverLauncher = FakeServerLauncher(emitPhases = false),
                transport = transport,
                parentScope = backgroundScope,
                clock = TestSchedulerClock(testScheduler)
            )
            engine.connect()
            runCurrent()

            transport.enqueuePayload(Status(StatusKind.DISPLAY_POWER, 0))
            transport.enqueuePayload(Status(StatusKind.SCREEN_OFF, 1))
            runCurrent()
            var streaming = engine.state.value as SessionState.Streaming
            assertFalse(streaming.isDisplayPowerOn)
            assertTrue(streaming.isScreenOff)

            transport.enqueuePayload(Status(StatusKind.SCREEN_OFF, 0))
            runCurrent()
            streaming = engine.state.value as SessionState.Streaming
            assertFalse(streaming.isDisplayPowerOn)
            assertFalse(streaming.isScreenOff)

            engine.wake()
            engine.setDisplayPower(false)
            engine.setDisplayPower(true)

            val actions = transport.sentCommands.filterIsInstance<ControlCommand.Action>()
                .map { it.action }
            assertEquals(
                listOf(
                    DeviceAction.WAKE,
                    DeviceAction.DISPLAY_POWER_OFF,
                    DeviceAction.DISPLAY_POWER_ON
                ),
                actions
            )
            assertFalse(
                transport.sentCommands.filterIsInstance<ControlCommand.Key>()
                    .any { it.keyCode == KeyCodes.POWER }
            )

            engine.disconnect()
        }

    @Test
    fun `FileUnlockPinStore enforces warning encrypts on disk and detects tampering`() {
        val dir = tempFolder.newFolder("pins").toPath()
        val standardCipher = JvmAesGcmEnvelopeCipher(SessionSecrets.generate())
        val authCipher = JvmAesGcmEnvelopeCipher(SessionSecrets.generate())

        assertTrue(UnlockHelperSecurityWarning.REQUIRES_EXPLICIT_ACKNOWLEDGEMENT)
        assertTrue(
            UnlockHelperSecurityWarning.DEFAULT_TITLE.contains("security", ignoreCase = true)
        )
        assertTrue(UnlockHelperSecurityWarning.DEFAULT_BODY.contains("unlock", ignoreCase = true))

        val store = FileUnlockPinStore(dir, standardCipher, authCipher)
        try {
            store.savePin(
                deviceId = "device-a",
                pinDigits = charArrayOf('0', '4', '8', '9'),
                authPolicy = UnlockPinAuthPolicy.KeystoreOnly,
                securityWarningAcknowledged = false
            )
            fail("Expected IllegalArgumentException when warning is not acknowledged")
        } catch (_: IllegalArgumentException) {
            // Expected safeguard.
        }

        store.savePin(
            deviceId = "device-a",
            pinDigits = charArrayOf('0', '4', '8', '9'),
            authPolicy = UnlockPinAuthPolicy.RequireUserAuthentication(validitySeconds = 30),
            securityWarningAcknowledged = true
        )
        assertTrue(store.hasPin("device-a"))
        assertTrue(store.isEnabled("device-a"))
        assertEquals(
            UnlockPinAuthPolicy.RequireUserAuthentication(validitySeconds = 30),
            store.getAuthPolicy("device-a")
        )

        val files = Files.list(dir).use { stream -> stream.toList() }
        assertEquals(2, files.size)
        for (file in files) {
            val raw = String(Files.readAllBytes(file), Charsets.ISO_8859_1)
            assertFalse(raw.contains("0489"))
        }

        val reloadedStore = FileUnlockPinStore(dir, standardCipher, authCipher)
        val loaded = reloadedStore.loadPin("device-a")
        assertArrayEquals(charArrayOf('0', '4', '8', '9'), loaded)

        assertTrue(reloadedStore.setEnabled("device-a", false))
        assertFalse(reloadedStore.isEnabled("device-a"))
        assertNull(reloadedStore.loadPin("device-a"))
        assertTrue(reloadedStore.setEnabled("device-a", true))
        assertArrayEquals(charArrayOf('0', '4', '8', '9'), reloadedStore.loadPin("device-a"))

        val pinFile = files.first { it.fileName.toString().endsWith(".vlcp") }
        val pinBytes = Files.readAllBytes(pinFile)
        val tampered = pinBytes.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        Files.write(pinFile, tampered)
        try {
            reloadedStore.loadPin("device-a")
            fail("Expected KeyStoreSecurityException on tampered ciphertext")
        } catch (_: KeyStoreSecurityException) {
            // Expected tamper detection.
        }

        assertTrue(reloadedStore.removePin("device-a"))
        assertFalse(reloadedStore.hasPin("device-a"))
    }
}
