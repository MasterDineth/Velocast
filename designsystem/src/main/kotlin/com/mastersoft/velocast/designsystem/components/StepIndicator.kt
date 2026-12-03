package com.mastersoft.velocast.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.R
import com.mastersoft.velocast.designsystem.theme.Spacing

private val ActiveDotSize = 12.dp
private val InactiveDotSize = 8.dp
private val NumberedBadgeSize = 28.dp

/**
 * Wizard step indicator supporting dot or numbered presentation.
 * Announces progress cleanly to TalkBack as `"Step X of Y"`.
 */
@Composable
fun StepIndicator(
    currentStep: Int,
    totalSteps: Int,
    modifier: Modifier = Modifier,
    numbered: Boolean = false
) {
    val safeTotal = totalSteps.coerceAtLeast(1)
    val safeCurrent = currentStep.coerceIn(1, safeTotal)
    val announcement = stringResource(
        R.string.vc_step_indicator_announcement,
        safeCurrent,
        safeTotal
    )

    Column(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = announcement
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (step in 1..safeTotal) {
                StepMarker(
                    step = step,
                    isCurrent = step == safeCurrent,
                    isDone = step < safeCurrent,
                    numbered = numbered
                )
            }
        }
        Text(
            text = announcement,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun StepMarker(step: Int, isCurrent: Boolean, isDone: Boolean, numbered: Boolean) {
    val containerColor = when {
        isCurrent || isDone -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val contentColor = when {
        isCurrent || isDone -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    if (numbered) {
        Box(
            modifier = Modifier
                .size(NumberedBadgeSize)
                .clip(CircleShape)
                .background(containerColor),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = step.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = contentColor
            )
        }
    } else {
        val size = if (isCurrent) ActiveDotSize else InactiveDotSize
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(containerColor)
        )
    }
}
