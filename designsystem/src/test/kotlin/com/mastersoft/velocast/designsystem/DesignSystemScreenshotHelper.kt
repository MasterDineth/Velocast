@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

internal fun captureFourConfigurations(
    composeRule: ComposeContentTestRule,
    componentName: String,
    content: @Composable () -> Unit
) {
    var activeVariant by mutableStateOf(FourConfigurations.first())
    composeRule.setContent {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(
                density = baseDensity.density,
                fontScale = activeVariant.fontScale
            )
        ) {
            VeloCastTheme(darkTheme = activeVariant.darkTheme, reduceMotion = true) {
                Surface(modifier = Modifier.width(activeVariant.widthDp)) {
                    Box(modifier = Modifier.padding(Spacing.md)) {
                        content()
                    }
                }
            }
        }
    }

    FourConfigurations.forEach { variant ->
        activeVariant = variant
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/${componentName}_${variant.suffix}.png"
        )
    }
}
