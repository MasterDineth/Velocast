package com.mastersoft.velocast.server

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalStatusSocketServerTest {

    @Test
    fun `binds port and active alias sockets and answers STATUS on both`() {
        val fakeBinder = FakeStatusSocketBinder()
        val logger = Logger(minLevel = LogLevel.DEBUG)
        val server = LocalStatusSocketServer(
            port = 41234,
            method = ServerStatusLineFormatter.METHOD_ADB_WIFI,
            statusProvider = StatusSnapshotProvider(
                isRunning = { true },
                hasActiveSession = { true },
                pid = { 5555 }
            ),
            logger = logger,
            hostUidProvider = { 10321 },
            socketBinder = fakeBinder
        )

        server.start()
        try {
            assertEquals(
                setOf("velocast_server_status_41234", "velocast_server_status_active"),
                fakeBinder.endpoints.keys
            )

            val portReply = fakeBinder.sendCommand(
                socketName = "velocast_server_status_41234",
                command = "STATUS\n",
                peerUid = 10321
            )
            val activeReply = fakeBinder.sendCommand(
                socketName = "velocast_server_status_active",
                command = "STATUS\n",
                peerUid = 10321
            )
            assertEquals("RUNNING port=41234 method=adb_wifi active=1 pid=5555", portReply)
            assertEquals("RUNNING port=41234 method=adb_wifi active=1 pid=5555", activeReply)
        } finally {
            server.close()
        }
    }

    @Test
    fun `active alias bind failure is best-effort and does not break port socket`() {
        val fakeBinder = FakeStatusSocketBinder(
            failOnSocketNames = setOf(ServerStatusLineFormatter.ACTIVE_SOCKET_NAME)
        )
        val server = LocalStatusSocketServer(
            port = 27183,
            method = ServerStatusLineFormatter.METHOD_ROOT,
            statusProvider = StatusSnapshotProvider(
                isRunning = { true },
                hasActiveSession = { false },
                pid = { 777 }
            ),
            logger = Logger(minLevel = LogLevel.DEBUG),
            hostUidProvider = { 10321 },
            socketBinder = fakeBinder
        )

        server.start()
        try {
            assertEquals(setOf("velocast_server_status_27183"), fakeBinder.endpoints.keys)
            val reply = fakeBinder.sendCommand(
                socketName = "velocast_server_status_27183",
                command = "STATUS\n",
                peerUid = 0
            )
            assertEquals("RUNNING port=27183 method=root active=0 pid=777", reply)
        } finally {
            server.close()
        }
    }

    @Test
    fun `STOP triggers shutdown callback for root shell and host uids only`() {
        val fakeBinder = FakeStatusSocketBinder()
        val stopCount = AtomicInteger(0)
        val stopLatch = CountDownLatch(3)
        val server = LocalStatusSocketServer(
            port = 41235,
            method = ServerStatusLineFormatter.METHOD_ADB_WIFI,
            statusProvider = StatusSnapshotProvider({ true }, { true }, { 8888 }),
            logger = Logger(minLevel = LogLevel.DEBUG),
            onStopRequested = {
                stopCount.incrementAndGet()
                stopLatch.countDown()
            },
            hostUidProvider = { 10444 },
            socketBinder = fakeBinder
        )

        server.start()
        try {
            val active = ServerStatusLineFormatter.ACTIVE_SOCKET_NAME
            assertEquals(
                ServerStatusLineFormatter.REJECTED_LINE,
                fakeBinder.sendCommand(active, "STOP\n", peerUid = 10999)
            )
            assertEquals(
                ServerStatusLineFormatter.REJECTED_LINE,
                fakeBinder.sendCommand(active, "STOP\n", peerUid = null)
            )
            assertEquals(0, stopCount.get())

            assertEquals(
                ServerStatusLineFormatter.STOPPING_LINE,
                fakeBinder.sendCommand("velocast_server_status_41235", "STOP\n", peerUid = 0)
            )
            assertEquals(
                ServerStatusLineFormatter.STOPPING_LINE,
                fakeBinder.sendCommand("velocast_server_status_41235", "STOP\n", peerUid = 2000)
            )
            assertEquals(
                ServerStatusLineFormatter.STOPPING_LINE,
                fakeBinder.sendCommand(active, "STOP\n", peerUid = 10444)
            )
            assertTrue(
                "Expected all three authorized STOP commands to invoke callback",
                stopLatch.await(2, TimeUnit.SECONDS)
            )
            assertEquals(3, stopCount.get())
        } finally {
            server.close()
        }
    }

    private class FakeStatusSocketBinder(private val failOnSocketNames: Set<String> = emptySet()) :
        LocalStatusSocketBinder {
        val endpoints = ConcurrentHashMap<String, FakeServerEndpoint>()

        override fun bind(socketName: String): LocalStatusServerEndpoint {
            if (socketName in failOnSocketNames) {
                throw IOException("Address already in use: @$socketName")
            }
            val endpoint = FakeServerEndpoint()
            endpoints[socketName] = endpoint
            return endpoint
        }

        fun sendCommand(socketName: String, command: String, peerUid: Int?): String {
            val endpoint = checkNotNull(endpoints[socketName]) { "Socket not bound: $socketName" }
            val conn = FakeClientConnection(command, peerUid)
            endpoint.enqueue(conn)
            assertTrue(
                "Timed out waiting for status server response on @$socketName",
                conn.closedLatch.await(2, TimeUnit.SECONDS)
            )
            return conn.replyText().trim()
        }
    }

    private class FakeServerEndpoint : LocalStatusServerEndpoint {
        private val closed = AtomicBoolean(false)
        private val queue = LinkedBlockingQueue<FakeClientConnection>()

        fun enqueue(conn: FakeClientConnection) {
            queue.put(conn)
        }

        override fun accept(): LocalStatusClientConnection {
            while (!closed.get()) {
                val next = try {
                    queue.poll(50, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    throw IOException("Interrupted")
                }
                if (next != null) return next
            }
            throw IOException("Closed")
        }

        override fun close() {
            closed.set(true)
        }
    }

    private class FakeClientConnection(command: String, private val uid: Int?) :
        LocalStatusClientConnection {
        override var soTimeout: Int = 0
        override val inputStream: InputStream =
            ByteArrayInputStream(command.toByteArray(StandardCharsets.UTF_8))
        private val replyBuffer = ByteArrayOutputStream()
        override val outputStream: OutputStream = replyBuffer
        val closedLatch = CountDownLatch(1)

        override fun peerUid(): Int? = uid

        fun replyText(): String = replyBuffer.toString(StandardCharsets.UTF_8.name())

        override fun close() {
            closedLatch.countDown()
        }
    }
}
