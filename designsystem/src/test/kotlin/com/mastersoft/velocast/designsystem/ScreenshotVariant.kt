@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class ScreenshotVariant(
    val suffix: String,
    val darkTheme: Boolean,
    val fontScale: Float,
    val widthDp: Dp
)

internal val FourConfigurations = listOf(
    ScreenshotVariant(suffix = "light", darkTheme = false, fontScale = 1.0f, widthDp = 412.dp),
    ScreenshotVariant(suffix = "dark", darkTheme = true, fontScale = 1.0f, widthDp = 412.dp),
    ScreenshotVariant(suffix = "font200", darkTheme = false, fontScale = 2.0f, widthDp = 412.dp),
    ScreenshotVariant(suffix = "w360", darkTheme = false, fontScale = 1.0f, widthDp = 360.dp)
)
