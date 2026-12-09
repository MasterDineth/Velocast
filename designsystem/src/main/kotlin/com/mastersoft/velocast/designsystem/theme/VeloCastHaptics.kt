package com.mastersoft.velocast.designsystem.theme

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * Lightweight haptic feedback helper backed by [LocalView] and API-guarded
 * [HapticFeedbackConstants].
 */
@Immutable
class VeloCastHaptics(private val view: View) {
    /** Crisp tick for navigation tabs, segmented switches, chips, toggles, and checkboxes. */
    fun tick() {
        view.performHapticFeedback(tickHapticConstant(Build.VERSION.SDK_INT))
    }

    /** Confirmation pulse for primary CTAs (`Connect`, `Load files`, `Copy / Save`, `Refresh`). */
    fun confirm() {
        view.performHapticFeedback(confirmHapticConstant(Build.VERSION.SDK_INT))
    }

    /** Long-press feedback for opening previews such as the Gallery Lightbox. */
    fun longPress() {
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    /** Reject/cancel pulse for Discard, Cancel transfer, or error feedback. */
    fun reject() {
        view.performHapticFeedback(rejectHapticConstant(Build.VERSION.SDK_INT))
    }
}

/** Remembers a [VeloCastHaptics] instance bound to `LocalView.current`. */
@Composable
fun rememberVeloCastHaptics(): VeloCastHaptics {
    val view = LocalView.current
    return remember(view) { VeloCastHaptics(view) }
}

internal fun tickHapticConstant(sdkInt: Int): Int =
    if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        HapticFeedbackConstants.SEGMENT_TICK
    } else {
        HapticFeedbackConstants.CLOCK_TICK
    }

internal fun confirmHapticConstant(sdkInt: Int): Int = if (sdkInt >= Build.VERSION_CODES.R) {
    HapticFeedbackConstants.CONFIRM
} else {
    HapticFeedbackConstants.CONTEXT_CLICK
}

internal fun rejectHapticConstant(sdkInt: Int): Int = if (sdkInt >= Build.VERSION_CODES.R) {
    HapticFeedbackConstants.REJECT
} else {
    HapticFeedbackConstants.LONG_PRESS
}
