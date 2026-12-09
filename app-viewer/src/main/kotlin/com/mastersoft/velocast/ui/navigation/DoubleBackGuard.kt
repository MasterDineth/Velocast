package com.mastersoft.velocast.ui.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics

internal const val DOUBLE_BACK_EXIT_WINDOW_MS = 2_000L

/**
 * Stateful 2-second double-back confirmation guard shared by the root navigation screen
 * and the Mirror Viewer screen.
 */
internal class DoubleBackGuard(
    private val windowMs: Long = DOUBLE_BACK_EXIT_WINDOW_MS,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime
) {
    private var lastBackPressMs: Long = Long.MIN_VALUE

    /**
     * Records a system back press. Returns `true` when pressed a second time within [windowMs]
     * (caller should exit or disconnect), or `false` on the first press (caller should show a hint).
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

@Composable
internal fun DoubleBackHandler(
    hintMessage: String,
    nowMs: () -> Long,
    onShowMessage: (String) -> Unit,
    onConfirmed: () -> Unit,
    enabled: Boolean = true
) {
    val haptics = rememberVeloCastHaptics()
    val backGuard = remember(nowMs) { DoubleBackGuard(nowMs = nowMs) }
    BackHandler(enabled = enabled) {
        if (backGuard.onBackPressed()) {
            onConfirmed()
        } else {
            haptics.tick()
            onShowMessage(hintMessage)
        }
    }
}
