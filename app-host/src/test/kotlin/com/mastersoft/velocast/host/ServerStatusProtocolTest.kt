package com.mastersoft.velocast.host

import com.mastersoft.velocast.host.status.CompositeServerStatusClient
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.LocalSocketExchangeResult
import com.mastersoft.velocast.host.status.LocalSocketExchanger
import com.mastersoft.velocast.host.status.LocalSocketServerStatusClient
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.host.status.ServerStatusProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `local socket client falls back to active alias when port socket returns Stopped`() =
        runTest {
            val queries = mutableListOf<Pair<String, String>>()
            val client = LocalSocketServerStatusClient(
                ioDispatcher = Dispatchers.Unconfined,
                exchanger = LocalSocketExchanger { socketName, command, _ ->
                    queries += socketName to command
                    when (socketName) {
                        "velocast_server_status_27183" -> LocalSocketExchangeResult.Unavailable

                        ServerStatusProtocol.ACTIVE_SOCKET_NAME -> LocalSocketExchangeResult.Reply(
                            "RUNNING port=41999 method=adb_wifi active=1 pid=3456"
                        )

                        else -> LocalSocketExchangeResult.Unavailable
                    }
                }
            )

            val state = client.queryStatus(27183)
            assertEquals(
                ServerProcessState.Running(
                    port = 41999,
                    method = HostLaunchMethod.ADB_WIFI,
                    activeSession = true,
                    pid = 3456
                ),
                state
            )
            assertEquals(
                listOf(
                    "velocast_server_status_27183" to ServerStatusProtocol.QUERY_LINE,
                    ServerStatusProtocol.ACTIVE_SOCKET_NAME to ServerStatusProtocol.QUERY_LINE
                ),
                queries
            )
        }

    @Test
    fun `local socket requestStop sends STOP to port and active sockets and parses STOPPING`() =
        runTest {
            val stopCalls = mutableListOf<Pair<String, String>>()
            val activeStoppingClient = LocalSocketServerStatusClient(
                ioDispatcher = Dispatchers.Unconfined,
                exchanger = LocalSocketExchanger { socketName, command, _ ->
                    stopCalls += socketName to command
                    if (socketName == ServerStatusProtocol.ACTIVE_SOCKET_NAME) {
                        LocalSocketExchangeResult.Reply("STOPPING")
                    } else {
                        LocalSocketExchangeResult.Unavailable
                    }
                }
            )

            assertTrue(activeStoppingClient.requestStop(27183))
            assertEquals(
                listOf(
                    "velocast_server_status_27183" to ServerStatusProtocol.STOP_LINE,
                    ServerStatusProtocol.ACTIVE_SOCKET_NAME to ServerStatusProtocol.STOP_LINE
                ),
                stopCalls
            )

            val rejectedClient = LocalSocketServerStatusClient(
                ioDispatcher = Dispatchers.Unconfined,
                exchanger = LocalSocketExchanger { _, _, _ ->
                    LocalSocketExchangeResult.Reply("REJECTED")
                }
            )
            assertFalse(rejectedClient.requestStop(27183))

            val primary = FakeServerStatusClient(stopResult = false)
            val fallback = FakeServerStatusClient(stopResult = true)
            val composite = CompositeServerStatusClient(primary, fallback)
            assertTrue(composite.requestStop(27183))
            assertEquals(listOf(27183), primary.stopRequestedPorts)
            assertEquals(listOf(27183), fallback.stopRequestedPorts)
        }
}
