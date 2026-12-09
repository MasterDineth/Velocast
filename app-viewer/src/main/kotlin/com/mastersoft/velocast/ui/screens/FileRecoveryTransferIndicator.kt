package com.mastersoft.velocast.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.viewmodel.RecoveryProgressUi
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import kotlin.math.PI
import kotlin.math.sin

private val HeaderIndicatorVisualSize = 36.dp
private val HeaderIndicatorIconSize = 18.dp
private val HeaderRingStrokeWidth = 2.5.dp
private val WavyContainerHeight = 20.dp
private val FlatTrackHeight = 8.dp
private val StopDotDiameter = 6.dp
private val WaveStrokeWidth = 5.dp
private val WaveAmplitude = 4.dp
private val WaveLength = 36.dp
private val WaveStep = 2.dp
private const val TRACK_ALPHA = 0.45f
private const val FULL_SWEEP_DEGREES = 360f
private const val START_ANGLE_TOP = -90f
private const val PERCENT_MAX = 100
private const val WAVE_ANIMATION_MS = 1_100
private const val TWO_PI = (2.0 * PI).toFloat()

/**
 * Compact circular transfer progress indicator placed next to the device picker pill in the
 * top bar whenever a transfer is active, paused, completed, or interrupted (`S18A`).
 */
@Composable
internal fun HeaderTransferProgressButton(
    phase: RecoveryTransferPhase,
    progress: RecoveryProgressUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rawFraction = computeTransferFraction(phase, progress)
    val animSpec = if (VeloCastTheme.motion.reduceMotion) {
        snap()
    } else {
        tween<Float>(durationMillis = VeloCastTheme.motion.mediumDurationMs)
    }
    val fraction by animateFloatAsState(
        targetValue = rawFraction,
        animationSpec = animSpec,
        label = "headerTransferFraction"
    )
    val percent = (rawFraction * PERCENT_MAX).toInt().coerceIn(0, PERCENT_MAX)
    val cd = resolveIndicatorContentDescription(phase, percent)
    val visualSpec = resolveIndicatorVisualSpec(phase)

    Box(
        modifier = modifier
            .size(Spacing.minTouchTarget)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = cd
            },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.size(HeaderIndicatorVisualSize),
            shape = CircleShape,
            color = visualSpec.containerColor
        ) {
            Box(contentAlignment = Alignment.Center) {
                CircularTransferRing(
                    phase = phase,
                    fraction = fraction,
                    ringColor = visualSpec.ringColor,
                    trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = TRACK_ALPHA),
                    modifier = Modifier.fillMaxSize()
                )
                Icon(
                    painter = painterResource(visualSpec.iconRes),
                    contentDescription = null,
                    tint = visualSpec.iconTint,
                    modifier = Modifier.size(HeaderIndicatorIconSize)
                )
            }
        }
    }
}

@Composable
private fun CircularTransferRing(
    phase: RecoveryTransferPhase,
    fraction: Float,
    ringColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokePx = HeaderRingStrokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(size.width - strokePx, size.height - strokePx)
        val topLeft = Offset(inset, inset)
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)

        when (phase) {
            RecoveryTransferPhase.COMPLETED,
            RecoveryTransferPhase.ERROR -> {
                drawArc(
                    color = ringColor,
                    startAngle = START_ANGLE_TOP,
                    sweepAngle = FULL_SWEEP_DEGREES,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke
                )
            }

            else -> {
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = FULL_SWEEP_DEGREES,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke
                )
                if (fraction > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = START_ANGLE_TOP,
                        sweepAngle = FULL_SWEEP_DEGREES * fraction,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = stroke
                    )
                }
            }
        }
    }
}

private data class IndicatorVisualSpec(
    val containerColor: Color,
    val ringColor: Color,
    val iconTint: Color,
    val iconRes: Int
)

@Composable
private fun resolveIndicatorVisualSpec(phase: RecoveryTransferPhase): IndicatorVisualSpec =
    when (phase) {
        RecoveryTransferPhase.COMPLETED -> IndicatorVisualSpec(
            containerColor = VeloCastTheme.colors.successContainer,
            ringColor = VeloCastTheme.colors.success,
            iconTint = VeloCastTheme.colors.success,
            iconRes = VeloCastIcons.Check
        )

        RecoveryTransferPhase.ERROR -> IndicatorVisualSpec(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            ringColor = MaterialTheme.colorScheme.error,
            iconTint = MaterialTheme.colorScheme.error,
            iconRes = VeloCastIcons.Close
        )

        RecoveryTransferPhase.PAUSED -> IndicatorVisualSpec(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ringColor = MaterialTheme.colorScheme.onSurfaceVariant,
            iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
            iconRes = R.drawable.ic_pause
        )

        else -> IndicatorVisualSpec(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ringColor = MaterialTheme.colorScheme.primary,
            iconTint = MaterialTheme.colorScheme.primary,
            iconRes = R.drawable.ic_download
        )
    }

@Composable
private fun resolveIndicatorContentDescription(phase: RecoveryTransferPhase, percent: Int): String =
    when (phase) {
        RecoveryTransferPhase.COMPLETED ->
            stringResource(R.string.file_recovery_transfer_indicator_done_cd)

        RecoveryTransferPhase.ERROR ->
            stringResource(R.string.file_recovery_transfer_indicator_error_cd)

        RecoveryTransferPhase.PAUSED ->
            stringResource(R.string.file_recovery_transfer_indicator_paused_cd, percent)

        else ->
            stringResource(R.string.file_recovery_transfer_indicator_active_cd, percent)
    }

internal fun computeTransferFraction(
    phase: RecoveryTransferPhase,
    progress: RecoveryProgressUi
): Float = when {
    phase == RecoveryTransferPhase.COMPLETED -> 1f

    progress.overallTotalBytes > 0L ->
        (progress.overallBytesTransferred.toFloat() / progress.overallTotalBytes.toFloat())
            .coerceIn(0f, 1f)

    progress.totalFiles > 0 ->
        (progress.completedFiles.toFloat() / progress.totalFiles.toFloat())
            .coerceIn(0f, 1f)

    else -> 0f
}

/**
 * Material 3 Expressive wavy progress indicator for active transfers, morphing cleanly to a
 * flat pill track when paused, completed, interrupted, or when reduced motion is active.
 */
@Composable
internal fun WavyTransferProgressBar(
    fraction: Float,
    phase: RecoveryTransferPhase,
    modifier: Modifier = Modifier
) {
    val clamped = fraction.coerceIn(0f, 1f)
    val isActive = phase == RecoveryTransferPhase.TRANSFERRING
    val animateWave = isActive && !VeloCastTheme.motion.reduceMotion
    val wavePhase = if (animateWave) {
        val transition = rememberInfiniteTransition(label = "wavyTransfer")
        val phaseValue by transition.animateFloat(
            initialValue = 0f,
            targetValue = TWO_PI,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = WAVE_ANIMATION_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "wavePhase"
        )
        phaseValue
    } else {
        0f
    }

    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val activeColor = when (phase) {
        RecoveryTransferPhase.COMPLETED -> VeloCastTheme.colors.success
        RecoveryTransferPhase.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(WavyContainerHeight)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f)
            }
    ) {
        drawInactiveTrackWithStopDot(trackColor, activeColor)
        val fillWidth = size.width * clamped
        if (fillWidth > 0f) {
            if (animateWave) {
                drawWavyActiveFill(fillWidth, wavePhase, activeColor)
            } else {
                drawFlatActiveFill(fillWidth, activeColor)
            }
        }
    }
}

private fun DrawScope.drawInactiveTrackWithStopDot(trackColor: Color, dotColor: Color) {
    val trackHeightPx = FlatTrackHeight.toPx()
    val trackTop = (size.height - trackHeightPx) / 2f
    val corner = CornerRadius(trackHeightPx / 2f, trackHeightPx / 2f)
    drawRoundRect(
        color = trackColor,
        topLeft = Offset(0f, trackTop),
        size = Size(size.width, trackHeightPx),
        cornerRadius = corner
    )
    val dotRadius = StopDotDiameter.toPx() / 2f
    drawCircle(
        color = dotColor,
        radius = dotRadius,
        center = Offset(size.width - dotRadius - 2.dp.toPx(), size.height / 2f)
    )
}

private fun DrawScope.drawFlatActiveFill(fillWidth: Float, activeColor: Color) {
    val trackHeightPx = FlatTrackHeight.toPx()
    val trackTop = (size.height - trackHeightPx) / 2f
    val corner = CornerRadius(trackHeightPx / 2f, trackHeightPx / 2f)
    drawRoundRect(
        color = activeColor,
        topLeft = Offset(0f, trackTop),
        size = Size(fillWidth, trackHeightPx),
        cornerRadius = corner
    )
}

private fun DrawScope.drawWavyActiveFill(fillWidth: Float, wavePhase: Float, activeColor: Color) {
    val strokePx = WaveStrokeWidth.toPx()
    val ampPx = WaveAmplitude.toPx()
    val wavelengthPx = WaveLength.toPx()
    val stepPx = WaveStep.toPx()
    val centerY = size.height / 2f
    val path = Path()
    var x = 0f
    var started = false
    while (x <= fillWidth) {
        val angle = (x / wavelengthPx) * TWO_PI + wavePhase
        val y = centerY + ampPx * sin(angle)
        if (!started) {
            path.moveTo(x, y)
            started = true
        } else {
            path.lineTo(x, y)
        }
        x += stepPx
    }
    clipRect(left = 0f, top = 0f, right = fillWidth, bottom = size.height) {
        drawPath(
            path = path,
            color = activeColor,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
    }
}

/**
 * Wraps a compact visual pill or circular icon button in a >= 48 dp accessible touch target.
 */
@Composable
internal fun TouchTargetPillBox(
    contentDescriptionText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Button,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics {
                this.role = role
                contentDescription = contentDescriptionText
            },
        contentAlignment = contentAlignment
    ) {
        content()
    }
}

@Composable
internal fun HeaderRefreshIconButton(enabled: Boolean, onClick: () -> Unit) {
    val refreshCd = stringResource(R.string.file_recovery_refresh_cd)
    TouchTargetPillBox(
        contentDescriptionText = refreshCd,
        enabled = enabled,
        onClick = onClick
    ) {
        Surface(
            shape = CircleShape,
            color = if (enabled) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
            modifier = Modifier.size(HeaderIndicatorVisualSize)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = null,
                    tint = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(HeaderIndicatorIconSize)
                )
            }
        }
    }
}
