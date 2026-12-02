package com.mastersoft.velocast.server.platform

import android.os.IBinder
import com.mastersoft.velocast.server.Logger
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.TimeUnit

/**
 * Abstraction over keyguard lock detection on the target device (`RQ-04`).
 */
interface KeyguardBackend {
    val isSupported: Boolean
    fun isKeyguardLocked(): Boolean
}

internal object KeyguardBinderInvoker {
    fun isKeyguardLocked(windowManager: Any): Boolean? = try {
        val method = windowManager.javaClass.getMethod("isKeyguardLocked")
            .apply { isAccessible = true }
        method.invoke(windowManager) as? Boolean
    } catch (_: NoSuchMethodException) {
        null
    }
}

/**
 * Detects whether the Android keyguard is currently locked without needing an application
 * `Context`, querying `IWindowManager.isKeyguardLocked()` over Binder first and falling back to
 * `dumpsys window policy` if the method is unavailable on an OEM build.
 */
internal class ReflectionKeyguardBackend(private val logger: Logger) : KeyguardBackend {
    private val windowManager: Any? = resolveWindowManager(logger)

    override val isSupported: Boolean
        get() = windowManager != null

    override fun isKeyguardLocked(): Boolean {
        val wm = windowManager
        val binderResult = if (wm != null) queryViaBinder(wm) else null
        return binderResult ?: queryViaDumpsysPolicy()
    }

    private fun queryViaBinder(wm: Any): Boolean? = try {
        KeyguardBinderInvoker.isKeyguardLocked(wm)
    } catch (e: InvocationTargetException) {
        logger.debug(TAG, "IWindowManager.isKeyguardLocked failed", e.targetException ?: e)
        null
    } catch (e: ReflectiveOperationException) {
        logger.debug(TAG, "IWindowManager.isKeyguardLocked unavailable", e)
        null
    } catch (e: SecurityException) {
        logger.debug(TAG, "IWindowManager.isKeyguardLocked denied", e)
        null
    }

    private fun queryViaDumpsysPolicy(): Boolean = try {
        val proc = ProcessBuilder(DUMPSYS_BIN, "window", "policy").start()
        val output = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
        if (!proc.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            proc.destroyForcibly()
            false
        } else {
            parseKeyguardLockedFromDumpsys(output)
        }
    } catch (e: IOException) {
        logger.debug(TAG, "dumpsys window policy failed", e)
        false
    } catch (e: SecurityException) {
        logger.debug(TAG, "dumpsys window policy denied", e)
        false
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        logger.debug(TAG, "dumpsys window policy interrupted", e)
        false
    }

    companion object {
        private const val TAG = "KeyguardShim"
        private const val DUMPSYS_BIN = "/system/bin/dumpsys"
        private const val COMMAND_TIMEOUT_MS = 1_500L

        internal fun parseKeyguardLockedFromDumpsys(output: String): Boolean =
            output.contains("isStatusBarKeyguard=true") ||
                output.contains("mIsShowing=true") ||
                output.contains("mShowingLockscreen=true") ||
                output.contains("showing=true")

        private fun resolveWindowManager(logger: Logger): Any? = try {
            val smClass = Class.forName("android.os.ServiceManager")
            val binder = smClass.getDeclaredMethod("getService", String::class.java)
                .apply { isAccessible = true }
                .invoke(null, "window") as? IBinder
            if (binder == null) {
                null
            } else {
                val stubClass = Class.forName("android.view.IWindowManager\$Stub")
                stubClass.getDeclaredMethod("asInterface", IBinder::class.java)
                    .apply { isAccessible = true }
                    .invoke(null, binder)
            }
        } catch (e: ReflectiveOperationException) {
            logger.debug(TAG, "IWindowManager lookup failed", e)
            null
        } catch (e: SecurityException) {
            logger.debug(TAG, "IWindowManager lookup denied", e)
            null
        }
    }
}
