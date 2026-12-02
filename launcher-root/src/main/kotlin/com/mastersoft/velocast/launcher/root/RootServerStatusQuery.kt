package com.mastersoft.velocast.launcher.root

import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.mastersoft.velocast.server.ServerStatusLineFormatter
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Snapshot returned by the server's shared local status channel. */
data class RootServerStatus(
    val isRunning: Boolean,
    val port: Int? = null,
    val activeSession: Boolean = false,
    val pid: Int? = null,
    val method: String? = null
)

/** Queries server status without spawning `su` or scanning `/proc` (`PERF-06`, `SEC-07`). */
fun interface RootServerStatusQuery {
    suspend fun queryStatus(port: Int): RootServerStatus
}

/**
 * Connects to the abstract UNIX domain socket `velocast_server_status_<port>` exposed by
 * `:server-core`.
 */
class LocalSocketRootServerStatusQuery(
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : RootServerStatusQuery {

    override suspend fun queryStatus(port: Int): RootServerStatus = withContext(ioDispatcher) {
        queryStatusBlocking(port)
    }

    fun queryStatusBlocking(port: Int): RootServerStatus {
        val address = LocalSocketAddress(
            ServerStatusLineFormatter.socketNameForPort(port),
            LocalSocketAddress.Namespace.ABSTRACT
        )
        return try {
            LocalSocket().use { socket ->
                socket.connect(address)
                socket.soTimeout = timeoutMs
                OutputStreamWriter(socket.outputStream, StandardCharsets.UTF_8).apply {
                    write(ServerStatusLineFormatter.QUERY_LINE)
                    write("\n")
                    flush()
                }
                val line = BufferedReader(
                    InputStreamReader(socket.inputStream, StandardCharsets.UTF_8)
                ).readLine()
                parseStatusLine(line, port)
            }
        } catch (_: IOException) {
            RootServerStatus(isRunning = false)
        } catch (_: SecurityException) {
            RootServerStatus(isRunning = false)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 400
        private const val MIN_PORT = 1
        private const val MAX_PORT = 65_535
        private val WHITESPACE_REGEX = Regex("\\s+")

        fun parseStatusLine(line: String?, fallbackPort: Int): RootServerStatus {
            val trimmed = line?.trim().orEmpty()
            val tokens = if (trimmed.isEmpty() || trimmed.equals("STOPPED", ignoreCase = true)) {
                emptyList()
            } else {
                trimmed.split(WHITESPACE_REGEX)
            }
            if (tokens.isEmpty() || !tokens.first().equals("RUNNING", ignoreCase = true)) {
                return RootServerStatus(isRunning = false)
            }
            val kv = LinkedHashMap<String, String>()
            for (token in tokens.drop(1)) {
                val eqIdx = token.indexOf('=')
                if (eqIdx > 0 && eqIdx < token.lastIndex) {
                    kv[token.substring(0, eqIdx).lowercase(Locale.ROOT)] =
                        token.substring(eqIdx + 1)
                }
            }
            val parsedPort = kv["port"]?.toIntOrNull()?.takeIf { it in MIN_PORT..MAX_PORT }
                ?: fallbackPort
            val active = kv["active"] == "1" || kv["active"].equals("true", ignoreCase = true)
            val pid = kv["pid"]?.toIntOrNull()?.takeIf { it > 0 }
            val method = kv["method"]?.takeIf { it.isNotBlank() }
            return RootServerStatus(
                isRunning = true,
                port = parsedPort,
                activeSession = active,
                pid = pid,
                method = method
            )
        }
    }
}
