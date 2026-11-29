package com.mastersoft.velocast.host

import com.mastersoft.velocast.host.status.CompositeServerStatusClient
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.host.status.ServerStatusProtocol
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerStatusProtocolTest {

    @Test
    fun `parseStatusLine parses RUNNING STOPPED and malformed lines`() {
        assertEquals(
            ServerProcessState.Stopped,
            ServerStatusProtocol.parseStatusLine(null, 27183)
        )
        assertEquals(
            ServerProcessState.Stopped,
            ServerStatusProtocol.parseStatusLine("  STOPPED  ", 27183)
        )

        val running = ServerStatusProtocol.parseStatusLine(
            "RUNNING port=27190 method=shizuku active=1 pid=9012",
            fallbackPort = 27183
        )
        assertEquals(
            ServerProcessState.Running(
                port = 27190,
                method = HostLaunchMethod.SHIZUKU,
                activeSession = true,
                pid = 9012
            ),
            running
        )

        val fallbackPortRunning = ServerStatusProtocol.parseStatusLine(
            "RUNNING method=root active=0",
            fallbackPort = 27183
        )
        assertEquals(
            ServerProcessState.Running(
                port = 27183,
                method = HostLaunchMethod.ROOT,
                activeSession = false,
                pid = null
            ),
            fallbackPortRunning
        )

        val unknown = ServerStatusProtocol.parseStatusLine("GARBAGE_TOKEN", 27183)
        assertTrue(unknown is ServerProcessState.Unknown)
    }

    @Test
    fun `composite client prefers running primary and falls back to secondary`() = runTest {
        val primaryRunning = ServerProcessState.Running(
            port = 27183,
            method = HostLaunchMethod.SHIZUKU,
            activeSession = false
        )
        val fallbackRunning = ServerProcessState.Running(
            port = 27183,
            method = HostLaunchMethod.ROOT,
            activeSession = true
        )

        val compositePrimaryWins = CompositeServerStatusClient(
            primary = FakeServerStatusClient(primaryRunning),
            fallback = FakeServerStatusClient(fallbackRunning)
        )
        assertEquals(primaryRunning, compositePrimaryWins.queryStatus(27183))

        val compositeFallbackWins = CompositeServerStatusClient(
            primary = FakeServerStatusClient(ServerProcessState.Stopped),
            fallback = FakeServerStatusClient(fallbackRunning)
        )
        assertEquals(fallbackRunning, compositeFallbackWins.queryStatus(27183))
    }
}
