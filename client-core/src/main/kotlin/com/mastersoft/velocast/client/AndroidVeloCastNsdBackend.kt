package com.mastersoft.velocast.client

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.mastersoft.velocast.protocol.VeloCastDiscoveryRecord
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * Production [VeloCastNsdBackend] discovering `_velocast._tcp` Host-advertised servers through
 * Android [NsdManager], decoding TXT attributes (`id`, `pv`, `m`) via [VeloCastDiscoveryRecord].
 */
class AndroidVeloCastNsdBackend(context: Context) : VeloCastNsdBackend {
    private val appContext = context.applicationContext
    private val directExecutor = Executor { runnable -> runnable.run() }

    override fun startDiscovery(listener: VeloCastNsdDiscoveryListener): Closeable {
        val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: throw IOException("NsdManager system service is unavailable")

        val activeInfoCallbacks = ConcurrentHashMap<String, Closeable>()
        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceTypeStr: String?, errorCode: Int) {
                listener.onDiscoveryFailed(
                    IOException("NsdManager _velocast._tcp discovery failed (code=$errorCode)")
                )
            }

            override fun onStopDiscoveryFailed(serviceTypeStr: String?, errorCode: Int) = Unit

            override fun onDiscoveryStarted(serviceTypeStr: String?) = Unit

            override fun onDiscoveryStopped(serviceTypeStr: String?) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveDiscoveredService(
                    nsdManager = nsdManager,
                    serviceInfo = serviceInfo,
                    listener = listener,
                    activeInfoCallbacks = activeInfoCallbacks
                )
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                activeInfoCallbacks.remove(serviceInfo.serviceName)?.close()
                listener.onServerLost(serviceInfo.serviceName)
            }
        }

        nsdManager.discoverServices(
            VeloCastDiscoveryRecord.SERVICE_TYPE,
            NsdManager.PROTOCOL_DNS_SD,
            discoveryListener
        )

        return Closeable {
            for (handle in activeInfoCallbacks.values) {
                try {
                    handle.close()
                } catch (_: IOException) {
                    // Best-effort close.
                }
            }
            activeInfoCallbacks.clear()
            try {
                nsdManager.stopServiceDiscovery(discoveryListener)
            } catch (_: IllegalArgumentException) {
                // Already stopped.
            }
        }
    }

    private fun resolveDiscoveredService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
        listener: VeloCastNsdDiscoveryListener,
        activeInfoCallbacks: ConcurrentHashMap<String, Closeable>
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val handle = Api34NsdResolver.registerCallback(
                nsdManager = nsdManager,
                serviceInfo = serviceInfo,
                executor = directExecutor
            ) { resolved ->
                toDiscoveredServer(resolved)?.let(listener::onServerResolved)
            }
            activeInfoCallbacks.put(serviceInfo.serviceName, handle)?.close()
        } else {
            Api26NsdCompat.resolveService(nsdManager, serviceInfo) { resolved ->
                toDiscoveredServer(resolved)?.let(listener::onServerResolved)
            }
        }
    }

    private fun toDiscoveredServer(info: NsdServiceInfo): DiscoveredHostServer? {
        val port = info.port.takeIf { it in MIN_PORT..MAX_PORT }
        val hostAddress = port?.let { selectPreferredHostAddress(info) }
        val record = hostAddress?.let {
            VeloCastDiscoveryRecord.fromTxtAttributes(info.attributes)
        }
        val name = record?.let { info.serviceName?.takeIf { s -> s.isNotBlank() } }
        return if (hostAddress != null && record != null && name != null) {
            DiscoveredHostServer(
                serviceName = name,
                host = hostAddress,
                port = checkNotNull(port),
                record = record
            )
        } else {
            null
        }
    }

    private fun selectPreferredHostAddress(info: NsdServiceInfo): String? {
        val candidates: List<InetAddress> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Api34NsdResolver.hostAddresses(info)
            } else {
                listOfNotNull(Api26NsdCompat.host(info))
            }
        val preferred = candidates.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?: candidates.firstOrNull { !it.isLoopbackAddress }
            ?: candidates.firstOrNull()
        return preferred?.hostAddress
    }

    @SuppressLint("NewApi")
    private object Api34NsdResolver {
        fun registerCallback(
            nsdManager: NsdManager,
            serviceInfo: NsdServiceInfo,
            executor: Executor,
            onUpdated: (NsdServiceInfo) -> Unit
        ): Closeable {
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit

                override fun onServiceUpdated(updatedInfo: NsdServiceInfo) = onUpdated(updatedInfo)

                override fun onServiceLost() = Unit

                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            nsdManager.registerServiceInfoCallback(serviceInfo, executor, callback)
            return Closeable {
                try {
                    nsdManager.unregisterServiceInfoCallback(callback)
                } catch (_: IllegalArgumentException) {
                    // Already unregistered.
                }
            }
        }

        fun hostAddresses(info: NsdServiceInfo): List<InetAddress> = info.hostAddresses
    }

    @Suppress("DEPRECATION")
    private object Api26NsdCompat {
        fun resolveService(
            nsdManager: NsdManager,
            serviceInfo: NsdServiceInfo,
            onResolved: (NsdServiceInfo) -> Unit
        ) {
            nsdManager.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(failedInfo: NsdServiceInfo?, errorCode: Int) = Unit

                    override fun onServiceResolved(resolvedInfo: NsdServiceInfo) =
                        onResolved(resolvedInfo)
                }
            )
        }

        fun host(info: NsdServiceInfo): InetAddress? = info.host
    }

    private companion object {
        const val MIN_PORT = 1
        const val MAX_PORT = 65_535
    }
}
