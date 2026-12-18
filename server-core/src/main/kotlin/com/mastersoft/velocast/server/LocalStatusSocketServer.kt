package com.mastersoft.velocast.server

import android.content.pm.PackageManager
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Build
import com.mastersoft.velocast.server.platform.PlatformWorkarounds
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-JVM wire formatter for the shared abstract UNIX domain local status sockets
 * (`velocast_server_status_<port>` and `velocast_server_status_active`).
 *
 * Matches `ServerStatusProtocol` in `:app-host` so Root and ADB servers answer local status and
 * stop commands without `/proc` scans or `su` spawns.
 */
object ServerStatusLineFormatter {
    const val SOCKET_PREFIX = "velocast_server_status_"
    const val ACTIVE_SOCKET_NAME = "${SOCKET_PREFIX}active"
    const val QUERY_LINE = "STATUS"
    const val STOP_LINE = "STOP"
    const val STOPPING_LINE = "STOPPING"
    const val REJECTED_LINE = "REJECTED"
    const val METHOD_ROOT = "root"
    const val METHOD_ADB_WIFI = "adb_wifi"
    const val HOST_PACKAGE_NAME = "com.mastersoft.velocast.host"
    const val UID_ROOT = 0
    const val UID_SHELL = 2000

    fun socketNameForPort(port: Int): String {
        require(port in MIN_PORT..MAX_PORT) { "port must be in $MIN_PORT..$MAX_PORT, got $port" }
        return "$SOCKET_PREFIX$port"
    }

    fun isAuthorizedStopUid(peerUid: Int?, hostUid: Int?): Boolean = peerUid != null &&
        (
            peerUid == UID_ROOT ||
                peerUid == UID_SHELL ||
                (hostUid != null && hostUid >= 0 && peerUid == hostUid)
            )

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

internal data class StatusSnapshotProvider(
    val isRunning: () -> Boolean,
    val hasActiveSession: () -> Boolean,
    val pid: () -> Int
)

internal interface LocalStatusClientConnection : Closeable {
    var soTimeout: Int
    val inputStream: InputStream
    val outputStream: OutputStream

    fun peerUid(): Int?
}

internal interface LocalStatusServerEndpoint : Closeable {
    fun accept(): LocalStatusClientConnection
}

internal fun interface LocalStatusSocketBinder {
    fun bind(socketName: String): LocalStatusServerEndpoint
}

private object AndroidLocalStatusSocketBinder : LocalStatusSocketBinder {
    override fun bind(socketName: String): LocalStatusServerEndpoint {
        val server = LocalServerSocket(socketName)
        return object : LocalStatusServerEndpoint {
            override fun accept(): LocalStatusClientConnection =
                AndroidLocalStatusClientConnection(server.accept())

            override fun close() {
                server.close()
            }
        }
    }
}

private class AndroidLocalStatusClientConnection(private val socket: LocalSocket) :
    LocalStatusClientConnection {
    override var soTimeout: Int
        get() = socket.soTimeout
        set(value) {
            socket.soTimeout = value
        }

    override val inputStream: InputStream
        get() = socket.inputStream

    override val outputStream: OutputStream
        get() = socket.outputStream

    override fun peerUid(): Int? = socket.peerCredentials?.uid

    override fun close() {
        socket.close()
    }
}

private object HostPackageUidResolver {
    private const val TAG = "LocalStatusSocket"

    fun resolve(logger: Logger): Int? {
        val pm = PlatformWorkarounds.resolveSystemContext()?.packageManager
        return if (pm == null) null else queryPackageUid(pm, logger)
    }

    private fun queryPackageUid(pm: PackageManager, logger: Logger): Int? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageUid(
                ServerStatusLineFormatter.HOST_PACKAGE_NAME,
                PackageManager.PackageInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageUid(ServerStatusLineFormatter.HOST_PACKAGE_NAME, 0)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (e: SecurityException) {
        logger.warn(TAG, "Unable to resolve host package UID", e)
        null
    } catch (e: IllegalStateException) {
        logger.warn(TAG, "Unable to resolve host package UID", e)
        null
    }
}

/**
 * Exposes the server's live state and authorized `STOP` shutdown command over abstract UNIX domain
 * [LocalServerSocket]s (`@velocast_server_status_<port>` and `@velocast_server_status_active`) so
 * `:app-host` can query or disconnect running servers without spawning `su` or scanning `/proc`.
 */
class LocalStatusSocketServer internal constructor(
    private val port: Int,
    private val method: String,
    private val statusProvider: StatusSnapshotProvider,
    private val logger: Logger,
    private val onStopRequested: () -> Unit = {},
    private val hostUidProvider: () -> Int? = { HostPackageUidResolver.resolve(logger) },
    private val socketBinder: LocalStatusSocketBinder = AndroidLocalStatusSocketBinder
) : Closeable {

    constructor(
        port: Int,
        method: String,
        isRunningProvider: () -> Boolean,
        hasActiveSessionProvider: () -> Boolean,
        pidProvider: () -> Int,
        logger: Logger,
        onStopRequested: () -> Unit = {}
    ) : this(
        port = port,
        method = method,
        statusProvider = StatusSnapshotProvider(
            isRunning = isRunningProvider,
            hasActiveSession = hasActiveSessionProvider,
            pid = pidProvider
        ),
        logger = logger,
        onStopRequested = onStopRequested
    )

    internal var clientReadTimeoutMs: Int = DEFAULT_CLIENT_READ_TIMEOUT_MS

    private val closed = AtomicBoolean(false)
    private val socketsLock = Any()
    private val boundSockets = ArrayList<LocalStatusServerEndpoint>(2)

    fun start() {
        if (closed.get()) return
        val portSocketName = ServerStatusLineFormatter.socketNameForPort(port)
        bindAndLaunch(portSocketName, "velocast-status-socket-$port", bestEffortAlias = false)
        bindAndLaunch(
            ServerStatusLineFormatter.ACTIVE_SOCKET_NAME,
            "velocast-status-socket-active",
            bestEffortAlias = true
        )
    }

    private fun bindAndLaunch(socketName: String, threadName: String, bestEffortAlias: Boolean) {
        val endpoint = bindStatusSocket(socketName, bestEffortAlias) ?: return
        val registered = synchronized(socketsLock) {
            if (closed.get()) {
                false
            } else {
                boundSockets += endpoint
                true
            }
        }
        if (!registered) {
            closeEndpointQuietly(endpoint)
            return
        }
        Thread({ acceptLoop(endpoint) }, threadName).apply {
            isDaemon = true
        }.start()
        logger.info(TAG, "Listening on local abstract status socket @$socketName")
    }

    private fun bindStatusSocket(
        socketName: String,
        bestEffortAlias: Boolean
    ): LocalStatusServerEndpoint? = try {
        socketBinder.bind(socketName)
    } catch (e: IOException) {
        if (bestEffortAlias) {
            logger.debug(TAG, "Active status alias @$socketName unavailable: ${e.message}")
        } else {
            logger.warn(TAG, "Unable to bind local status socket $socketName", e)
        }
        null
    } catch (e: SecurityException) {
        logger.warn(TAG, "Permission denied binding local status socket $socketName", e)
        null
    }

    private fun acceptLoop(endpoint: LocalStatusServerEndpoint) {
        while (!closed.get()) {
            val client = try {
                endpoint.accept()
            } catch (e: IOException) {
                if (!closed.get()) {
                    logger.debug(TAG, "Local status accept interrupted: ${e.message}")
                }
                break
            }
            handleClient(client)
        }
    }

    private fun handleClient(client: LocalStatusClientConnection) {
        var shouldTriggerStop = false
        try {
            client.use { conn ->
                conn.soTimeout = clientReadTimeoutMs
                val reader = BufferedReader(
                    InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)
                )
                val query = reader.readLine()?.trim()
                val decision = evaluateCommand(query) { readPeerUidQuietly(conn) }
                if (decision.replyLine != null) {
                    OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).apply {
                        write(decision.replyLine)
                        write("\n")
                        flush()
                    }
                }
                shouldTriggerStop = decision.shouldStop
            }
        } catch (e: IOException) {
            logger.debug(TAG, "Local status client I/O closed: ${e.message}")
        } catch (e: SecurityException) {
            logger.warn(TAG, "Local status client security rejection", e)
        }
        if (shouldTriggerStop) {
            onStopRequested()
        }
    }

    private fun evaluateCommand(query: String?, peerUidProvider: () -> Int?): CommandDecision =
        when {
            query.equals(ServerStatusLineFormatter.QUERY_LINE, ignoreCase = true) ->
                CommandDecision(
                    replyLine = ServerStatusLineFormatter.formatStatusLine(
                        running = statusProvider.isRunning(),
                        port = port,
                        method = method,
                        activeSession = statusProvider.hasActiveSession(),
                        pid = statusProvider.pid()
                    ),
                    shouldStop = false
                )

            query.equals(ServerStatusLineFormatter.STOP_LINE, ignoreCase = true) ->
                evaluateStopCommand(peerUidProvider())

            else -> CommandDecision(replyLine = null, shouldStop = false)
        }

    private fun evaluateStopCommand(peerUid: Int?): CommandDecision {
        val authorized = ServerStatusLineFormatter.isAuthorizedStopUid(peerUid, hostUidProvider())
        return if (authorized) {
            logger.info(TAG, "Accepted STOP command from authorized peer uid=$peerUid")
            CommandDecision(
                replyLine = ServerStatusLineFormatter.STOPPING_LINE,
                shouldStop = true
            )
        } else {
            logger.warn(TAG, "Rejecting STOP command from unauthorized peer uid=$peerUid")
            CommandDecision(
                replyLine = ServerStatusLineFormatter.REJECTED_LINE,
                shouldStop = false
            )
        }
    }

    private fun readPeerUidQuietly(conn: LocalStatusClientConnection): Int? = try {
        conn.peerUid()
    } catch (e: IOException) {
        logger.warn(TAG, "Unable to read local status peer credentials", e)
        null
    } catch (e: SecurityException) {
        logger.warn(TAG, "Permission denied reading local status peer credentials", e)
        null
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val toClose = synchronized(socketsLock) {
            val snapshot = boundSockets.toList()
            boundSockets.clear()
            snapshot
        }
        for (endpoint in toClose) {
            closeEndpointQuietly(endpoint)
        }
    }

    private fun closeEndpointQuietly(endpoint: LocalStatusServerEndpoint) {
        try {
            endpoint.close()
        } catch (e: IOException) {
            logger.debug(TAG, "Error closing local status socket: ${e.message}")
        }
    }

    private data class CommandDecision(val replyLine: String?, val shouldStop: Boolean)

    companion object {
        private const val TAG = "LocalStatusSocket"
        const val DEFAULT_CLIENT_READ_TIMEOUT_MS = 500
    }
}
