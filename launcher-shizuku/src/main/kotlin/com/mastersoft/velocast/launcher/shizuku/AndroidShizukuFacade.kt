package com.mastersoft.velocast.launcher.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import rikka.shizuku.Shizuku

/** Production [ShizukuFacade] backed by `rikka.shizuku.Shizuku` (API v13+). */
class AndroidShizukuFacade(context: Context) : ShizukuFacade {
    private val appContext = context.applicationContext

    override fun isInstalled(): Boolean = try {
        @Suppress("DEPRECATION")
        appContext.packageManager.getPackageInfo(ShizukuGuidance.SHIZUKU_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to query Shizuku package visibility", e)
        false
    }

    override fun pingBinder(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: IllegalStateException) {
        Log.d(TAG, "Shizuku binder ping failed", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "Shizuku binder ping denied", e)
        false
    }

    override fun isPreV11(): Boolean = try {
        Shizuku.isPreV11()
    } catch (e: IllegalStateException) {
        Log.d(TAG, "Shizuku isPreV11 unavailable", e)
        false
    }

    override fun isPermissionGranted(): Boolean = try {
        if (Shizuku.isPreV11()) {
            false
        } else {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }
    } catch (e: IllegalStateException) {
        Log.d(TAG, "Shizuku permission check failed", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "Shizuku permission check denied", e)
        false
    }

    override fun requestPermission(requestCode: Int) {
        try {
            Shizuku.requestPermission(requestCode)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Shizuku requestPermission failed (binder not ready)", e)
        }
    }

    override fun addBinderReceivedListenerSticky(listener: () -> Unit): AutoCloseable {
        val shizukuListener = Shizuku.OnBinderReceivedListener { listener() }
        Shizuku.addBinderReceivedListenerSticky(shizukuListener)
        return AutoCloseable {
            Shizuku.removeBinderReceivedListener(shizukuListener)
        }
    }

    override fun addBinderDeadListener(listener: () -> Unit): AutoCloseable {
        val shizukuListener = Shizuku.OnBinderDeadListener { listener() }
        Shizuku.addBinderDeadListener(shizukuListener)
        return AutoCloseable {
            Shizuku.removeBinderDeadListener(shizukuListener)
        }
    }

    override fun addRequestPermissionResultListener(
        listener: (requestCode: Int, granted: Boolean) -> Unit
    ): AutoCloseable {
        val permListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            listener(requestCode, grantResult == PackageManager.PERMISSION_GRANTED)
        }
        Shizuku.addRequestPermissionResultListener(permListener)
        return AutoCloseable {
            Shizuku.removeRequestPermissionResultListener(permListener)
        }
    }

    override fun bindUserService(
        packageName: String,
        className: String,
        tag: String,
        processNameSuffix: String,
        versionCode: Int,
        debuggable: Boolean,
        daemon: Boolean,
        listener: UserServiceConnectionListener
    ): UserServiceBindingHandle {
        val args = Shizuku.UserServiceArgs(ComponentName(packageName, className))
            .daemon(daemon)
            .tag(tag)
            .processNameSuffix(processNameSuffix)
            .version(versionCode)
            .debuggable(debuggable)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val stub = IServerUserService.Stub.asInterface(service)
                if (stub == null) {
                    listener.onDisconnected()
                } else {
                    listener.onConnected(BinderProxy(stub))
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                listener.onDisconnected()
            }

            override fun onBindingDied(name: ComponentName?) {
                listener.onDisconnected()
            }

            override fun onNullBinding(name: ComponentName?) {
                listener.onDisconnected()
            }
        }

        Shizuku.bindUserService(args, connection)
        return object : UserServiceBindingHandle {
            override fun unbind(remove: Boolean) {
                try {
                    Shizuku.unbindUserService(args, connection, remove)
                } catch (e: IllegalStateException) {
                    Log.d(TAG, "Shizuku unbindUserService ignored", e)
                }
            }
        }
    }

    private class BinderProxy(private val stub: IServerUserService) : ServerUserServiceProxy {
        override fun startServer(
            bindAddress: String,
            port: Int,
            pairingSecret: ByteArray,
            logLevelOrdinal: Int,
            bitrateModeOrdinal: Int,
            sendBufferBytes: Int
        ): Int = stub.startServer(
            bindAddress,
            port,
            pairingSecret,
            logLevelOrdinal,
            bitrateModeOrdinal,
            sendBufferBytes
        )

        override fun stopServer() = stub.stopServer()

        override fun isServerRunning(): Boolean = try {
            stub.isServerRunning()
        } catch (e: RemoteException) {
            Log.d(TAG, "UserService isServerRunning failed", e)
            false
        }

        override fun queryStatusLine(): String = try {
            stub.queryStatusLine().orEmpty()
        } catch (e: RemoteException) {
            Log.d(TAG, "UserService queryStatusLine failed", e)
            STATUS_STOPPED
        }

        override fun getPid(): Int = stub.pid

        override fun getUid(): Int = stub.uid

        override fun destroy() = stub.destroy()
    }

    private companion object {
        private const val TAG = "AndroidShizukuFacade"
        private const val STATUS_STOPPED = "STOPPED"
    }
}
