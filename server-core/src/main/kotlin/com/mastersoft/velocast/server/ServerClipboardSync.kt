package com.mastersoft.velocast.server

import com.mastersoft.velocast.protocol.ClipboardMessage
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.server.platform.ClipboardBackend
import java.io.Closeable

/**
 * Coordinates bidirectional clipboard forwarding inside [ServerSession] while suppressing echo of
 * text just written by the viewer and never logging clipboard payloads.
 */
internal class ServerClipboardSync {
    private val lock = Any()
    private var lastClientSetClipboard: String? = null
    private var lastSentHostClipboard: String? = null

    fun attachListener(clipboard: ClipboardBackend?, frameSink: SessionFrameSink): Closeable? =
        clipboard?.takeIf { it.isSupported }?.addPrimaryClipChangedListener {
            onHostClipboardPossiblyChanged(clipboard, frameSink)
        }

    fun onClientSetClipboard(text: String) {
        synchronized(lock) {
            lastClientSetClipboard = text
        }
    }

    fun onHostClipboardPossiblyChanged(clipboard: ClipboardBackend?, frameSink: SessionFrameSink) {
        val raw = clipboard?.takeIf { it.isSupported }?.getText()
        val clean = raw?.let(::sanitizeForProtocol)
        if (clean != null) {
            val shouldSend = synchronized(lock) {
                val isNew = clean != lastClientSetClipboard && clean != lastSentHostClipboard
                if (isNew) {
                    lastSentHostClipboard = clean
                }
                isNew
            }
            if (shouldSend) {
                frameSink.enqueuePriority(ClipboardMessage(paste = false, text = clean))
            }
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
