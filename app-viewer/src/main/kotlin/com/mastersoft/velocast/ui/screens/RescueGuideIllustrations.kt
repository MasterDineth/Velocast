package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private val IllustrationSize = 56.dp
private const val STROKE_DP = 2.5f
private const val PHONE_CORNER_DP = 6f
private const val MOUSE_CORNER_DP = 10f

private const val STEP_PLUG_OTG = 0
private const val STEP_POINTER = 1
private const val STEP_TOGGLE = 2

private const val R_08 = 0.08f
private const val R_10 = 0.10f
private const val R_12 = 0.12f
private const val R_14 = 0.14f
private const val R_16 = 0.16f
private const val R_18 = 0.18f
private const val R_22 = 0.22f
private const val R_28 = 0.28f
private const val R_32 = 0.32f
private const val R_34 = 0.34f
private const val R_36 = 0.36f
private const val R_44 = 0.44f
private const val R_45 = 0.45f
private const val R_48 = 0.48f
private const val R_50 = 0.50f
private const val R_52 = 0.52f
private const val R_56 = 0.56f
private const val R_60 = 0.60f
private const val R_62 = 0.62f
private const val R_64 = 0.64f
private const val R_66 = 0.66f
private const val R_68 = 0.68f
private const val R_76 = 0.76f

/** Decorative theme-token illustration for each OTG-mouse walk-through step. */
@Composable
internal fun OtgStepIllustration(stepIndex: Int, modifier: Modifier = Modifier) {
    val palette = OtgIllustrationPalette(
        primary = MaterialTheme.colorScheme.primary,
        secondary = MaterialTheme.colorScheme.secondary,
        success = VeloCastTheme.colors.success,
        surfaceVariant = MaterialTheme.colorScheme.surfaceContainerHighest,
        onSurface = MaterialTheme.colorScheme.onSurface
    )

    Canvas(
        modifier = modifier
            .size(IllustrationSize)
            .clearAndSetSemantics {}
    ) {
        val stroke = Stroke(width = STROKE_DP * density)
        when (stepIndex) {
            STEP_PLUG_OTG -> drawOtgPlugStep(palette, stroke)
            STEP_POINTER -> drawMousePointerStep(palette, stroke)
            STEP_TOGGLE -> drawDebuggingToggleStep(palette, stroke)
            else -> drawUsbCableSwapStep(palette, stroke)
        }
    }
}

private data class OtgIllustrationPalette(
    val primary: Color,
    val secondary: Color,
    val success: Color,
    val surfaceVariant: Color,
    val onSurface: Color
)

private fun DrawScope.drawOtgPlugStep(palette: OtgIllustrationPalette, stroke: Stroke) {
    val phoneTopLeft = Offset(size.width * R_10, size.height * R_14)
    val phoneSize = Size(size.width * R_34, size.height * R_64)
    val phoneCorner = CornerRadius(PHONE_CORNER_DP * density)
    drawRoundRect(palette.surfaceVariant, phoneTopLeft, phoneSize, phoneCorner)
    drawRoundRect(palette.primary, phoneTopLeft, phoneSize, phoneCorner, style = stroke)
    drawLine(
        color = palette.secondary,
        start = Offset(size.width * R_44, size.height * R_48),
        end = Offset(size.width * R_62, size.height * R_48),
        strokeWidth = STROKE_DP * density
    )
    drawRoundRect(
        color = palette.secondary,
        topLeft = Offset(size.width * R_62, size.height * R_28),
        size = Size(size.width * R_28, size.height * R_44),
        cornerRadius = CornerRadius(MOUSE_CORNER_DP * density),
        style = stroke
    )
}

private fun DrawScope.drawMousePointerStep(palette: OtgIllustrationPalette, stroke: Stroke) {
    val topLeft = Offset(size.width * R_22, size.height * R_12)
    val boxSize = Size(size.width * R_52, size.height * R_76)
    val corner = CornerRadius(PHONE_CORNER_DP * density)
    drawRoundRect(palette.surfaceVariant, topLeft, boxSize, corner)
    drawRoundRect(palette.primary, topLeft, boxSize, corner, style = stroke)
    val pointer = Path().apply {
        moveTo(size.width * R_45, size.height * R_36)
        lineTo(size.width * R_45, size.height * R_64)
        lineTo(size.width * R_56, size.height * R_56)
        lineTo(size.width * R_66, size.height * R_60)
        close()
    }
    drawPath(path = pointer, color = palette.onSurface)
}

private fun DrawScope.drawDebuggingToggleStep(palette: OtgIllustrationPalette, stroke: Stroke) {
    val topLeft = Offset(size.width * R_12, size.height * R_32)
    val boxSize = Size(size.width * R_76, size.height * R_36)
    val corner = CornerRadius(size.height * R_18)
    drawRoundRect(palette.surfaceVariant, topLeft, boxSize, corner)
    drawRoundRect(palette.success, topLeft, boxSize, corner, style = stroke)
    drawCircle(
        color = palette.success,
        radius = size.height * R_12,
        center = Offset(size.width * R_68, size.height * R_50)
    )
}

private fun DrawScope.drawUsbCableSwapStep(palette: OtgIllustrationPalette, stroke: Stroke) {
    val leftTop = Offset(size.width * R_08, size.height * R_16)
    val rightTop = Offset(size.width * R_64, size.height * R_16)
    val phoneSize = Size(size.width * R_28, size.height * R_56)
    val corner = CornerRadius(PHONE_CORNER_DP * density)
    drawRoundRect(palette.surfaceVariant, leftTop, phoneSize, corner)
    drawRoundRect(palette.primary, leftTop, phoneSize, corner, style = stroke)
    drawRoundRect(palette.surfaceVariant, rightTop, phoneSize, corner)
    drawRoundRect(palette.success, rightTop, phoneSize, corner, style = stroke)
    drawLine(
        color = palette.secondary,
        start = Offset(size.width * R_36, size.height * R_44),
        end = Offset(size.width * R_64, size.height * R_44),
        strokeWidth = STROKE_DP * density
    )
}
