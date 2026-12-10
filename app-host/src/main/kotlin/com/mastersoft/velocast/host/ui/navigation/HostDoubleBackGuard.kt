package com.mastersoft.velocast.host.ui.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock

internal const val HOST_DOUBLE_BACK_EXIT_WINDOW_MS = 2_000L

/**
 * Stateful 2-second double-back confirmation guard for the root top-level host destination.
 */
internal class HostDoubleBackGuard(
    private val windowMs: Long = HOST_DOUBLE_BACK_EXIT_WINDOW_MS,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime
) {
    private var lastBackPressMs: Long = Long.MIN_VALUE

    /**
     * Records a system back press. Returns `true` when pressed a second time within [windowMs]
     * (caller should exit), or `false` on the first press (caller should show a hint).
     */
    fun onBackPressed(): Boolean {
        val now = nowMs()
        val confirmed = lastBackPressMs != Long.MIN_VALUE && (now - lastBackPressMs) <= windowMs
        lastBackPressMs = if (confirmed) Long.MIN_VALUE else now
        return confirmed
    }
}

internal tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
