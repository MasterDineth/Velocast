package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.VeloCastDiscoveryRecord
import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Resolved Host-started VeloCast server advertised over mDNS (`_velocast._tcp`). */
data class DiscoveredHostServer(
    val serviceName: String,
    val host: String,
    val port: Int,
    val record: VeloCastDiscoveryRecord,
    val updatedAtSequence: Long = 0L
) {
    init {
        require(serviceName.isNotBlank()) { "serviceName must not be blank" }
        require(host.isNotBlank()) { "host must not be blank" }
        require(port in MIN_PORT..MAX_PORT) { "port must be in $MIN_PORT..$MAX_PORT, got $port" }
    }

    private companion object {
        const val MIN_PORT = 1
        const val MAX_PORT = 65_535
    }
}

/** Callbacks delivered by a [VeloCastNsdBackend] for `_velocast._tcp` services. */
interface VeloCastNsdDiscoveryListener {
    fun onServerResolved(server: DiscoveredHostServer)

    fun onServerLost(serviceName: String)

    fun onDiscoveryFailed(cause: Throwable)
}

/** Platform-neutral NSD backend for `_velocast._tcp` discovery on the viewer. */
interface VeloCastNsdBackend {
    @Throws(IOException::class)
    fun startDiscovery(listener: VeloCastNsdDiscoveryListener): Closeable
}

/** Viewer-side mDNS discovery contract for `_velocast._tcp` Host-advertised servers (`S09`). */
interface VeloCastDiscovery : Closeable {
    val discoveredServers: StateFlow<List<DiscoveredHostServer>>

    fun startDiscovery()

    fun stopDiscovery()

    suspend fun awaitDevice(
        deviceId: String,
        timeoutMs: Long = DEFAULT_DISCOVERY_TIMEOUT_MS
    ): DiscoveredHostServer?

    companion object {
        const val DEFAULT_DISCOVERY_TIMEOUT_MS = 3_000L
    }
}

/**
 * Coroutine-safe [VeloCastDiscovery] maintaining the latest resolved [_velocast._tcp] servers
 * keyed by `deviceId`, replacing stale IP/port records whenever a device re-advertises.
 */
class VeloCastMdnsDiscovery(private val backend: VeloCastNsdBackend) : VeloCastDiscovery {
    private val lock = Any()
    private val _discoveredServers = MutableStateFlow<List<DiscoveredHostServer>>(emptyList())
    override val discoveredServers: StateFlow<List<DiscoveredHostServer>> =
        _discoveredServers.asStateFlow()

    private val serversByDeviceId = LinkedHashMap<String, DiscoveredHostServer>()
    private val deviceIdByServiceName = LinkedHashMap<String, String>()
    private var activeHandle: Closeable? = null
    private var sequenceCounter = 0L

    override fun startDiscovery() {
        synchronized(lock) {
            if (activeHandle != null) return
            activeHandle = try {
                backend.startDiscovery(BackendListener())
            } catch (e: IOException) {
                throw IllegalStateException("Failed starting _velocast._tcp mDNS discovery", e)
            }
        }
    }

    override fun stopDiscovery() {
        val handle = synchronized(lock) {
            serversByDeviceId.clear()
            deviceIdByServiceName.clear()
            _discoveredServers.value = emptyList()
            activeHandle.also { activeHandle = null }
        }
        try {
            handle?.close()
        } catch (_: IOException) {
            // Best-effort close.
        }
    }

    override suspend fun awaitDevice(deviceId: String, timeoutMs: Long): DiscoveredHostServer? {
        require(deviceId.isNotBlank()) { "deviceId must not be blank" }
        require(timeoutMs > 0L) { "timeoutMs must be positive" }

        startDiscoveryIfSafe()
        val immediate = findLatestForDevice(deviceId)
        if (immediate != null) return immediate

        return withTimeoutOrNull(timeoutMs) {
            discoveredServers.first { list ->
                list.any { it.record.deviceId == deviceId }
            }.firstOrNull { it.record.deviceId == deviceId }
        }
    }

    override fun close() {
        stopDiscovery()
    }

    private fun startDiscoveryIfSafe() {
        try {
            startDiscovery()
        } catch (_: IllegalStateException) {
            // Allow caller to fall back cleanly when NSD is unavailable.
        }
    }

    private fun findLatestForDevice(deviceId: String): DiscoveredHostServer? =
        _discoveredServers.value
            .filter { it.record.deviceId == deviceId }
            .maxByOrNull { it.updatedAtSequence }

    private inner class BackendListener : VeloCastNsdDiscoveryListener {
        override fun onServerResolved(server: DiscoveredHostServer) {
            synchronized(lock) {
                sequenceCounter += 1L
                val stamped = server.copy(updatedAtSequence = sequenceCounter)
                val previousServiceName = serversByDeviceId[stamped.record.deviceId]?.serviceName
                if (previousServiceName != null && previousServiceName != stamped.serviceName) {
                    deviceIdByServiceName.remove(previousServiceName)
                }
                serversByDeviceId[stamped.record.deviceId] = stamped
                deviceIdByServiceName[stamped.serviceName] = stamped.record.deviceId
                _discoveredServers.value = serversByDeviceId.values.toList()
            }
        }

        override fun onServerLost(serviceName: String) {
            synchronized(lock) {
                val deviceId = deviceIdByServiceName.remove(serviceName) ?: return
                val current = serversByDeviceId[deviceId]
                if (current?.serviceName == serviceName) {
                    serversByDeviceId.remove(deviceId)
                    _discoveredServers.value = serversByDeviceId.values.toList()
                }
            }
        }

        override fun onDiscoveryFailed(cause: Throwable) {
            synchronized(lock) {
                activeHandle = null
            }
        }
    }
}
