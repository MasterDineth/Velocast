package com.mastersoft.velocast.host.pairing

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.mastersoft.velocast.host.status.HostAppServices

/**
 * Provisioning endpoint for receiving the 256-bit `PAIRING_SECRET` over ADB:
 * `content call --uri content://com.mastersoft.velocast.host.pairing --method setPairing --extra secret:s:<base64>`.
 *
 * Accepts calls only when `Binder.getCallingUid()` is `2000` (shell) or `0` (root) AND either a
 * pairing window is open or no secret is currently stored. Rejects and logs everything else.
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
