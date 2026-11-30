package com.mastersoft.velocast.host

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.mastersoft.velocast.host.status.HostAppServices
import com.mastersoft.velocast.host.status.LocalSocketServerStatusClient
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.launcher.root.RootLauncherException
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.server.HostServerLaunchConfig
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.GeneralSecurityException
import java.util.Locale

/**
 * Coordinates Host-side root launcher operations via `:launcher-root`'s persistent `libsu`
 * `RootLauncher` and queries server status via `LocalSocketServerStatusClient` without spawning
 * `su` per call or scanning `/proc` (`FUN-10`, `SEC-06`, `SEC-07`, `PERF-06`).
 */
object DaemonController {
    private const val DEFAULT_LOG_LINES = 80
    private const val EMPTY_LOGS_MESSAGE = "No logs yet. Tap Start Server to begin."

    private val localStatusClient = LocalSocketServerStatusClient()

    suspend fun checkRootAccess(context: Context): Boolean =
        HostAppServices.rootLauncher(context.applicationContext).isRootAvailable()

    /**
     * Queries the server's status over its local abstract socket without spawning `su` or scanning
     * `/proc` (`PERF-06`).
     */
    fun isRunning(port: Int = ProtocolV2.DEFAULT_PORT): Boolean =
        localStatusClient.queryStatusBlocking(port) is ServerProcessState.Running

    suspend fun startDaemon(context: Context, port: Int): Result<Unit> {
        val appContext = context.applicationContext
        return loadPairingSecret(appContext).fold(
            onFailure = { Result.failure(it) },
            onSuccess = { secretBytes ->
                try {
                    HostAppServices.rootLauncher(appContext).start(
                        config = HostServerLaunchConfig(port = port),
                        pairingSecretProvider = { secretBytes.copyOf() }
                    )
                    Result.success(Unit)
                } catch (e: RootLauncherException) {
                    Result.failure(e)
                } catch (e: IllegalStateException) {
                    Result.failure(e)
                } finally {
                    secretBytes.fill(0)
                }
            }
        )
    }

    suspend fun stopDaemon(context: Context): Result<Unit> = try {
        HostAppServices.rootLauncher(context.applicationContext).stop()
        Result.success(Unit)
    } catch (e: RootLauncherException) {
        Result.failure(e)
    } catch (e: IllegalStateException) {
        Result.failure(e)
    }

    suspend fun isAutoStartEnabled(context: Context): Boolean =
        HostAppServices.rootLauncher(context.applicationContext).bootScripts.isInstalled()

    suspend fun setAutoStartEnabled(context: Context, enabled: Boolean, port: Int): Result<Unit> {
        val appContext = context.applicationContext
        val launcher = HostAppServices.rootLauncher(appContext)
        return if (!enabled) {
            launcher.bootScripts.remove()
        } else {
            loadPairingSecret(appContext).fold(
                onFailure = { Result.failure(it) },
                onSuccess = { secretBytes ->
                    try {
                        launcher.bootScripts.installOrUpdate(
                            port = port,
                            pairingSecretProvider = { secretBytes.copyOf() }
                        )
                    } finally {
                        secretBytes.fill(0)
                    }
                }
            )
        }
    }

    suspend fun readRecentLogs(context: Context, maxLines: Int = DEFAULT_LOG_LINES): String {
        val logs = HostAppServices.rootLauncher(context.applicationContext).readRecentLogs(maxLines)
        return logs.ifBlank { EMPTY_LOGS_MESSAGE }
    }

    suspend fun clearLogs(context: Context): Result<Unit> =
        HostAppServices.rootLauncher(context.applicationContext).clearLogs()

    fun getLocalWifiIp(context: Context): String = findWifiIpFromConnectivityManager(context)
        ?: findWifiIpFromNetworkInterfaces()
        ?: "No Wi-Fi IP"
}

private const val DAEMON_TAG = "DaemonController"
private val IGNORED_IFACE_PREFIXES = listOf("rmnet", "ccmni", "tun", "tap", "dummy", "p2p")

private fun loadPairingSecret(context: Context): Result<ByteArray> = try {
    Result.success(HostSecretStore.getOrCreatePairingSecret(context))
} catch (e: GeneralSecurityException) {
    Result.failure(IllegalStateException("Failed loading Host Keystore pairing secret", e))
} catch (e: IOException) {
    Result.failure(IllegalStateException("Failed reading Host Keystore pairing secret", e))
}

private fun findWifiIpFromConnectivityManager(context: Context): String? {
    val cm = context.applicationContext.getSystemService(
        Context.CONNECTIVITY_SERVICE
    ) as? ConnectivityManager ?: return null
    return try {
        @Suppress("DEPRECATION")
        cm.allNetworks.firstNotNullOfOrNull { network ->
            val caps = cm.getNetworkCapabilities(network)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
                null
            } else {
                cm.getLinkProperties(network)?.linkAddresses
                    ?.map { it.address }
                    ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                    ?.hostAddress
            }
        }
    } catch (e: SecurityException) {
        Log.w(DAEMON_TAG, "ConnectivityManager query denied", e)
        null
    } catch (e: IllegalStateException) {
        Log.w(DAEMON_TAG, "ConnectivityManager query failed", e)
        null
    }
}

private fun findWifiIpFromNetworkInterfaces(): String? = try {
    val candidates = NetworkInterface.getNetworkInterfaces()
        ?.toList()
        .orEmpty()
        .asSequence()
        .filter { it.isUp && !it.isLoopback }
        .mapNotNull { nif ->
            val name = nif.name.lowercase(Locale.ROOT)
            if (IGNORED_IFACE_PREFIXES.any { name.startsWith(it) }) {
                null
            } else {
                firstNonLoopbackIpv4(nif)?.let { ip -> name to ip }
            }
        }
        .toList()
    candidates.firstOrNull { (name, _) ->
        name.startsWith("wlan") || name.startsWith("wifi")
    }?.second ?: candidates.firstOrNull { (_, ip) ->
        ip.startsWith("192.168.") || ip.startsWith("10.")
    }?.second
} catch (e: IOException) {
    Log.w(DAEMON_TAG, "NetworkInterface enumeration failed", e)
    null
} catch (e: SecurityException) {
    Log.w(DAEMON_TAG, "NetworkInterface enumeration denied", e)
    null
}

private fun firstNonLoopbackIpv4(nif: NetworkInterface): String? = nif.inetAddresses
    .toList()
    .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
    ?.hostAddress
