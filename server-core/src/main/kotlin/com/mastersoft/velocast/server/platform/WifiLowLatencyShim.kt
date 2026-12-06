package com.mastersoft.velocast.server.platform

import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.WorkSource
import com.mastersoft.velocast.server.Logger
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Best-effort `IWifiManager` low-latency Wi-Fi lock shim for headless `:server-core` sessions
 * (`uid 2000` / `uid 0`), keeping the old phone's Wi-Fi radio out of power-save sleep while
 * streaming and releasing cleanly on pause or teardown (`S15`).
 */
internal class WifiLowLatencyShim(
    private val logger: Logger,
    private val platformContext: PlatformContext = FakeContext(),
    private val sdkInt: Int = Build.VERSION.SDK_INT
) {
    private val lock = Any()
    private val token: IBinder = Binder()
    private var activeWifiManager: Any? = null

    fun acquire(): Boolean {
        synchronized(lock) {
            if (activeWifiManager != null) return true
            val manager = resolveWifiManager()
            val mode = if (sdkInt >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            val acquired = manager != null && tryInvokeAcquire(manager, mode)
            if (acquired) {
                activeWifiManager = manager
                logger.info(TAG, "Acquired server Wi-Fi low-latency lock (mode=$mode)")
            }
            return acquired
        }
    }

    fun release() {
        synchronized(lock) {
            val manager = activeWifiManager ?: return
            activeWifiManager = null
            try {
                val method = manager.javaClass.getMethod("releaseWifiLock", IBinder::class.java)
                    .apply { isAccessible = true }
                method.invoke(manager, token)
                logger.info(TAG, "Released server Wi-Fi low-latency lock")
            } catch (e: InvocationTargetException) {
                logger.debug(TAG, "releaseWifiLock failed", e.targetException ?: e)
            } catch (e: ReflectiveOperationException) {
                logger.debug(TAG, "releaseWifiLock unavailable", e)
            } catch (e: SecurityException) {
                logger.debug(TAG, "releaseWifiLock denied", e)
            }
        }
    }

    private fun tryInvokeAcquire(manager: Any, mode: Int): Boolean {
        val methods = manager.javaClass.methods
        val fiveArg = findAcquireMethod(methods, FIVE_ARGS)
        if (fiveArg != null) {
            val result = invokeSafely(
                fiveArg,
                manager,
                arrayOf(token, mode, LOCK_TAG, null, platformContext.callerPackage)
            )
            if (result) return true
        }
        val fourArg = findAcquireMethod(methods, FOUR_ARGS)
        return fourArg != null &&
            invokeSafely(fourArg, manager, arrayOf(token, mode, LOCK_TAG, null))
    }

    private fun findAcquireMethod(methods: Array<Method>, argCount: Int): Method? =
        methods.firstOrNull { method ->
            if (method.name != "acquireWifiLock") {
                false
            } else {
                val pts = method.parameterTypes
                val baseOk = pts.size == argCount &&
                    IBinder::class.java.isAssignableFrom(pts[0]) &&
                    pts[1] == Int::class.javaPrimitiveType &&
                    pts[2] == String::class.java &&
                    WorkSource::class.java.isAssignableFrom(pts[3])
                val pkgOk = argCount == FOUR_ARGS || pts[4] == String::class.java
                baseOk && pkgOk
            }
        }?.apply { isAccessible = true }

    private fun invokeSafely(method: Method, target: Any, args: Array<Any?>): Boolean = try {
        (method.invoke(target, *args) as? Boolean) ?: true
    } catch (e: InvocationTargetException) {
        logger.debug(TAG, "acquireWifiLock rejected", e.targetException ?: e)
        false
    } catch (e: ReflectiveOperationException) {
        logger.debug(TAG, "acquireWifiLock unavailable", e)
        false
    } catch (e: SecurityException) {
        logger.debug(TAG, "acquireWifiLock denied", e)
        false
    }

    private fun resolveWifiManager(): Any? = try {
        val smClass = Class.forName("android.os.ServiceManager")
        val binder = smClass.getMethod("getService", String::class.java)
            .invoke(null, "wifi") as? IBinder
            ?: return null
        val stubClass = Class.forName("android.net.wifi.IWifiManager\$Stub")
        stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
    } catch (e: ReflectiveOperationException) {
        logger.debug(TAG, "IWifiManager unavailable", e)
        null
    } catch (e: SecurityException) {
        logger.debug(TAG, "IWifiManager service lookup denied", e)
        null
    }

    private companion object {
        const val TAG = "WifiLowLatencyShim"
        const val LOCK_TAG = "VeloCast:ServerWifiLowLatency"
        const val FOUR_ARGS = 4
        const val FIVE_ARGS = 5
    }
}
