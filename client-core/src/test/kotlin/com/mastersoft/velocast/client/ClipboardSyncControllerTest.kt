package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.ClipboardMessage
import com.mastersoft.velocast.protocol.TextInput
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeViewerClipboardBridge(initial: String? = null) : ViewerClipboardBridge {
    var currentText: String? = initial
    val setHistory = mutableListOf<String>()

    override fun getText(): String? = currentText

    override fun setText(text: String): Boolean {
        this.currentText = text
        setHistory += text
        return true
    }
}

class ClipboardSyncControllerTest {

    @Test
    fun `viewer to host paste is enabled by default and requires encrypted streaming`() = runTest {
        val bridge = FakeViewerClipboardBridge("secret-viewer-clip")
        val sent = mutableListOf<ClipboardMessage>()
        var encrypted = false
        val controller = ClipboardSyncController(
            clipboardBridge = bridge,
            isEncryptedStreaming = { encrypted },
            sendClipboard = { sent += it }
        )

        assertTrue(controller.policy.value.viewerToHostOnPaste)
        assertFalse(controller.policy.value.hostToViewerEnabled)

        // Blocked before encrypted streaming is active.
        assertFalse(controller.pasteFromViewer())
        assertTrue(sent.isEmpty())

        // Allowed once encrypted streaming is active.
        encrypted = true
        assertTrue(controller.pasteFromViewer())
        assertEquals(listOf(ClipboardMessage(paste = true, text = "secret-viewer-clip")), sent)
    }

    @Test
    fun `host to viewer sync is opt-in and suppresses echo of viewer-sent clipboard`() = runTest {
        val bridge = FakeViewerClipboardBridge("from-viewer")
        val sent = mutableListOf<ClipboardMessage>()
        val controller = ClipboardSyncController(
            clipboardBridge = bridge,
            isEncryptedStreaming = { true },
            sendClipboard = { sent += it }
        )

        // Default policy ignores host -> viewer clipboard updates.
        assertFalse(
            controller.onHostClipboardReceived(ClipboardMessage(paste = false, text = "from-host"))
        )
        assertEquals("from-viewer", bridge.currentText)

        // Opt in to host -> viewer.
        controller.updatePolicy(
            ClipboardSyncPolicy(viewerToHostOnPaste = true, hostToViewerEnabled = true)
        )
        assertTrue(controller.pasteFromViewer())

        // Echo of what the viewer just sent is suppressed.
        assertFalse(
            controller.onHostClipboardReceived(
                ClipboardMessage(paste = false, text = "from-viewer")
            )
        )
        assertTrue(bridge.setHistory.isEmpty())

        // New host clipboard text updates the viewer clipboard.
        assertTrue(
            controller.onHostClipboardReceived(
                ClipboardMessage(paste = false, text = "from-host-2")
            )
        )
        assertEquals("from-host-2", bridge.currentText)
        assertEquals(listOf("from-host-2"), bridge.setHistory)
    }

    @Test
    fun `control commands redact text and clipboard payloads in toString`() {
        val textCmd = ControlCommand.Text(TextInput("super-secret-password"))
        val clipCmd = ControlCommand.Clipboard(
            ClipboardMessage(paste = true, text = "confidential-clipboard")
        )
        assertFalse(textCmd.toString().contains("super-secret-password"))
        assertFalse(clipCmd.toString().contains("confidential-clipboard"))
        assertTrue(textCmd.toString().contains("length=21"))
        assertTrue(clipCmd.toString().contains("paste=true"))
        assertNull(FakeViewerClipboardBridge().getText())
    }
}
