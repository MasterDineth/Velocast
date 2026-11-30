package com.mastersoft.velocast.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerStatusLineFormatterTest {

    @Test
    fun `socketNameForPort validates range and builds expected abstract socket name`() {
        assertEquals(
            "velocast_server_status_27183",
            ServerStatusLineFormatter.socketNameForPort(27183)
        )
        assertThrows(IllegalArgumentException::class.java) {
            ServerStatusLineFormatter.socketNameForPort(0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ServerStatusLineFormatter.socketNameForPort(65_536)
        }
    }

    @Test
    fun `formatStatusLine emits STOPPED when not running or port invalid`() {
        assertEquals(
            "STOPPED",
            ServerStatusLineFormatter.formatStatusLine(
                running = false,
                port = 27183,
                method = "root",
                activeSession = false,
                pid = 1234
            )
        )
        assertEquals(
            "STOPPED",
            ServerStatusLineFormatter.formatStatusLine(
                running = true,
                port = null,
                method = "root",
                activeSession = false,
                pid = 1234
            )
        )
    }

    @Test
    fun `formatStatusLine emits RUNNING fields matching ServerStatusProtocol`() {
        assertEquals(
            "RUNNING port=27183 method=root active=1 pid=4321",
            ServerStatusLineFormatter.formatStatusLine(
                running = true,
                port = 27183,
                method = ServerStatusLineFormatter.METHOD_ROOT,
                activeSession = true,
                pid = 4321
            )
        )
        assertEquals(
            "RUNNING port=27184 method=adb_wifi active=0",
            ServerStatusLineFormatter.formatStatusLine(
                running = true,
                port = 27184,
                method = "",
                activeSession = false,
                pid = null
            )
        )
    }
}
