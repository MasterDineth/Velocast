package com.mastersoft.velocast.client

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.mastersoft.velocast.protocol.ClipboardMessage
import com.mastersoft.velocast.protocol.ProtocolV2
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Policy controlling encrypted clipboard sync (`S11B`).
 *
 * Viewer-to-host on paste is enabled by default; host-to-viewer is opt-in (`false` by default).
 */
data class ClipboardSyncPolicy(
    val viewerToHostOnPaste: Boolean = true,
    val hostToViewerEnabled: Boolean = false
)

/** Abstraction over the viewer device's local clipboard for JVM unit testing. */
interface ViewerClipboardBridge {
    fun getText(): String?
    fun setText(text: String): Boolean
}

/** Android [ClipboardManager]-backed [ViewerClipboardBridge]. */
class AndroidViewerClipboardBridge(context: Context) : ViewerClipboardBridge {
    private val clipboardManager: ClipboardManager? =
        context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    override fun getText(): String? {
        val clip = clipboardManager?.primaryClip
        return if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0)?.text?.toString()
        } else {
            null
        }
    }

    override fun setText(text: String): Boolean {
        val manager = clipboardManager ?: return false
        manager.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, text))
        return true
    }

    private companion object {
        const val CLIP_LABEL = "velocast"
    }
}

/**
 * Manages viewer <-> old phone clipboard forwarding over an authenticated, encrypted session.
 *
 * Clipboard contents are never logged or passed to diagnostics.
 */
class ClipboardSyncController(
    private val clipboardBridge: ViewerClipboardBridge,
    private val isEncryptedStreaming: () -> Boolean,
    private val sendClipboard: suspend (ClipboardMessage) -> Unit,
    initialPolicy: ClipboardSyncPolicy = ClipboardSyncPolicy()
) {
    private val mutablePolicy = MutableStateFlow(initialPolicy)
    val policy: StateFlow<ClipboardSyncPolicy> = mutablePolicy.asStateFlow()

    private val lock = Any()
    private var lastSentToHost: String? = null

    fun updatePolicy(newPolicy: ClipboardSyncPolicy) {
        mutablePolicy.value = newPolicy
    }

    /**
     * Reads the viewer clipboard (or uses [overrideText]) and sends `CLIPBOARD(paste = true)` to
     * the old phone when [ClipboardSyncPolicy.viewerToHostOnPaste] and encrypted streaming are
     * active.
     */
    suspend fun pasteFromViewer(overrideText: String? = null): Boolean {
        val currentPolicy = mutablePolicy.value
        val raw = if (currentPolicy.viewerToHostOnPaste && isEncryptedStreaming()) {
            overrideText ?: clipboardBridge.getText()
        } else {
            null
        }
        val clean = raw?.let(::sanitizeForProtocol)
        val sent = if (clean != null) {
            synchronized(lock) { lastSentToHost = clean }
            sendClipboard(ClipboardMessage(paste = true, text = clean))
            true
        } else {
            false
        }
        return sent
    }

    /**
     * Applies clipboard text received from the old phone only when
     * [ClipboardSyncPolicy.hostToViewerEnabled] is opted in, the session is encrypted, and the
     * text is not an echo of what the viewer just sent.
     */
    fun onHostClipboardReceived(message: ClipboardMessage): Boolean {
        val currentPolicy = mutablePolicy.value
        var applied = false
        if (currentPolicy.hostToViewerEnabled && isEncryptedStreaming() &&
            message.text.isNotEmpty()
        ) {
            val isEcho = synchronized(lock) { message.text == lastSentToHost }
            if (!isEcho) {
                applied = clipboardBridge.setText(message.text)
            }
        }
        return applied
    }

    fun resetSessionState() {
        synchronized(lock) {
            lastSentToHost = null
        }
    }

    private fun sanitizeForProtocol(raw: String): String? {
        val noNul = raw.replace("\u0000", "")
        val maxBytes = ProtocolV2.MAX_CLIPBOARD_BYTES - 1
        val trimmed = if (noNul.isEmpty() || noNul.toByteArray(Charsets.UTF_8).size <= maxBytes) {
            noNul
        } else {
            val sb = StringBuilder()
            var bytes = 0
            for (ch in noNul) {
                val charBytes = ch.toString().toByteArray(Charsets.UTF_8).size
                if (bytes + charBytes > maxBytes) break
                sb.append(ch)
                bytes += charBytes
            }
            sb.toString()
        }
        return trimmed.takeIf { it.isNotEmpty() }
    }
}
