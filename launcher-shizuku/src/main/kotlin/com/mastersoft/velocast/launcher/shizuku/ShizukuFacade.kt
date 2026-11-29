package com.mastersoft.velocast.launcher.shizuku

/** Kotlin proxy interface mirroring `IServerUserService` so tests run cleanly without Android Binder. */
interface ServerUserServiceProxy {
    fun startServer(
        bindAddress: String,
        port: Int,
        pairingSecret: ByteArray,
        logLevelOrdinal: Int,
        bitrateModeOrdinal: Int,
        sendBufferBytes: Int
    ): Int

    fun stopServer()

    fun isServerRunning(): Boolean

    fun queryStatusLine(): String

    fun getPid(): Int

    fun getUid(): Int

    fun destroy()
}

/** Callback delivered when Shizuku connects or disconnects [ServerUserServiceProxy]. */
interface UserServiceConnectionListener {
    fun onConnected(service: ServerUserServiceProxy)

    fun onDisconnected()
}

/** Active binding handle for unbinding [ServerUserService]. */
interface UserServiceBindingHandle {
    fun unbind(remove: Boolean = true)
}

/**
 * Testable facade around `rikka.shizuku.Shizuku` so [ShizukuLauncher] state transitions, permission
 * requests, binder listeners, and UserService lifecycle can be verified on the JVM.
 */
interface ShizukuFacade {
    fun isInstalled(): Boolean

    fun pingBinder(): Boolean

    fun isPreV11(): Boolean

    fun isPermissionGranted(): Boolean

    fun requestPermission(requestCode: Int)

    fun addBinderReceivedListenerSticky(listener: () -> Unit): AutoCloseable

    fun addBinderDeadListener(listener: () -> Unit): AutoCloseable

    fun addRequestPermissionResultListener(
        listener: (requestCode: Int, granted: Boolean) -> Unit
    ): AutoCloseable

    fun bindUserService(
        packageName: String,
        className: String,
        tag: String,
        processNameSuffix: String,
        versionCode: Int,
        debuggable: Boolean,
        daemon: Boolean,
        listener: UserServiceConnectionListener
    ): UserServiceBindingHandle
}
