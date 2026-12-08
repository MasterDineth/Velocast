package com.mastersoft.velocast.designsystem.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext

/**
 * Shared Material 3 theme for both `:app-viewer` and `:app-host`.
 *
 * @param darkTheme Whether dark theme tokens are active.
 * @param dynamicColor Whether Material You dynamic colour is enabled on Android 12+ (`API 31+`);
 * defaults to `true`, falling back to VeloCast's static palette on API 26–30 and Robolectric tests.
 * @param reduceMotion Optional override for motion tokens; defaults to the system
 * `ANIMATOR_DURATION_SCALE` setting.
 */
@Composable
fun VeloCastTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    reduceMotion: Boolean? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val useDynamicColor = dynamicColor &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
    val colorScheme = when {
        useDynamicColor -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkVeloCastColorScheme

        else -> LightVeloCastColorScheme
    }
    val semanticColors = if (darkTheme) {
        DarkVeloCastSemanticColors
    } else {
        LightVeloCastSemanticColors
    }
    val motion = rememberVeloCastMotion(reduceMotionOverride = reduceMotion)

    CompositionLocalProvider(
        LocalVeloCastColors provides semanticColors,
        LocalVeloCastMotion provides motion
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = VeloCastTypography,
            shapes = VeloCastShapes,
            content = content
        )
    }
}

/**
 * Accessor for VeloCast-specific semantic colour and motion tokens inside [VeloCastTheme].
 */
object VeloCastTheme {
    val colors: VeloCastSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalVeloCastColors.current

    val motion: VeloCastMotion
        @Composable
        @ReadOnlyComposable
        get() = LocalVeloCastMotion.current
}
