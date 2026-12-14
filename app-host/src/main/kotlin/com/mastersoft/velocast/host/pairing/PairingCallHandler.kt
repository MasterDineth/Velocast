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

    data class Rejected(val reason: PairingRejectReason, val message: String) : PairingDecision
}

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
 * Accepts `setPairing` with Base64-encoded 32-byte `PAIRING_SECRET` only when:
 * 1. `callingUid` is `2000` (ADB shell) or `0` (root), AND
 * 2. the user is unlocked (so `AndroidKeyStore` and `noBackupFilesDir` are accessible), AND
 * 3. a pairing window is open OR no `PAIRING_SECRET` is stored yet.
 */
class PairingCallHandler(
    private val secretStore: KeyStore,
    private val pairingWindow: PairingWindowController,
    private val userUnlockProbe: UserUnlockProbe,
    private val auditLogger: PairingAuditLogger,
    private val redactor: SecretRedactor = SecretRedactor(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val onPairingStored: (viewerName: String?, pairedAtEpochMs: Long) -> Unit = { _, _ -> }
) {
    fun handleCall(
        method: String?,
        secretBase64: String?,
        callingUid: Int,
        viewerName: String? = null
    ): PairingDecision {
        val failure = validateCallerAndMethod(method, callingUid)
            ?: validateGateAndPresence(secretBase64, callingUid)
        return failure ?: decodeAndPersistSecret(
            secretBase64 = secretBase64.orEmpty(),
            viewerName = sanitizeViewerName(viewerName),
            callingUid = callingUid
        )
    }

    fun logRejectedOperation(operation: String, callingUid: Int) {
        auditLogger.warn(
            PairingRejectReason.UNSUPPORTED_METHOD,
            callingUid,
            "Unsupported ContentProvider operation '$operation'"
        )
    }

    private fun validateCallerAndMethod(
        method: String?,
        callingUid: Int
    ): PairingDecision.Rejected? = when {
        callingUid != UID_SHELL && callingUid != UID_ROOT -> reject(
            PairingRejectReason.UNAUTHORIZED_UID,
            callingUid,
            "Pairing secret is accepted only from shell (uid 2000) or root (uid 0); " +
                "rejected uid=$callingUid."
        )

        !userUnlockProbe.isUserUnlocked() -> reject(
            PairingRejectReason.USER_LOCKED,
            callingUid,
            "Cannot store pairing secret before first device unlock."
        )

        method != METHOD_SET_PAIRING -> reject(
            PairingRejectReason.UNSUPPORTED_METHOD,
            callingUid,
            "Unsupported pairing method '${redactor.redact(method.orEmpty())}'."
        )

        else -> null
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
                onPairingStored(viewerName, clock())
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
        const val EXTRA_SECRET = "secret"
        const val EXTRA_VIEWER_NAME = "viewer_name"
        const val MAX_VIEWER_NAME_LENGTH = 64
        const val KEY_OK = "ok"
        const val KEY_STATUS = "status"
        const val STATUS_STORED = "stored"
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
