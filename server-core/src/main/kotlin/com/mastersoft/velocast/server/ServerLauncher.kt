package com.mastersoft.velocast.server

import com.mastersoft.velocast.protocol.AuthMode
import com.mastersoft.velocast.protocol.ProtocolV2

/** Configuration used by Host-side launchers (Shizuku, Root) when starting `:server-core`. */
data class HostServerLaunchConfig(
    val port: Int = ProtocolV2.DEFAULT_PORT,
    val bindAddress: String = DEFAULT_BIND_ADDRESS,
    val authMode: AuthMode = AuthMode.PAIRING_SECRET,
    val logLevel: LogLevel = LogLevel.INFO,
    val bitrateMode: BitrateMode = BitrateMode.DEFAULT,
    val sendBufferBytes: Int = TcpPeerSocket.DEFAULT_SEND_BUFFER_BYTES
) {
    init {
        require(port in 0..MAX_TCP_PORT) { "port must be in 0..$MAX_TCP_PORT, got $port" }
        require(bindAddress.isNotBlank()) { "bindAddress must not be blank" }
        require(sendBufferBytes >= TcpPeerSocket.MIN_SEND_BUFFER_BYTES) {
            "sendBufferBytes must be >= ${TcpPeerSocket.MIN_SEND_BUFFER_BYTES}: $sendBufferBytes"
        }
    }

    companion object {
        const val DEFAULT_BIND_ADDRESS = "0.0.0.0"
        private const val MAX_TCP_PORT = 65_535
    }
}

/** Endpoint metadata returned after a Host-side launcher successfully binds the server socket. */
data class LaunchedServerEndpoint(
    val bindAddress: String,
    val port: Int,
    val pid: Int? = null,
    val uid: Int? = null,
    val launchMethod: String
) {
    init {
        require(bindAddress.isNotBlank()) { "bindAddress must not be blank" }
        require(port in MIN_LISTEN_PORT..MAX_TCP_PORT) {
            "port must be in $MIN_LISTEN_PORT..$MAX_TCP_PORT, got $port"
        }
        require(launchMethod.isNotBlank()) { "launchMethod must not be blank" }
    }

    private companion object {
        const val MIN_LISTEN_PORT = 1
        const val MAX_TCP_PORT = 65_535
    }
}

/**
 * Host-side launcher contract implemented by privileged launchers (`ShizukuLauncher` in
 * `:launcher-shizuku`, `RootLauncher` in `:launcher-root`) without UI or `Context` coupling.
 */
interface ServerLauncher {
    suspend fun start(
        config: HostServerLaunchConfig = HostServerLaunchConfig(),
        pairingSecretProvider: () -> ByteArray
    ): LaunchedServerEndpoint

    suspend fun stop()

    suspend fun isRunning(): Boolean
}
