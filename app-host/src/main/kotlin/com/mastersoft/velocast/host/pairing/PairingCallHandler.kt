package com.mastersoft.velocast.host.pairing

import android.util.Log
import com.mastersoft.velocast.host.HostSecretStore
import com.mastersoft.velocast.host.boot.UserUnlockProbe
import com.mastersoft.velocast.protocol.KeyStore
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SecretRedactor
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.Base64

/** Reasons why a [PairingProvider] request was rejected and logged. */
enum class PairingRejectReason {
    UNAUTHORIZED_UID,
    USER_LOCKED,
    UNSUPPORTED_METHOD,
    PAIRING_WINDOW_CLOSED,
    MISSING_SECRET,
    INVALID_SECRET_ENCODING,
    INVALID_SECRET_LENGTH,
    STORAGE_ERROR
}

/** Result of evaluating a [PairingProvider] `call()` request. */
sealed interface PairingDecision {
    data object Accepted : PairingDecision

    data class SessionRecorded(val epochMs: Long) : PairingDecision

    data class AccessChecked(val allowed: Boolean, val reason: String? = null) : PairingDecision

    data class Rejected(val reason: PairingRejectReason, val message: String) : PairingDecision
}

/** Host-side callbacks and state readers wired into [PairingCallHandler]. */
data class PairingHostHooks(
    val onPairingStored: (viewerName: String?, pairedAtEpochMs: Long) -> Unit = { _, _ -> },
    val onSessionRecorded: (epochMs: Long) -> Unit = {},
    val isAccessRevoked: () -> Boolean = { false }
)

/** Audit logger for [PairingCallHandler] that always scrubs secrets before emission. */
interface PairingAuditLogger {
    fun info(message: String)

    fun warn(reason: PairingRejectReason, callingUid: Int, detail: String)
}

/** Android `Log`-backed [PairingAuditLogger] enforcing [SecretRedactor] scrubbing. */
class AndroidPairingAuditLogger(private val redactor: SecretRedactor = SecretRedactor()) :
    PairingAuditLogger {
    override fun info(message: String) {
        Log.i(TAG, redactor.redact(message))
    }

    override fun warn(reason: PairingRejectReason, callingUid: Int, detail: String) {
        Log.w(
            TAG,
            redactor.redact("Rejected pairing call reason=$reason uid=$callingUid: $detail")
        )
    }

    private companion object {
        const val TAG = "PairingProvider"
    }
}

/**
 * Pure-JVM testable decision and persistence handler for [PairingProvider].
 *
 * Supports:
 * - `setPairing`: stores Base64-encoded 32-byte `PAIRING_SECRET` when `callingUid` is `2000`
 *   (shell) or `0` (root), the user is unlocked, and a pairing window is open or no secret is
 *   stored yet.
 * - `recordSession`: logs the viewer session timestamp when `callingUid` is `2000` or `0` and the
 *   user is unlocked.
 * - `checkAccess`: reports whether viewer access is currently allowed or revoked when `callingUid`
 *   is `2000` or `0`.
 */
class PairingCallHandler(
    private val secretStore: KeyStore,
    private val pairingWindow: PairingWindowController,
    private val userUnlockProbe: UserUnlockProbe,
    private val auditLogger: PairingAuditLogger,
    private val redactor: SecretRedactor = SecretRedactor(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val hooks: PairingHostHooks = PairingHostHooks()
) {
    fun handleCall(
        method: String?,
        secretBase64: String? = null,
        callingUid: Int,
        viewerName: String? = null
    ): PairingDecision {
        val uidFailure = validateAuthorizedUid(callingUid)
        return uidFailure ?: when (method) {
            METHOD_SET_PAIRING -> handleSetPairing(secretBase64, viewerName, callingUid)

            METHOD_RECORD_SESSION -> handleRecordSession(callingUid)

            METHOD_CHECK_ACCESS -> handleCheckAccess(callingUid)

            else -> reject(
                PairingRejectReason.UNSUPPORTED_METHOD,
                callingUid,
                "Unsupported pairing method '${redactor.redact(method.orEmpty())}'."
            )
        }
    }

    fun logRejectedOperation(operation: String, callingUid: Int) {
        auditLogger.warn(
            PairingRejectReason.UNSUPPORTED_METHOD,
            callingUid,
            "Unsupported ContentProvider operation '$operation'"
        )
    }

    private fun handleSetPairing(
        secretBase64: String?,
        viewerName: String?,
        callingUid: Int
    ): PairingDecision {
        val failure = validateUserUnlocked(
            callingUid = callingUid,
            lockedDetail = "Cannot store pairing secret before first device unlock."
        ) ?: validateGateAndPresence(secretBase64, callingUid)
        return failure ?: decodeAndPersistSecret(
            secretBase64 = secretBase64.orEmpty(),
            viewerName = sanitizeViewerName(viewerName),
            callingUid = callingUid
        )
    }

    private fun handleRecordSession(callingUid: Int): PairingDecision {
        val lockFailure = validateUserUnlocked(
            callingUid = callingUid,
            lockedDetail = "Cannot record viewer session before first device unlock."
        )
        return if (lockFailure != null) {
            lockFailure
        } else {
            val nowMs = clock()
            hooks.onSessionRecorded(nowMs)
            auditLogger.info("Recorded viewer session timestamp from uid=$callingUid")
            PairingDecision.SessionRecorded(nowMs)
        }
    }

    private fun handleCheckAccess(callingUid: Int): PairingDecision {
        val revoked = hooks.isAccessRevoked()
        val decision = if (revoked) {
            PairingDecision.AccessChecked(allowed = false, reason = REASON_REVOKED)
        } else {
            PairingDecision.AccessChecked(allowed = true, reason = null)
        }
        auditLogger.info("Evaluated checkAccess for uid=$callingUid allowed=${decision.allowed}")
        return decision
    }

    private fun validateAuthorizedUid(callingUid: Int): PairingDecision.Rejected? =
        if (callingUid != UID_SHELL && callingUid != UID_ROOT) {
            reject(
                PairingRejectReason.UNAUTHORIZED_UID,
                callingUid,
                "Pairing provider accepts only shell (uid 2000) or root (uid 0); " +
                    "rejected uid=$callingUid."
            )
        } else {
            null
        }

    private fun validateUserUnlocked(
        callingUid: Int,
        lockedDetail: String
    ): PairingDecision.Rejected? = if (!userUnlockProbe.isUserUnlocked()) {
        reject(PairingRejectReason.USER_LOCKED, callingUid, lockedDetail)
    } else {
        null
    }

    private fun validateGateAndPresence(
        secretBase64: String?,
        callingUid: Int
    ): PairingDecision.Rejected? {
        var storageFailure: PairingDecision.Rejected? = null
        val hasStoredSecret = try {
            secretStore.hasSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
        } catch (e: GeneralSecurityException) {
            storageFailure = reject(
                PairingRejectReason.STORAGE_ERROR,
                callingUid,
                "Failed checking existing Keystore secret: ${redactor.redact(e)}"
            )
            false
        } catch (e: IOException) {
            storageFailure = reject(
                PairingRejectReason.STORAGE_ERROR,
                callingUid,
                "I/O failure checking existing Keystore secret: ${redactor.redact(e)}"
            )
            false
        }

        val windowOpen = pairingWindow.isOpen()
        return storageFailure ?: when {
            !windowOpen && hasStoredSecret -> reject(
                PairingRejectReason.PAIRING_WINDOW_CLOSED,
                callingUid,
                "Pairing window is closed and a pairing secret is already stored."
            )

            secretBase64.isNullOrBlank() -> reject(
                PairingRejectReason.MISSING_SECRET,
                callingUid,
                "Missing '$EXTRA_SECRET' extra."
            )

            else -> null
        }
    }

    private fun decodeAndPersistSecret(
        secretBase64: String,
        viewerName: String?,
        callingUid: Int
    ): PairingDecision {
        val decoded = try {
            Base64.getDecoder().decode(secretBase64.trim())
        } catch (_: IllegalArgumentException) {
            return reject(
                PairingRejectReason.INVALID_SECRET_ENCODING,
                callingUid,
                "Pairing secret must be valid Base64."
            )
        }

        return try {
            if (decoded.size != ProtocolV2.SECRET_SIZE) {
                reject(
                    PairingRejectReason.INVALID_SECRET_LENGTH,
                    callingUid,
                    "Pairing secret must decode to ${ProtocolV2.SECRET_SIZE} bytes, " +
                        "got ${decoded.size}."
                )
            } else {
                redactor.registerSecret(decoded)
                secretStore.putSecret(HostSecretStore.PAIRING_SECRET_ALIAS, decoded)
                hooks.onPairingStored(viewerName, clock())
                pairingWindow.markPairingCompleted()
                auditLogger.info("Accepted and stored pairing secret from uid=$callingUid")
                PairingDecision.Accepted
            }
        } catch (e: GeneralSecurityException) {
            reject(
                PairingRejectReason.STORAGE_ERROR,
                callingUid,
                "Keystore failure storing pairing secret: ${redactor.redact(e)}"
            )
        } catch (e: IOException) {
            reject(
                PairingRejectReason.STORAGE_ERROR,
                callingUid,
                "I/O failure storing pairing secret: ${redactor.redact(e)}"
            )
        } finally {
            decoded.fill(0)
        }
    }

    private fun reject(
        reason: PairingRejectReason,
        callingUid: Int,
        detail: String
    ): PairingDecision.Rejected {
        auditLogger.warn(reason, callingUid, detail)
        return PairingDecision.Rejected(reason = reason, message = detail)
    }

    companion object {
        const val AUTHORITY = "com.mastersoft.velocast.host.pairing"
        const val METHOD_SET_PAIRING = "setPairing"
        const val METHOD_RECORD_SESSION = "recordSession"
        const val METHOD_CHECK_ACCESS = "checkAccess"
        const val EXTRA_SECRET = "secret"
        const val EXTRA_VIEWER_NAME = "viewer_name"
        const val MAX_VIEWER_NAME_LENGTH = 64
        const val KEY_OK = "ok"
        const val KEY_STATUS = "status"
        const val KEY_ALLOWED = "allowed"
        const val KEY_REASON = "reason"
        const val KEY_RECORDED_AT_MS = "recorded_at_ms"
        const val STATUS_STORED = "stored"
        const val STATUS_RECORDED = "recorded"
        const val REASON_REVOKED = "REVOKED"
        const val UID_ROOT = 0
        const val UID_SHELL = 2000

        private val CONTROL_AND_WHITESPACE_REGEX = Regex("[\\p{Cntrl}\\s]+")

        fun sanitizeViewerName(raw: String?): String? = raw
            ?.replace(CONTROL_AND_WHITESPACE_REGEX, " ")
            ?.trim()
            ?.take(MAX_VIEWER_NAME_LENGTH)
            ?.trimEnd()
            ?.takeIf { it.isNotEmpty() }
    }
}
