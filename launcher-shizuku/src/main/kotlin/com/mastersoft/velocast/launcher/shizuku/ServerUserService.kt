package com.mastersoft.velocast.launcher.shizuku

/**
 * Shizuku `UserService` running [com.mastersoft.velocast.server.ServerRunner] inside Shizuku's
 * privileged `shell` process (`uid 2000`, or `uid 0` when Shizuku runs as root).
 *
 * Intentionally declares only a no-arg constructor and holds zero `Application` `Context`,
 * `BroadcastReceiver`, or `ContentResolver` references.
 */
class ServerUserService : IServerUserService.Stub() {
    private val runtime = ServerUserServiceRuntime()

    override fun destroy() {
        runtime.destroy()
    }

    override fun startServer(
        bindAddress: String,
        port: Int,
        pairingSecret: ByteArray?,
        logLevelOrdinal: Int,
        bitrateModeOrdinal: Int,
        sendBufferBytes: Int
    ): Int = runtime.startServer(
        bindAddress = bindAddress,
        port = port,
        pairingSecret = pairingSecret,
        logLevelOrdinal = logLevelOrdinal,
        bitrateModeOrdinal = bitrateModeOrdinal,
        sendBufferBytes = sendBufferBytes
    )

    override fun stopServer() {
        runtime.stopServer()
    }

    override fun isServerRunning(): Boolean = runtime.isServerRunning()

    override fun queryStatusLine(): String = runtime.queryStatusLine()

    override fun getPid(): Int = runtime.getPid()

    override fun getUid(): Int = runtime.getUid()
}
