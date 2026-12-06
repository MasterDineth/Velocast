package com.mastersoft.velocast.server.platform

import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.view.Display
import com.mastersoft.velocast.server.Logger
import com.mastersoft.velocast.server.platform.PlatformApiPolicy.WakeLockSignature
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit

/**
 * Keeps the target device awake while a mirror session is actively streaming and releases the
 * hold cleanly on pause, disconnect, or process exit (`RQ-03`).
 */
interface KeepAwakeController : Closeable {
    val isActive: Boolean
    val fallbackStayOnBaseline: Int?
        get() = null

    fun acquire(): Boolean
    fun release()

    override fun close() = release()
}

internal object WakeLockBinderInvoker {
    internal const val SCREEN_BRIGHT_WAKE_LOCK = 0x0000000a
    internal const val ON_AFTER_RELEASE = 0x20000000
    internal const val STREAM_WAKE_LOCK_FLAGS = SCREEN_BRIGHT_WAKE_LOCK or ON_AFTER_RELEASE
    internal const val WAKE_LOCK_TAG = "VeloCast:StreamKeepAwake"

    private const val ARG_COUNT_6 = 6
    private const val ARG_COUNT_7 = 7
    private const val ARG_COUNT_8 = 8
    private const val IDX_TOKEN = 0
    private const val IDX_FLAGS = 1
    private const val IDX_TAG = 2
    private const val IDX_PKG = 3
    private const val IDX_DISPLAY_ID = 6

    fun acquireWakeLock(
        powerManager: Any,
        lockToken: IBinder,
        flags: Int,
        tag: String,
        callerPackage: String,
        sdkInt: Int
    ): String? {
        val methods = powerManager.javaClass.methods
        var signatureUsed: String? = null
        for (signature in PlatformApiPolicy.wakeLockSignatures(sdkInt)) {
            if (signatureUsed != null) break
            val expectedCount = argCountFor(signature)
            val method = findAcquireMethod(methods, expectedCount)
            if (method != null) {
                val args = buildAcquireArgs(expectedCount, lockToken, flags, tag, callerPackage)
                method.invoke(powerManager, *args)
                signatureUsed = "acquireWakeLock(argCount=$expectedCount)"
            }
        }
        return signatureUsed
    }

    fun releaseWakeLock(powerManager: Any, lockToken: IBinder): Boolean {
        val method = try {
            powerManager.javaClass.getMethod(
                "releaseWakeLock",
                IBinder::class.java,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
        } catch (_: NoSuchMethodException) {
            null
        }
        return if (method != null) {
            method.invoke(powerManager, lockToken, 0)
            true
        } else {
            false
        }
    }

    private fun argCountFor(signature: WakeLockSignature): Int = when (signature) {
        WakeLockSignature.EIGHT_ARG_WITH_CALLBACK -> ARG_COUNT_8
        WakeLockSignature.SEVEN_ARG_WITH_DISPLAY -> ARG_COUNT_7
        WakeLockSignature.SIX_ARG_LEGACY -> ARG_COUNT_6
    }

    private fun findAcquireMethod(methods: Array<Method>, argCount: Int): Method? =
        methods.firstOrNull { method ->
            if (method.name != "acquireWakeLock") {
                false
            } else {
                val pts = method.parameterTypes
                val baseMatch = pts.size == argCount &&
                    IBinder::class.java.isAssignableFrom(pts[IDX_TOKEN]) &&
                    pts[IDX_FLAGS] == Int::class.javaPrimitiveType &&
                    pts[IDX_TAG] == String::class.java &&
                    pts[IDX_PKG] == String::class.java
                val displayMatch = argCount < ARG_COUNT_7 ||
                    pts[IDX_DISPLAY_ID] == Int::class.javaPrimitiveType
                baseMatch && displayMatch
            }
        }?.apply { isAccessible = true }

    private fun buildAcquireArgs(
        argCount: Int,
        lockToken: IBinder,
        flags: Int,
        tag: String,
        callerPackage: String
    ): Array<Any?> = when (argCount) {
        ARG_COUNT_8 -> arrayOf(
            lockToken,
            flags,
            tag,
            callerPackage,
            null,
            null,
            Display.DEFAULT_DISPLAY,
            null
        )

        ARG_COUNT_7 -> arrayOf(
            lockToken,
            flags,
            tag,
            callerPackage,
            null,
            null,
            Display.DEFAULT_DISPLAY
        )

        else -> arrayOf(
            lockToken,
            flags,
            tag,
            callerPackage,
            null,
            null
        )
    }
}

/**
 * Shell/root-compatible keep-awake controller using `IPowerManager.acquireWakeLock` with a local
 * Binder death-linked token, falling back to `Settings.Global.stay_on_while_plugged_in` when the
 * wake-lock Binder call is unavailable or rejected.
 */
internal class AndroidKeepAwakeController(
    private val logger: Logger,
    private val platformContext: PlatformContext = FakeContext(),
    private val sdkInt: Int = Build.VERSION.SDK_INT
) : KeepAwakeController {
    private val lock = Any()
    private val wakeToken: IBinder = Binder()
    private val wifiShim = WifiLowLatencyShim(logger, platformContext, sdkInt)
    private var activePowerManager: Any? = null
    private var usingWakeLock = false
    private var usingStayOnFallback = false
    private var savedStayOnValue: Int? = null

    @Volatile
    override var isActive: Boolean = false
        private set

    override val fallbackStayOnBaseline: Int?
        get() = synchronized(lock) { savedStayOnValue }

    override fun acquire(): Boolean = synchronized(lock) {
        if (isActive) {
            true
        } else if (tryAcquireWakeLockLocked()) {
            usingWakeLock = true
            isActive = true
            wifiShim.acquire()
            true
        } else if (tryEnableStayOnFallbackLocked()) {
            usingStayOnFallback = true
            isActive = true
            wifiShim.acquire()
            true
        } else {
            false
        }
    }

    override fun release() {
        synchronized(lock) {
            wifiShim.release()
            if (!isActive) return
            if (usingWakeLock) {
                releaseWakeLockLocked()
                usingWakeLock = false
            }
            if (usingStayOnFallback) {
                val previous = savedStayOnValue
                if (previous != null) {
                    StayOnSettingsHelper.writeStayOnWhilePluggedIn(previous, logger)
                }
                usingStayOnFallback = false
            }
            isActive = false
        }
    }

    private fun tryAcquireWakeLockLocked(): Boolean {
        val pm = DisplayPowerHandlesResolver.resolvePowerManager() ?: return false
        val identity = ShellIdentity(platformContext.callerUid, platformContext.callerPackage)
        var acquired = false
        for (pkg in PlatformApiPolicy.wakeLockCallerPackages(identity)) {
            if (acquired) break
            try {
                val used = WakeLockBinderInvoker.acquireWakeLock(
                    powerManager = pm,
                    lockToken = wakeToken,
                    flags = WakeLockBinderInvoker.STREAM_WAKE_LOCK_FLAGS,
                    tag = WakeLockBinderInvoker.WAKE_LOCK_TAG,
                    callerPackage = pkg,
                    sdkInt = sdkInt
                )
                if (used != null) {
                    activePowerManager = pm
                    logger.info(TAG, "Acquired stream keep-awake via IPowerManager.$used ($pkg)")
                    acquired = true
                }
            } catch (e: InvocationTargetException) {
                logger.debug(
                    TAG,
                    "IPowerManager.acquireWakeLock($pkg) rejected",
                    e.targetException ?: e
                )
            } catch (e: ReflectiveOperationException) {
                logger.debug(TAG, "IPowerManager.acquireWakeLock($pkg) unavailable", e)
            } catch (e: SecurityException) {
                logger.debug(TAG, "IPowerManager.acquireWakeLock($pkg) denied", e)
            }
        }
        return acquired
    }

    private fun releaseWakeLockLocked() {
        val pm = activePowerManager ?: return
        activePowerManager = null
        try {
            WakeLockBinderInvoker.releaseWakeLock(pm, wakeToken)
            logger.info(TAG, "Released stream keep-awake wake lock")
        } catch (e: InvocationTargetException) {
            logger.warn(TAG, "releaseWakeLock failed", e.targetException ?: e)
        } catch (e: ReflectiveOperationException) {
            logger.warn(TAG, "releaseWakeLock unavailable", e)
        } catch (e: SecurityException) {
            logger.warn(TAG, "releaseWakeLock denied", e)
        }
    }

    private fun tryEnableStayOnFallbackLocked(): Boolean {
        val baseline = StayOnSettingsHelper.readStayOnWhilePluggedIn(logger) ?: 0
        val wrote = StayOnSettingsHelper.writeStayOnWhilePluggedIn(
            STAY_ON_ALL_PLUGGED_TYPES,
            logger
        )
        if (wrote) {
            savedStayOnValue = baseline
            logger.info(
                TAG,
                "Enabled stay_on_while_plugged_in=$STAY_ON_ALL_PLUGGED_TYPES (baseline=$baseline)"
            )
        }
        return wrote
    }

    private companion object {
        const val TAG = "KeepAwakeShim"
        const val STAY_ON_ALL_PLUGGED_TYPES = 7
    }
}

internal object StayOnSettingsHelper {
    private const val TAG = "KeepAwakeShim"
    private const val SETTINGS_BIN = "/system/bin/settings"
    private const val KEY_STAY_ON = "stay_on_while_plugged_in"
    private const val COMMAND_TIMEOUT_MS = 1_500L

    fun readStayOnWhilePluggedIn(logger: Logger): Int? = try {
        val proc = ProcessBuilder(SETTINGS_BIN, "get", "global", KEY_STAY_ON).start()
        val line = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readLine() }
        if (!proc.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            proc.destroyForcibly()
            null
        } else {
            line?.trim()?.toIntOrNull()
        }
    } catch (e: IOException) {
        logger.debug(TAG, "settings get $KEY_STAY_ON failed", e)
        null
    } catch (e: SecurityException) {
        logger.debug(TAG, "settings get $KEY_STAY_ON denied", e)
        null
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        logger.debug(TAG, "settings get $KEY_STAY_ON interrupted", e)
        null
    }

    fun writeStayOnWhilePluggedIn(value: Int, logger: Logger): Boolean = try {
        val proc = ProcessBuilder(
            SETTINGS_BIN,
            "put",
            "global",
            KEY_STAY_ON,
            value.coerceAtLeast(0).toString()
        ).start()
        if (!proc.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            proc.destroyForcibly()
            false
        } else {
            proc.exitValue() == 0
        }
    } catch (e: IOException) {
        logger.warn(TAG, "settings put $KEY_STAY_ON=$value failed", e)
        false
    } catch (e: SecurityException) {
        logger.warn(TAG, "settings put $KEY_STAY_ON=$value denied", e)
        false
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        logger.warn(TAG, "settings put $KEY_STAY_ON=$value interrupted", e)
        false
    }
}
