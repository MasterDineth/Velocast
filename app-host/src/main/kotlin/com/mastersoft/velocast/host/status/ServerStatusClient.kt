package com.mastersoft.velocast.host.status

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.util.Log
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How the active or configured Host server is launched. */
enum class HostLaunchMethod(val wireName: String) {
    ADB_WIFI("adb_wifi"),
    ADB_USB("adb_usb"),
    SHIZUKU("shizuku"),
    ROOT("root"),
    NONE("none");

    companion object {
        fun fromWireName(raw: String?): HostLaunchMethod? {
            if (raw.isNullOrBlank()) return null
            val normalized = raw.trim().lowercase(Locale.ROOT)
            return entries.firstOrNull { it.wireName == normalized }
        }
    }
}

/** In-process or local-IPC snapshot of the VeloCast server process state. */
sealed interface ServerProcessState {
    data object Stopped : ServerProcessState

    data class Running(
        val port: Int,
        val method: HostLaunchMethod,
        val activeSession: Boolean,
        val pid: Int? = null
    ) : ServerProcessState

    data class Unknown(val reason: String) : ServerProcessState
}

/** Queries and controls the VeloCast server state without spawning `su` or scanning `/proc`. */
interface ServerStatusClient {
    suspend fun queryStatus(port: Int): ServerProcessState

    suspend fun requestStop(port: Int): Boolean = false
}

/** Wire format constants and parser shared by local-socket and Binder status queries. */
object ServerStatusProtocol {
    const val QUERY_LINE = "STATUS"
    const val STOP_LINE = "STOP"
    const val STOPPING_REPLY = "STOPPING"
    const val BINDER_INTERFACE_TOKEN = "com.mastersoft.velocast.server.IStatus"
    const val BINDER_STATUS_TRANSACTION_CODE = 1
    private const val SOCKET_PREFIX = "velocast_server_status_"
    const val ACTIVE_SOCKET_NAME = "${SOCKET_PREFIX}active"
    private const val MIN_TCP_PORT = 1
    private const val MAX_TCP_PORT = 65535

    fun socketNameForPort(port: Int): String = "$SOCKET_PREFIX$port"

    fun isStoppingReply(line: String?): Boolean =
        line?.trim().equals(STOPPING_REPLY, ignoreCase = true)

    /**
     * Parses a status response line returned over a local socket or Binder reply:
     * - `STOPPED` or `null`/blank -> [ServerProcessState.Stopped]
     * - `RUNNING port=<n> method=<wireName> active=<0|1> [pid=<n>]` -> [ServerProcessState.Running]
     * - anything else -> [ServerProcessState.Unknown]
     */
    fun parseStatusLine(line: String?, fallbackPort: Int): ServerProcessState {
        val trimmed = line?.trim().orEmpty()
        return when {
            trimmed.isEmpty() || trimmed.equals("STOPPED", ignoreCase = true) ->
                ServerProcessState.Stopped

            else -> parseRunningLine(trimmed, fallbackPort)
        }
    }

    private fun parseRunningLine(trimmed: String, fallbackPort: Int): ServerProcessState {
        val tokens = trimmed.split(WHITESPACE_REGEX)
        if (!tokens.first().equals("RUNNING", ignoreCase = true)) {
            return ServerProcessState.Unknown("Unrecognised status response: $trimmed")
        }

        val kv = LinkedHashMap<String, String>()
        for (token in tokens.drop(1)) {
            val eqIndex = token.indexOf('=')
            if (eqIndex > 0 && eqIndex < token.lastIndex) {
                kv[token.substring(0, eqIndex).lowercase(Locale.ROOT)] =
                    token.substring(eqIndex + 1)
            }
        }

        val parsedPort = kv["port"]?.toIntOrNull()?.takeIf { it in MIN_TCP_PORT..MAX_TCP_PORT }
            ?: fallbackPort
        val method = HostLaunchMethod.fromWireName(kv["method"]) ?: HostLaunchMethod.NONE
        val active = kv["active"] == "1" || kv["active"].equals("true", ignoreCase = true)
        val pid = kv["pid"]?.toIntOrNull()?.takeIf { it > 0 }
        return ServerProcessState.Running(
            port = parsedPort,
            method = method,
            activeSession = active,
            pid = pid
        )
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}

internal sealed interface LocalSocketExchangeResult {
    data class Reply(val line: String?) : LocalSocketExchangeResult

    data object Unavailable : LocalSocketExchangeResult

    data class PermissionDenied(val reason: String) : LocalSocketExchangeResult
}

internal fun interface LocalSocketExchanger {
    fun exchange(socketName: String, command: String, timeoutMs: Int): LocalSocketExchangeResult
}

private object AndroidLocalSocketExchanger : LocalSocketExchanger {
    private const val TAG = "LocalSocketStatus"

    override fun exchange(
        socketName: String,
        command: String,
        timeoutMs: Int
    ): LocalSocketExchangeResult {
        val address = LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT)
        return try {
            LocalSocket().use { socket ->
                socket.connect(address)
                socket.soTimeout = timeoutMs
                OutputStreamWriter(socket.outputStream, StandardCharsets.UTF_8).apply {
                    write(command)
                    write("\n")
                    flush()
                }
                val line = BufferedReader(
                    InputStreamReader(socket.inputStream, StandardCharsets.UTF_8)
                ).readLine()
                LocalSocketExchangeResult.Reply(line)
            }
        } catch (e: IOException) {
            Log.d(TAG, "Local status socket @$socketName unavailable: ${e.message}")
            LocalSocketExchangeResult.Unavailable
        } catch (e: SecurityException) {
            Log.w(TAG, "Local status socket @$socketName permission denied", e)
            LocalSocketExchangeResult.PermissionDenied("Local status socket permission denied")
        }
    }
}

/**
 * Queries and stops an abstract UNIX domain [LocalSocket] exposed by the server
 * (`velocast_server_status_<port>` with fallback to `velocast_server_status_active`).
 */
class LocalSocketServerStatusClient internal constructor(
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val exchanger: LocalSocketExchanger = AndroidLocalSocketExchanger
) : ServerStatusClient {

    constructor(
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(
        timeoutMs = timeoutMs,
        ioDispatcher = ioDispatcher,
        exchanger = AndroidLocalSocketExchanger
    )

    override suspend fun queryStatus(port: Int): ServerProcessState = withContext(ioDispatcher) {
        queryStatusBlocking(port)
    }

    override suspend fun requestStop(port: Int): Boolean = withContext(ioDispatcher) {
        requestStopBlocking(port)
    }

    fun queryStatusBlocking(port: Int): ServerProcessState {
        val portSocketName = ServerStatusProtocol.socketNameForPort(port)
        val primaryState = querySingleSocketBlocking(portSocketName, port)
        return if (primaryState is ServerProcessState.Stopped) {
            querySingleSocketBlocking(ServerStatusProtocol.ACTIVE_SOCKET_NAME, port)
        } else {
            primaryState
        }
    }

    fun requestStopBlocking(port: Int): Boolean {
        val portStopped = sendStopBlocking(ServerStatusProtocol.socketNameForPort(port))
        val activeStopped = sendStopBlocking(ServerStatusProtocol.ACTIVE_SOCKET_NAME)
        return portStopped || activeStopped
    }

    private fun querySingleSocketBlocking(
        socketName: String,
        fallbackPort: Int
    ): ServerProcessState = when (
        val result = exchanger.exchange(socketName, ServerStatusProtocol.QUERY_LINE, timeoutMs)
    ) {
        is LocalSocketExchangeResult.Reply ->
            ServerStatusProtocol.parseStatusLine(result.line, fallbackPort)

        LocalSocketExchangeResult.Unavailable -> ServerProcessState.Stopped

        is LocalSocketExchangeResult.PermissionDenied ->
            ServerProcessState.Unknown(result.reason)
    }

    private fun sendStopBlocking(socketName: String): Boolean = when (
        val result = exchanger.exchange(socketName, ServerStatusProtocol.STOP_LINE, timeoutMs)
    ) {
        is LocalSocketExchangeResult.Reply -> ServerStatusProtocol.isStoppingReply(result.line)
        else -> false
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 400
    }
}

/**
 * Queries server status over an optional in-process or Shizuku [IBinder] channel without
 * spawning a shell or scanning `/proc`.
 */
class BinderServerStatusClient(
    private val binderProvider: () -> IBinder?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ServerStatusClient {

    override suspend fun queryStatus(port: Int): ServerProcessState = withContext(ioDispatcher) {
        val binder = binderProvider() ?: return@withContext ServerProcessState.Stopped
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(ServerStatusProtocol.BINDER_INTERFACE_TOKEN)
            data.writeInt(port)
            val ok = binder.transact(
                ServerStatusProtocol.BINDER_STATUS_TRANSACTION_CODE,
                data,
                reply,
                0
            )
            if (!ok) {
                return@withContext ServerProcessState.Stopped
            }
            reply.readException()
            val statusLine = reply.readString()
            ServerStatusProtocol.parseStatusLine(statusLine, port)
        } catch (e: RemoteException) {
            Log.d(TAG, "Binder status query failed: ${e.message}")
            ServerProcessState.Stopped
        } catch (e: SecurityException) {
            Log.w(TAG, "Binder status query denied", e)
            ServerProcessState.Unknown("Binder status query denied")
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Malformed Binder status reply", e)
            ServerProcessState.Unknown("Malformed Binder status reply")
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private companion object {
        const val TAG = "BinderStatusClient"
    }
}

/**
 * Queries server status over an active Shizuku `ServerUserService` Binder proxy without spawning
 * any shell process or touching `/proc`.
 */
class ShizukuServerStatusClient(
    private val statusLineProvider: () -> String?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ServerStatusClient {

    override suspend fun queryStatus(port: Int): ServerProcessState = withContext(ioDispatcher) {
        val line = statusLineProvider() ?: return@withContext ServerProcessState.Stopped
        ServerStatusProtocol.parseStatusLine(line, port)
    }
}

/** Queries [primary] (e.g. Binder) first and falls back to [fallback] (e.g. local socket). */
class CompositeServerStatusClient(
    private val primary: ServerStatusClient,
    private val fallback: ServerStatusClient
) : ServerStatusClient {
    override suspend fun queryStatus(port: Int): ServerProcessState {
        val primaryState = primary.queryStatus(port)
        return if (primaryState is ServerProcessState.Running) {
            primaryState
        } else {
            val fallbackState = fallback.queryStatus(port)
            if (fallbackState is ServerProcessState.Stopped &&
                primaryState is ServerProcessState.Unknown
            ) {
                primaryState
            } else {
                fallbackState
            }
        }
    }

    override suspend fun requestStop(port: Int): Boolean {
        val primaryStopped = primary.requestStop(port)
        val fallbackStopped = fallback.requestStop(port)
        return primaryStopped || fallbackStopped
    }
}
