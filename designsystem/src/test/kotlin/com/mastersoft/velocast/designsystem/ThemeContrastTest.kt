@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mastersoft.velocast.designsystem.theme.DarkVeloCastColorScheme
import com.mastersoft.velocast.designsystem.theme.DarkVeloCastSemanticColors
import com.mastersoft.velocast.designsystem.theme.LightVeloCastColorScheme
import com.mastersoft.velocast.designsystem.theme.LightVeloCastSemanticColors
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastMotion
import com.mastersoft.velocast.designsystem.theme.VeloCastShapes
import com.mastersoft.velocast.designsystem.theme.VeloCastTypography
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val WCAG_AA_NORMAL_TEXT_CONTRAST = 4.5

class ThemeContrastTest {
    @Test
    fun lightColorSchemeMeetsWcagAaContrast() {
        val scheme = LightVeloCastColorScheme
        val pairs = listOf(
            "primary" to (scheme.onPrimary to scheme.primary),
            "secondary" to (scheme.onSecondary to scheme.secondary),
            "tertiary" to (scheme.onTertiary to scheme.tertiary),
            "error" to (scheme.onError to scheme.error),
            "surface" to (scheme.onSurface to scheme.surface),
            "surfaceVariant" to (scheme.onSurfaceVariant to scheme.surface),
            "surfaceVariantOnVariant" to (scheme.onSurfaceVariant to scheme.surfaceVariant),
            "primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
            "secondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
            "errorContainer" to (scheme.onErrorContainer to scheme.errorContainer)
        )
        assertAllContrastPairs(pairs)
    }

    @Test
    fun darkColorSchemeMeetsWcagAaContrast() {
        val scheme = DarkVeloCastColorScheme
        val pairs = listOf(
            "primary" to (scheme.onPrimary to scheme.primary),
            "secondary" to (scheme.onSecondary to scheme.secondary),
            "tertiary" to (scheme.onTertiary to scheme.tertiary),
            "error" to (scheme.onError to scheme.error),
            "surface" to (scheme.onSurface to scheme.surface),
            "surfaceVariant" to (scheme.onSurfaceVariant to scheme.surface),
            "surfaceVariantOnVariant" to (scheme.onSurfaceVariant to scheme.surfaceVariant),
            "primaryContainer" to (scheme.onPrimaryContainer to scheme.primaryContainer),
            "secondaryContainer" to (scheme.onSecondaryContainer to scheme.secondaryContainer),
            "errorContainer" to (scheme.onErrorContainer to scheme.errorContainer)
        )
        assertAllContrastPairs(pairs)
    }

    @Test
    fun semanticColorsMeetWcagAaContrast() {
        listOf(
            "light" to LightVeloCastSemanticColors,
            "dark" to DarkVeloCastSemanticColors
        ).forEach { (mode, semantic) ->
            val pairs = listOf(
                "$mode.success" to (semantic.onSuccess to semantic.success),
                "$mode.successContainer" to
                    (semantic.onSuccessContainer to semantic.successContainer),
                "$mode.warning" to (semantic.onWarning to semantic.warning),
                "$mode.warningContainer" to
                    (semantic.onWarningContainer to semantic.warningContainer),
                "$mode.info" to (semantic.onInfo to semantic.info),
                "$mode.infoContainer" to (semantic.onInfoContainer to semantic.infoContainer)
            )
            assertAllContrastPairs(pairs)
        }
    }

    @Test
    fun spacingAndTokensMatchSpec() {
        val spacings = listOf(
            Spacing.none,
            Spacing.xxs,
            Spacing.xs,
            Spacing.sm,
            Spacing.md,
            Spacing.lg,
            Spacing.xl,
            Spacing.xxl,
            Spacing.xxxl,
            Spacing.minTouchTarget
        )
        spacings.forEach { dp ->
            assertEquals("$dp must lie on the 4 dp grid", 0f, dp.value % 4f)
        }
        assertEquals(48.dp, Spacing.minTouchTarget)
        assertEquals(24.sp, VeloCastTypography.headlineMedium.fontSize)
        assertEquals(32.sp, VeloCastTypography.headlineMedium.lineHeight)
        assertEquals(20.sp, VeloCastTypography.titleLarge.fontSize)
        assertEquals(28.sp, VeloCastTypography.titleLarge.lineHeight)
        assertEquals(16.sp, VeloCastTypography.bodyLarge.fontSize)
        assertEquals(24.sp, VeloCastTypography.bodyLarge.lineHeight)
        assertEquals(12.sp, VeloCastTypography.labelMedium.fontSize)
        assertEquals(16.sp, VeloCastTypography.labelMedium.lineHeight)
        assertEquals(
            androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            VeloCastShapes.small
        )
        assertEquals(
            androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            VeloCastShapes.medium
        )
        assertEquals(
            androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            VeloCastShapes.large
        )
        assertEquals(
            androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            VeloCastShapes.extraLarge
        )
    }

    @Test
    fun motionRespectsReduceMotionSetting() {
        val reduced = VeloCastMotion.forReduceMotion(true)
        assertTrue(reduced.reduceMotion)
        assertEquals(0, reduced.shortDurationMs)
        assertEquals(0, reduced.mediumDurationMs)
        assertEquals(0, reduced.longDurationMs)

        val standard = VeloCastMotion.forReduceMotion(false)
        assertTrue(!standard.reduceMotion)
        assertTrue(standard.shortDurationMs > 0)
        assertTrue(standard.mediumDurationMs > standard.shortDurationMs)
        assertTrue(standard.longDurationMs > standard.mediumDurationMs)
    }

    private fun assertAllContrastPairs(pairs: List<Pair<String, Pair<Color, Color>>>) {
        pairs.forEach { (name, pair) ->
            val ratio = contrastRatio(pair.first, pair.second)
            assertTrue(
                "Contrast ratio for $name was $ratio, expected >= $WCAG_AA_NORMAL_TEXT_CONTRAST",
                ratio >= WCAG_AA_NORMAL_TEXT_CONTRAST
            )
        }
    }

    private fun contrastRatio(foreground: Color, background: Color): Double {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        val r = linearize(color.red.toDouble())
        val g = linearize(color.green.toDouble())
        val b = linearize(color.blue.toDouble())
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun linearize(channel: Double): Double =
        if (channel <= 0.03928) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
}
