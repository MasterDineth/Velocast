package com.mastersoft.velocast.integration

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Controllable loopback TCP proxy (`127.0.0.1:<localPort> -> 127.0.0.1:<targetPort>`) that can
 * inject stalls, link drops, delay, jitter, bandwidth caps, and wire-record faults.
 */
class FaultInjectingTcpProxy(
    private val targetHost: String = "127.0.0.1",
    private val targetPort: Int,
    private val clientToServerForwarder: ProxyStreamForwarder = FaultyStreamForwarder(),
    private val serverToClientForwarder: ProxyStreamForwarder = FaultyStreamForwarder()
) : Closeable {
    private val serverSocket = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), ACCEPT_BACKLOG)
    }
    private val faultConfig = AtomicReference(ProxyFaultConfig())
    private val closed = AtomicBoolean(false)
    private val activePairs = Collections.synchronizedSet(HashSet<SocketPair>())

    private val acceptedCounter = AtomicInteger(0)
    private val c2sBytesCounter = AtomicLong(0L)
    private val s2cBytesCounter = AtomicLong(0L)

    private val acceptThread = Thread({ runAcceptLoop() }, "velocast-test-proxy-accept").apply {
        isDaemon = true
        start()
    }

    val listenPort: Int
        get() = serverSocket.localPort

    val connectionsAccepted: Int
        get() = acceptedCounter.get()

    val bytesClientToServer: Long
        get() = c2sBytesCounter.get()

    val bytesServerToClient: Long
        get() = s2cBytesCounter.get()

    fun updateConfig(transform: (ProxyFaultConfig) -> ProxyFaultConfig) {
        while (true) {
            val prev = faultConfig.get()
            val next = transform(prev)
            if (faultConfig.compareAndSet(prev, next)) break
        }
    }

    fun stallServerToClient(durationMs: Long) {
        val until = System.currentTimeMillis() + durationMs
        updateConfig { it.copy(stallServerToClientUntilMs = until) }
    }

    fun setLinkDown(down: Boolean) {
        updateConfig { it.copy(linkDown = down) }
        if (down) {
            closeActivePairs()
        }
    }

    fun clearFaults() {
        faultConfig.set(ProxyFaultConfig())
    }

    private fun runAcceptLoop() {
        while (!closed.get() && !serverSocket.isClosed) {
            val client = try {
                serverSocket.accept()
            } catch (_: IOException) {
                break
            }
            acceptedCounter.incrementAndGet()
            if (closed.get() || faultConfig.get().linkDown) {
                closeQuietly(client)
            } else {
                connectAndBridge(client)
            }
        }
    }

    private fun connectAndBridge(client: Socket) {
        val upstream = try {
            Socket().apply {
                tcpNoDelay = true
                connect(InetSocketAddress(targetHost, targetPort), CONNECT_TIMEOUT_MS)
            }
        } catch (_: IOException) {
            closeQuietly(client)
            return
        }
        client.tcpNoDelay = true
        val pair = SocketPair(client, upstream)
        activePairs.add(pair)
        startPump("c2s", client, upstream, isServerToClient = false, pair = pair)
        startPump("s2c", upstream, client, isServerToClient = true, pair = pair)
    }

    private fun startPump(
        label: String,
        source: Socket,
        dest: Socket,
        isServerToClient: Boolean,
        pair: SocketPair
    ) {
        val forwarder = if (isServerToClient) serverToClientForwarder else clientToServerForwarder
        Thread({
            try {
                forwarder.forward(
                    source = source.getInputStream(),
                    dest = dest.getOutputStream(),
                    configRef = faultConfig,
                    isServerToClient = isServerToClient,
                    onBytes = { count ->
                        if (isServerToClient) {
                            s2cBytesCounter.addAndGet(count.toLong())
                        } else {
                            c2sBytesCounter.addAndGet(count.toLong())
                        }
                    },
                    onClosePair = { closePair(pair) }
                )
            } catch (_: IOException) {
                // Expected on socket shutdown or link-down fault injection.
            } finally {
                closePair(pair)
            }
        }, "velocast-proxy-$label-${acceptedCounter.get()}").apply {
            isDaemon = true
            start()
        }
    }

    private fun closeActivePairs() {
        val snapshot = synchronized(activePairs) { activePairs.toList() }
        for (pair in snapshot) {
            closePair(pair)
        }
    }

    private fun closePair(pair: SocketPair) {
        activePairs.remove(pair)
        closeQuietly(pair.client)
        closeQuietly(pair.upstream)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        closeQuietly(serverSocket)
        closeActivePairs()
        acceptThread.interrupt()
    }

    private fun closeQuietly(closeable: Closeable) {
        try {
            closeable.close()
        } catch (_: IOException) {
            // Ignore shutdown races in test proxy.
        }
    }

    private class SocketPair(val client: Socket, val upstream: Socket)

    private companion object {
        const val ACCEPT_BACKLOG = 16
        const val CONNECT_TIMEOUT_MS = 2_000
    }
}
