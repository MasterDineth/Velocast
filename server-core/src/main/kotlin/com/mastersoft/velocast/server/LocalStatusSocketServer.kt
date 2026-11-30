package com.mastersoft.velocast.server

import android.net.LocalServerSocket
import android.net.LocalSocket
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-JVM wire formatter for the shared abstract UNIX domain local status socket
 * (`velocast_server_status_<port>`).
 *
 * Matches `ServerStatusProtocol` in `:app-host` so Root and ADB servers answer local status queries
 * without `/proc` scans or `su` spawns.
 */
object ServerStatusLineFormatter {
    const val SOCKET_PREFIX = "velocast_server_status_"
    const val QUERY_LINE = "STATUS"
    const val METHOD_ROOT = "root"
    const val METHOD_ADB_WIFI = "adb_wifi"

    fun socketNameForPort(port: Int): String {
        require(port in MIN_PORT..MAX_PORT) { "port must be in $MIN_PORT..$MAX_PORT, got $port" }
        return "$SOCKET_PREFIX$port"
    }

    fun formatStatusLine(
        running: Boolean,
        port: Int?,
        method: String,
        activeSession: Boolean,
        pid: Int?
    ): String {
        if (!running || port == null || port !in MIN_PORT..MAX_PORT) {
            return "STOPPED"
        }
        val activeFlag = if (activeSession) "1" else "0"
        val normalizedMethod = method.trim().ifEmpty { METHOD_ADB_WIFI }
        return buildString {
            append("RUNNING port=")
            append(port)
            append(" method=")
            append(normalizedMethod)
            append(" active=")
            append(activeFlag)
            if (pid != null && pid > 0) {
                append(" pid=")
                append(pid)
            }
        }
    }

    private const val MIN_PORT = 1
    private const val MAX_PORT = 65_535
}

/**
 * Exposes the server's live state over an abstract UNIX domain [LocalServerSocket] so `:app-host`
 * can query running state without spawning `su` or scanning `/proc`.
 */
class LocalStatusSocketServer(
    private val port: Int,
    private val method: String,
    private val isRunningProvider: () -> Boolean,
    private val hasActiveSessionProvider: () -> Boolean,
    private val pidProvider: () -> Int,
    private val logger: Logger,
    private val clientReadTimeoutMs: Int = DEFAULT_CLIENT_READ_TIMEOUT_MS
) : Closeable {

    private val closed = AtomicBoolean(false)
    private var serverSocket: LocalServerSocket? = null
    private var acceptThread: Thread? = null

    fun start() {
        if (closed.get()) return
        val socketName = ServerStatusLineFormatter.socketNameForPort(port)
        val boundSocket = bindStatusSocket(socketName) ?: return
        serverSocket = boundSocket
        val thread = Thread(
            { acceptLoop(boundSocket) },
            "velocast-status-socket"
        ).apply {
            isDaemon = true
        }
        acceptThread = thread
        thread.start()
        logger.info(TAG, "Listening on local abstract status socket @$socketName")
    }

    private fun bindStatusSocket(socketName: String): LocalServerSocket? = try {
        LocalServerSocket(socketName)
    } catch (e: IOException) {
        logger.warn(TAG, "Unable to bind local status socket $socketName", e)
        null
    } catch (e: SecurityException) {
        logger.warn(TAG, "Permission denied binding local status socket $socketName", e)
        null
    }

    private fun acceptLoop(socket: LocalServerSocket) {
        while (!closed.get()) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                if (!closed.get()) {
                    logger.debug(TAG, "Local status accept interrupted: ${e.message}")
                }
                break
            }
            handleClient(client)
        }
    }

    private fun handleClient(client: LocalSocket) {
        try {
            client.use { conn ->
                conn.soTimeout = clientReadTimeoutMs
                val reader = BufferedReader(
                    InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)
                )
                val query = reader.readLine()?.trim()
                if (query.equals(ServerStatusLineFormatter.QUERY_LINE, ignoreCase = true)) {
                    val line = ServerStatusLineFormatter.formatStatusLine(
                        running = isRunningProvider(),
                        port = port,
                        method = method,
                        activeSession = hasActiveSessionProvider(),
                        pid = pidProvider()
                    )
                    OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).apply {
                        write(line)
                        write("\n")
                        flush()
                    }
                }
            }
        } catch (e: IOException) {
            logger.debug(TAG, "Local status client I/O closed: ${e.message}")
        } catch (e: SecurityException) {
            logger.warn(TAG, "Local status client security rejection", e)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            serverSocket?.close()
        } catch (e: IOException) {
            logger.debug(TAG, "Error closing local status socket: ${e.message}")
        } finally {
            serverSocket = null
        }
    }

    companion object {
        private const val TAG = "LocalStatusSocket"
        const val DEFAULT_CLIENT_READ_TIMEOUT_MS = 500
    }
}
