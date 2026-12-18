package com.mastersoft.velocast.host.pairing

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.mastersoft.velocast.host.status.HostAppServices

/**
 * Provisioning and access-control endpoint invoked over ADB shell / root:
 * - `setPairing`: stores the 256-bit `PAIRING_SECRET` (shell/root + unlocked + gate)
 * - `recordSession`: records the latest viewer session timestamp (shell/root + unlocked)
 * - `checkAccess`: checks whether viewer access has been revoked on the host (shell/root)
 */
class PairingProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = checkNotNull(context) { "PairingProvider context unavailable" }
        val callingUid = Binder.getCallingUid()
        val handler = HostAppServices.pairingCallHandler(ctx)
        val secretBase64 = extras?.getString(PairingCallHandler.EXTRA_SECRET)
        val viewerName = extras?.getString(PairingCallHandler.EXTRA_VIEWER_NAME)

        return when (
            val decision = handler.handleCall(
                method = method,
                secretBase64 = secretBase64,
                callingUid = callingUid,
                viewerName = viewerName
            )
        ) {
            PairingDecision.Accepted -> Bundle().apply {
                putBoolean(PairingCallHandler.KEY_OK, true)
                putString(PairingCallHandler.KEY_STATUS, PairingCallHandler.STATUS_STORED)
            }

            is PairingDecision.SessionRecorded -> Bundle().apply {
                putBoolean(PairingCallHandler.KEY_OK, true)
                putString(PairingCallHandler.KEY_STATUS, PairingCallHandler.STATUS_RECORDED)
                putLong(PairingCallHandler.KEY_RECORDED_AT_MS, decision.epochMs)
            }

            is PairingDecision.AccessChecked -> Bundle().apply {
                putBoolean(PairingCallHandler.KEY_OK, true)
                putBoolean(PairingCallHandler.KEY_ALLOWED, decision.allowed)
                if (decision.reason != null) {
                    putString(PairingCallHandler.KEY_REASON, decision.reason)
                }
            }

            is PairingDecision.Rejected -> when (decision.reason) {
                PairingRejectReason.MISSING_SECRET,
                PairingRejectReason.INVALID_SECRET_ENCODING,
                PairingRejectReason.INVALID_SECRET_LENGTH ->
                    throw IllegalArgumentException(decision.message)

                else -> throw SecurityException(decision.message)
            }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = rejectUnsupported("query")

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = rejectUnsupported("insert")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        rejectUnsupported("delete")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = rejectUnsupported("update")

    private fun rejectUnsupported(operation: String): Nothing {
        context?.let { ctx ->
            HostAppServices.pairingCallHandler(ctx).logRejectedOperation(
                operation = operation,
                callingUid = Binder.getCallingUid()
            )
        }
        throw SecurityException("PairingProvider supports setPairing call() only")
    }
}
