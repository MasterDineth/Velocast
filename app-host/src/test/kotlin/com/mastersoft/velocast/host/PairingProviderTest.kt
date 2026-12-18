package com.mastersoft.velocast.host

import com.mastersoft.velocast.host.boot.UserUnlockProbe
import com.mastersoft.velocast.host.pairing.PairingAuditLogger
import com.mastersoft.velocast.host.pairing.PairingCallHandler
import com.mastersoft.velocast.host.pairing.PairingDecision
import com.mastersoft.velocast.host.pairing.PairingHostHooks
import com.mastersoft.velocast.host.pairing.PairingRejectReason
import com.mastersoft.velocast.host.pairing.PairingWindowController
import com.mastersoft.velocast.protocol.EncryptedFileKeyStore
import com.mastersoft.velocast.protocol.JvmAesGcmEnvelopeCipher
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SecretRedactor
import java.nio.file.Files
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingProviderTest {

    @Test
    fun `rejects all calling uids except 2000 shell and 0 root and logs rejection`() {
        val harness = createHarness()
        val secretBytes = ByteArray(ProtocolV2.SECRET_SIZE) { (it + 1).toByte() }
        val secretBase64 = Base64.getEncoder().encodeToString(secretBytes)

        val rejectedUids = listOf(1000, 10145, 99999, -1, 1999, 2001)
        for (uid in rejectedUids) {
            val decision = harness.handler.handleCall(
                method = PairingCallHandler.METHOD_SET_PAIRING,
                secretBase64 = secretBase64,
                callingUid = uid
            )
            assertTrue("Expected rejection for uid=$uid", decision is PairingDecision.Rejected)
            assertEquals(
                PairingRejectReason.UNAUTHORIZED_UID,
                (decision as PairingDecision.Rejected).reason
            )
            assertFalse(harness.keyStore.hasSecret(HostSecretStore.PAIRING_SECRET_ALIAS))
        }
        assertEquals(rejectedUids.size, harness.logger.warnings.size)
        assertTrue(
            harness.logger.warnings.all { entry ->
                entry.reason == PairingRejectReason.UNAUTHORIZED_UID &&
                    !entry.detail.contains(secretBase64)
            }
        )
    }

    @Test
    fun `accepts shell uid 2000 when no secret is stored and stores in keystore-backed store`() {
        val harness = createHarness()
        val secretBytes = ByteArray(ProtocolV2.SECRET_SIZE) { (0xA0 + it).toByte() }
        val secretBase64 = Base64.getEncoder().encodeToString(secretBytes)

        val decision = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = secretBase64,
            callingUid = PairingCallHandler.UID_SHELL
        )

        assertEquals(PairingDecision.Accepted, decision)
        assertArrayEquals(
            secretBytes,
            harness.keyStore.getSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
        )
        assertFalse(harness.window.isOpen())
        assertTrue(harness.logger.infos.none { it.contains(secretBase64) })
    }

    @Test
    fun `accepts root uid 0 when pairing window is open and closes window after store`() {
        val harness = createHarness()
        val firstSecret = ByteArray(ProtocolV2.SECRET_SIZE) { 0x11 }
        val secondSecret = ByteArray(ProtocolV2.SECRET_SIZE) { 0x22 }

        assertEquals(
            PairingDecision.Accepted,
            harness.handler.handleCall(
                method = PairingCallHandler.METHOD_SET_PAIRING,
                secretBase64 = Base64.getEncoder().encodeToString(firstSecret),
                callingUid = PairingCallHandler.UID_SHELL
            )
        )

        // With existing secret and closed window, subsequent calls must be rejected.
        val closedDecision = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = Base64.getEncoder().encodeToString(secondSecret),
            callingUid = PairingCallHandler.UID_ROOT
        )
        assertEquals(
            PairingRejectReason.PAIRING_WINDOW_CLOSED,
            (closedDecision as PairingDecision.Rejected).reason
        )
        assertArrayEquals(
            firstSecret,
            harness.keyStore.getSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
        )

        // Opening the pairing window allows rotation from root (uid 0) and then closes the window.
        harness.window.openWindow(durationMs = 30_000L)
        assertTrue(harness.window.isOpen())
        val openDecision = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = Base64.getEncoder().encodeToString(secondSecret),
            callingUid = PairingCallHandler.UID_ROOT
        )
        assertEquals(PairingDecision.Accepted, openDecision)
        assertFalse(harness.window.isOpen())
        assertArrayEquals(
            secondSecret,
            harness.keyStore.getSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
        )
    }

    @Test
    fun `pairing window expires based on fake monotonic clock`() {
        val harness = createHarness()
        val existingSecret = ByteArray(ProtocolV2.SECRET_SIZE) { 0x33 }
        harness.keyStore.putSecret(HostSecretStore.PAIRING_SECRET_ALIAS, existingSecret)

        harness.window.openWindow(durationMs = 10_000L)
        assertTrue(harness.window.isOpen())
        harness.elapsedMs += 9_999L
        assertTrue(harness.window.isOpen())
        harness.elapsedMs += 1L
        assertFalse(harness.window.isOpen())

        val replacement = ByteArray(ProtocolV2.SECRET_SIZE) { 0x44 }
        val decision = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = Base64.getEncoder().encodeToString(replacement),
            callingUid = PairingCallHandler.UID_SHELL
        )
        assertEquals(
            PairingRejectReason.PAIRING_WINDOW_CLOSED,
            (decision as PairingDecision.Rejected).reason
        )
        assertArrayEquals(
            existingSecret,
            harness.keyStore.getSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
        )
    }

    @Test
    fun `rejects locked user unsupported method malformed base64 and wrong secret length`() {
        val harness = createHarness()
        val validBase64 = Base64.getEncoder().encodeToString(ByteArray(ProtocolV2.SECRET_SIZE))

        harness.unlocked = false
        val lockedDecision = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = validBase64,
            callingUid = PairingCallHandler.UID_SHELL
        )
        assertEquals(
            PairingRejectReason.USER_LOCKED,
            (lockedDecision as PairingDecision.Rejected).reason
        )

        harness.unlocked = true
        val badMethod = harness.handler.handleCall(
            method = "resetPairing",
            secretBase64 = validBase64,
            callingUid = PairingCallHandler.UID_SHELL
        )
        assertEquals(
            PairingRejectReason.UNSUPPORTED_METHOD,
            (badMethod as PairingDecision.Rejected).reason
        )

        val missingSecret = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = "   ",
            callingUid = PairingCallHandler.UID_SHELL
        )
        assertEquals(
            PairingRejectReason.MISSING_SECRET,
            (missingSecret as PairingDecision.Rejected).reason
        )

        val badBase64 = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = "not*valid!base64",
            callingUid = PairingCallHandler.UID_SHELL
        )
        assertEquals(
            PairingRejectReason.INVALID_SECRET_ENCODING,
            (badBase64 as PairingDecision.Rejected).reason
        )

        val shortSecret = Base64.getEncoder().encodeToString(ByteArray(16) { 0x55 })
        val wrongLen = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = shortSecret,
            callingUid = PairingCallHandler.UID_SHELL
        )
        assertEquals(
            PairingRejectReason.INVALID_SECRET_LENGTH,
            (wrongLen as PairingDecision.Rejected).reason
        )
        assertFalse(harness.keyStore.hasSecret(HostSecretStore.PAIRING_SECRET_ALIAS))
    }

    @Test
    fun `persists sanitized viewer name and timestamp and notifies pairing window`() {
        val harness = createHarness()
        val secretBytes = ByteArray(ProtocolV2.SECRET_SIZE) { (0xC0 + it).toByte() }
        val secretBase64 = Base64.getEncoder().encodeToString(secretBytes)
        val rawName = "  Google\tPixel\n8 Pro " + "x".repeat(80)

        val beforeCount = harness.window.pairingCompletedCount.value
        val decision = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = secretBase64,
            callingUid = PairingCallHandler.UID_SHELL,
            viewerName = rawName
        )

        assertEquals(PairingDecision.Accepted, decision)
        assertEquals(beforeCount + 1L, harness.window.pairingCompletedCount.value)
        assertEquals(1, harness.storedEvents.size)
        val (storedName, storedAt) = harness.storedEvents.single()
        assertEquals(555_000L, storedAt)
        assertTrue(storedName != null && storedName.startsWith("Google Pixel 8 Pro "))
        assertTrue(storedName!!.length <= PairingCallHandler.MAX_VIEWER_NAME_LENGTH)
        assertFalse(storedName.contains('\n'))
        assertFalse(storedName.contains('\t'))
        assertTrue(harness.logger.infos.none { it.contains(secretBase64) })
    }

    @Test
    fun `logs rejected unsupported ContentProvider operations with caller uid`() {
        val harness = createHarness()
        val ops = listOf("query", "insert", "update", "delete")
        for (op in ops) {
            harness.handler.logRejectedOperation(op, callingUid = 10123)
        }
        assertEquals(ops.size, harness.logger.warnings.size)
        assertTrue(
            harness.logger.warnings.all {
                it.reason == PairingRejectReason.UNSUPPORTED_METHOD && it.uid == 10123
            }
        )
    }

    @Test
    fun `recordSession logs timestamp for shell and root and rejects other uids`() {
        val harness = createHarness()
        harness.wallClockMs = 910_000L

        val rejectedUids = listOf(1000, 10145, -1, 2001)
        for (uid in rejectedUids) {
            val decision = harness.handler.handleCall(
                method = PairingCallHandler.METHOD_RECORD_SESSION,
                callingUid = uid
            )
            assertEquals(
                PairingRejectReason.UNAUTHORIZED_UID,
                (decision as PairingDecision.Rejected).reason
            )
        }
        assertTrue(harness.recordedSessions.isEmpty())

        harness.unlocked = false
        val lockedDecision = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_RECORD_SESSION,
            callingUid = PairingCallHandler.UID_SHELL
        )
        assertEquals(
            PairingRejectReason.USER_LOCKED,
            (lockedDecision as PairingDecision.Rejected).reason
        )
        assertTrue(harness.recordedSessions.isEmpty())

        harness.unlocked = true
        val shellDecision = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_RECORD_SESSION,
            callingUid = PairingCallHandler.UID_SHELL
        )
        assertEquals(PairingDecision.SessionRecorded(910_000L), shellDecision)

        harness.wallClockMs = 920_000L
        val rootDecision = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_RECORD_SESSION,
            callingUid = PairingCallHandler.UID_ROOT
        )
        assertEquals(PairingDecision.SessionRecorded(920_000L), rootDecision)
        assertEquals(listOf(910_000L, 920_000L), harness.recordedSessions)
    }

    @Test
    fun `checkAccess reflects revocation state clears on fresh setPairing and guards uid`() {
        val harness = createHarness()
        val unauthorized = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_CHECK_ACCESS,
            callingUid = 10200
        )
        assertEquals(
            PairingRejectReason.UNAUTHORIZED_UID,
            (unauthorized as PairingDecision.Rejected).reason
        )

        assertEquals(
            PairingDecision.AccessChecked(allowed = true, reason = null),
            harness.handler.handleCall(
                method = PairingCallHandler.METHOD_CHECK_ACCESS,
                callingUid = PairingCallHandler.UID_SHELL
            )
        )

        harness.revoked = true
        assertEquals(
            PairingDecision.AccessChecked(false, PairingCallHandler.REASON_REVOKED),
            harness.handler.handleCall(
                method = PairingCallHandler.METHOD_CHECK_ACCESS,
                callingUid = PairingCallHandler.UID_ROOT
            )
        )

        // Failed setPairing must NOT clear revoked state.
        val invalidSet = harness.handler.handleCall(
            method = PairingCallHandler.METHOD_SET_PAIRING,
            secretBase64 = "not-valid-base64!",
            callingUid = PairingCallHandler.UID_SHELL
        )
        assertTrue(invalidSet is PairingDecision.Rejected)
        assertTrue(harness.revoked)

        // Fresh valid setPairing clears revoked state so checkAccess returns allowed=true again.
        val secretBytes = ByteArray(ProtocolV2.SECRET_SIZE) { (0x40 + it).toByte() }
        assertEquals(
            PairingDecision.Accepted,
            harness.handler.handleCall(
                method = PairingCallHandler.METHOD_SET_PAIRING,
                secretBase64 = Base64.getEncoder().encodeToString(secretBytes),
                callingUid = PairingCallHandler.UID_SHELL
            )
        )
        assertFalse(harness.revoked)
        assertEquals(
            PairingDecision.AccessChecked(allowed = true, reason = null),
            harness.handler.handleCall(
                method = PairingCallHandler.METHOD_CHECK_ACCESS,
                callingUid = PairingCallHandler.UID_SHELL
            )
        )
    }

    private fun createHarness(): PairingTestHarness {
        val dir = Files.createTempDirectory("velocast-pairing-test")
        val masterKey = ByteArray(ProtocolV2.SECRET_SIZE) { (0x70 + it).toByte() }
        val keyStore = EncryptedFileKeyStore(dir, JvmAesGcmEnvelopeCipher(masterKey))
        val harness = PairingTestHarness(keyStore = keyStore)
        return harness
    }

    private class PairingTestHarness(val keyStore: EncryptedFileKeyStore) {
        var elapsedMs = 1_000L
        var wallClockMs = 555_000L
        var unlocked = true
        var revoked = false
        val logger = RecordingAuditLogger()
        val storedEvents = mutableListOf<Pair<String?, Long>>()
        val recordedSessions = mutableListOf<Long>()
        val window = PairingWindowController { elapsedMs }
        val handler = PairingCallHandler(
            secretStore = keyStore,
            pairingWindow = window,
            userUnlockProbe = object : UserUnlockProbe {
                override fun isUserUnlocked(): Boolean = unlocked
            },
            auditLogger = logger,
            redactor = SecretRedactor(),
            clock = { wallClockMs },
            hooks = PairingHostHooks(
                onPairingStored = { viewerName, pairedAt ->
                    revoked = false
                    storedEvents += viewerName to pairedAt
                },
                onSessionRecorded = { epochMs ->
                    recordedSessions += epochMs
                },
                isAccessRevoked = { revoked }
            )
        )
    }

    private class RecordingAuditLogger : PairingAuditLogger {
        data class Warning(val reason: PairingRejectReason, val uid: Int, val detail: String)

        val infos = mutableListOf<String>()
        val warnings = mutableListOf<Warning>()

        override fun info(message: String) {
            infos += message
        }

        override fun warn(reason: PairingRejectReason, callingUid: Int, detail: String) {
            warnings += Warning(reason, callingUid, detail)
        }
    }
}
