package com.mastersoft.velocast.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme

private val ProgressRingSize = 72.dp
private val ProgressRingStroke = 6.dp
private val StepIconSize = 20.dp

/**
 * State of an individual step inside [ProgressSteps].
 */
enum class StepState {
    Done,
    Current,
    Pending
}

/**
 * Step descriptor rendered in [ProgressSteps].
 */
@Immutable
data class ProgressStepItem(val title: String, val state: StepState, val subtitle: String? = null)

/**
 * Vertical connecting progress list paired with a circular progress ring (`N of M`).
 */
@Composable
fun ProgressSteps(steps: List<ProgressStepItem>, modifier: Modifier = Modifier) {
    val total = steps.size.coerceAtLeast(1)
    val completed = steps.count { it.state == StepState.Done }
    val targetFraction = (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = VeloCastTheme.motion.mediumDurationMs),
        label = "ProgressStepsRing"
    )
    val counterLabel = stringResource(R.string.vc_progress_steps_counter, completed, steps.size)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Box(
            modifier = Modifier.align(Alignment.CenterHorizontally),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier.size(ProgressRingSize),
                strokeWidth = ProgressRingStroke,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            )
            Text(
                text = counterLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            steps.forEach { step ->
                ProgressStepRow(item = step)
            }
        }
    }
}

@Composable
private fun ProgressStepRow(item: ProgressStepItem) {
    val stateLabel = stringResource(
        when (item.state) {
            StepState.Done -> R.string.vc_progress_step_done
            StepState.Current -> R.string.vc_progress_step_current
            StepState.Pending -> R.string.vc_progress_step_pending
        }
    )
    val (iconRes, tint) = when (item.state) {
        StepState.Done -> VeloCastIcons.CheckCircle to VeloCastTheme.colors.success
        StepState.Current -> VeloCastIcons.Sync to MaterialTheme.colorScheme.primary
        StepState.Pending -> VeloCastIcons.Optional to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xxs)
            .semantics(mergeDescendants = true) { stateDescription = stateLabel },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(StepIconSize)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (item.state == StepState.Current) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Medium
                },
                color = if (item.state == StepState.Pending) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            if (!item.subtitle.isNullOrBlank()) {
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
