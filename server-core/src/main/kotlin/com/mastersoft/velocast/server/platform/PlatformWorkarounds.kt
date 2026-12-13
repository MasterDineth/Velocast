package com.mastersoft.velocast.server.platform

import android.annotation.TargetApi
import android.content.AttributionSource
import android.content.Context
import android.os.Build
import com.mastersoft.velocast.server.Logger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Defensive hidden-API bootstrap for headless `app_process` execution (`com.android.shell`).
 *
 * Ensures `ActivityThread` is initialized and exposes its system [Context] so Android 11–16
 * services such as `AudioRecord` and `AudioPolicyService` have a valid process context while
 * remaining a safe no-op in JVM unit tests.
 */
object PlatformWorkarounds {
    private const val TAG = "PlatformWorkarounds"
    private const val ACTIVITY_THREAD_CLASS = "android.app.ActivityThread"

    private val cachedSystemContext = AtomicReference<Context?>(null)
    private val attempted = AtomicBoolean(false)

    /**
     * Reflectively initializes `ActivityThread` via `systemMain()` when `currentActivityThread()`
     * is null, then caches `getSystemContext()`.
     */
    @Suppress("TooGenericExceptionCaught")
    fun bootstrapActivityThread(logger: Logger? = null): Context? {
        val existing = cachedSystemContext.get()
        return when {
            existing != null -> existing

            Build.VERSION.SDK_INT <= 0 -> null

            else -> {
                attempted.set(true)
                try {
                    val context = obtainSystemContext()
                    if (context != null) {
                        cachedSystemContext.compareAndSet(null, context)
                        logger?.debug(TAG, "Bootstrapped ActivityThread system context")
                    }
                    cachedSystemContext.get()
                } catch (e: ReflectiveOperationException) {
                    logger?.warn(TAG, "ActivityThread bootstrap reflection failed", e)
                    null
                } catch (e: LinkageError) {
                    logger?.warn(TAG, "ActivityThread bootstrap linkage failed", e)
                    null
                } catch (e: RuntimeException) {
                    logger?.warn(TAG, "ActivityThread bootstrap failed", e)
                    null
                }
            }
        }
    }

    /** Returns the cached `ActivityThread` system [Context], or `null` when unavailable. */
    fun systemContextOrNull(): Context? = cachedSystemContext.get()

    /**
     * Returns the cached system [Context], attempting one lazy bootstrap on Android devices when
     * `Main.main()` was not the entry point (for example Shizuku `UserService`).
     */
    internal fun resolveSystemContext(): Context? = cachedSystemContext.get() ?: when {
        Build.VERSION.SDK_INT <= 0 -> null
        attempted.get() -> null
        else -> bootstrapActivityThread()
    }

    @TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    internal fun applyAttributionDeviceId(builder: AttributionSource.Builder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            builder.setDeviceId(Context.DEVICE_ID_DEFAULT)
        } else {
            try {
                val method = AttributionSource.Builder::class.java.getMethod(
                    "setDeviceId",
                    Int::class.javaPrimitiveType
                )
                method.invoke(builder, Context.DEVICE_ID_DEFAULT)
            } catch (_: ReflectiveOperationException) {
                // Optional hidden setter on Android 14 (API 34).
            }
        }
    }

    private fun obtainSystemContext(): Context? {
        val activityThreadClass = Class.forName(ACTIVITY_THREAD_CLASS)
        val currentMethod = activityThreadClass.getDeclaredMethod("currentActivityThread")
        currentMethod.isAccessible = true
        val activityThread = currentMethod.invoke(null) ?: run {
            val systemMain = activityThreadClass.getDeclaredMethod("systemMain")
            systemMain.isAccessible = true
            systemMain.invoke(null)
        }
        return if (activityThread == null) {
            null
        } else {
            val getSystemContext = activityThreadClass.getDeclaredMethod("getSystemContext")
            getSystemContext.isAccessible = true
            getSystemContext.invoke(activityThread) as? Context
        }
    }
}
