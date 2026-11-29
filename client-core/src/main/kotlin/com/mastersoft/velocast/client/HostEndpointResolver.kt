package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.AuthMode
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.VeloCastDiscoveryRecord

/** Indicates whether the viewer endpoint came from live mDNS discovery or a stored fallback IP. */
enum class EndpointSource {
    MDNS_DISCOVERY,
    STORED_ADDRESS
}

/** Resolved TCP target for connecting to a Host-started server (`S09`). */
data class ResolvedHostEndpoint(
    val host: String,
    val port: Int,
    val source: EndpointSource,
    val record: VeloCastDiscoveryRecord? = null
)

/**
 * Resolves a paired device's live TCP endpoint, always preferring `_velocast._tcp` mDNS discovery
 * results over stored IP addresses and falling back to [storedAddress] only on discovery timeout.
 */
class HostEndpointResolver(
    private val discovery: VeloCastDiscovery,
    private val discoveryTimeoutMs: Long = VeloCastDiscovery.DEFAULT_DISCOVERY_TIMEOUT_MS
) {
    init {
        require(discoveryTimeoutMs > 0L) { "discoveryTimeoutMs must be positive" }
    }

    suspend fun resolve(
        deviceId: String,
        storedAddress: String?,
        storedPort: Int = ProtocolV2.DEFAULT_PORT
    ): ResolvedHostEndpoint {
        require(deviceId.isNotBlank()) { "deviceId must not be blank" }
        require(storedPort in MIN_PORT..MAX_PORT) {
            "storedPort must be in $MIN_PORT..$MAX_PORT, got $storedPort"
        }

        val discovered = discovery.awaitDevice(deviceId, discoveryTimeoutMs)
        if (discovered != null) {
            if (!discovered.record.isProtocolCompatible(ProtocolV2.VERSION)) {
                throw SessionErrorException(
                    SessionError.VersionMismatch(
                        "Host advertises protocol v${discovered.record.protocolVersion}, " +
                            "viewer requires v${ProtocolV2.VERSION}"
                    )
                )
            }
            return ResolvedHostEndpoint(
                host = discovered.host,
                port = discovered.port,
                source = EndpointSource.MDNS_DISCOVERY,
                record = discovered.record
            )
        }

        val fallbackHost = storedAddress?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw SessionErrorException(
                SessionError.ServerStartFailed(
                    "No _velocast._tcp service found for device and no stored IP is available"
                )
            )
        return ResolvedHostEndpoint(
            host = fallbackHost,
            port = storedPort,
            source = EndpointSource.STORED_ADDRESS,
            record = null
        )
    }

    private companion object {
        const val MIN_PORT = 1
        const val MAX_PORT = 65_535
    }
}

/**
 * [ServerLauncher] for Host-started servers (Shizuku or Root) that resolves `_velocast._tcp`
 * endpoints first (falling back to stored IP) and authenticates with the stored `PAIRING_SECRET`
 * without any ADB step.
 */
class HostDirectServerLauncher(
    private val deviceId: String,
    private val deviceStore: DeviceStore,
    private val resolver: HostEndpointResolver,
    private val defaultPort: Int = ProtocolV2.DEFAULT_PORT
) : ServerLauncher {

    override suspend fun start(onPhase: (LaunchPhase) -> Unit): ServerEndpoint {
        onPhase(LaunchPhase.DISCOVERING)
        val device = deviceStore.get(deviceId)
        val resolved = resolver.resolve(
            deviceId = deviceId,
            storedAddress = device?.lastAddress,
            storedPort = defaultPort
        )
        val secret = deviceStore.getDeviceSecret(deviceId)
            ?: throw SessionErrorException(
                SessionError.NotPaired("No pairing secret stored for device '$deviceId'")
            )
        val authenticator = try {
            HkdfAuthenticator(secret, AuthMode.PAIRING_SECRET)
        } finally {
            secret.fill(0)
        }
        val reason = when (resolved.source) {
            EndpointSource.MDNS_DISCOVERY ->
                "Discovered via _velocast._tcp (${resolved.record?.launchMethod ?: "host"})"

            EndpointSource.STORED_ADDRESS ->
                "Fallback to stored IP after _velocast._tcp discovery timeout"
        }
        return ServerEndpoint(
            host = resolved.host,
            port = resolved.port,
            authenticator = authenticator,
            sessionId = resolved.record?.deviceId ?: deviceId,
            dataChannelMode = DataChannelMode.DIRECT_TCP,
            dataChannelReason = reason
        )
    }

    override suspend fun stop() = Unit
}
