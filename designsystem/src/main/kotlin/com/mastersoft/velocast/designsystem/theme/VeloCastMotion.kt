@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * Motion tokens that collapse transition durations to 0 ms when the system
 * reduce-motion setting (`ANIMATOR_DURATION_SCALE <= 0f`) is enabled.
 */
@Immutable
data class VeloCastMotion(
    val reduceMotion: Boolean,
    val shortDurationMs: Int,
    val mediumDurationMs: Int,
    val longDurationMs: Int
) {
    companion object {
        val Standard = VeloCastMotion(
            reduceMotion = false,
            shortDurationMs = 150,
            mediumDurationMs = 250,
            longDurationMs = 400
        )

        val Reduced = VeloCastMotion(
            reduceMotion = true,
            shortDurationMs = 0,
            mediumDurationMs = 0,
            longDurationMs = 0
        )

        fun forReduceMotion(reduceMotion: Boolean): VeloCastMotion =
            if (reduceMotion) Reduced else Standard
    }
}

val LocalVeloCastMotion = staticCompositionLocalOf { VeloCastMotion.Standard }

/**
 * Reads `Settings.Global.ANIMATOR_DURATION_SCALE` from [context] unless overridden.
 */
internal fun isSystemReduceMotionEnabled(context: Context): Boolean {
    val scale = Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f
    )
    return scale <= 0f
}

@Composable
fun rememberVeloCastMotion(reduceMotionOverride: Boolean? = null): VeloCastMotion {
    val context = LocalContext.current
    return remember(context, reduceMotionOverride) {
        val reduced = reduceMotionOverride ?: isSystemReduceMotionEnabled(context)
        VeloCastMotion.forReduceMotion(reduced)
    }
}
