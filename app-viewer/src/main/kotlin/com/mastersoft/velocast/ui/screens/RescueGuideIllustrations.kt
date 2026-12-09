package com.mastersoft.velocast.ui.screens

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing

private const val STEP_PLUG_OTG = 0
private const val STEP_DEV_OPTIONS = 1
private const val STEP_USB_DEBUGGING = 2
private const val ILLUSTRATION_ASPECT_RATIO = 16f / 9f
private val StepBadgeSize = 26.dp

@DrawableRes
internal fun rescueGuideIllustrationRes(stepIndex: Int): Int = when (stepIndex) {
    STEP_PLUG_OTG -> R.drawable.rescue_guide_step1_otg_mouse
    STEP_DEV_OPTIONS -> R.drawable.rescue_guide_step2_dev_options
    STEP_USB_DEBUGGING -> R.drawable.rescue_guide_step3_usb_debugging
    else -> R.drawable.rescue_guide_step4_swap_usb
}

/** Decorative offline WebP editorial illustration for each OTG-mouse walk-through step. */
@Composable
internal fun OtgStepIllustration(stepIndex: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(ILLUSTRATION_ASPECT_RATIO)
            .clip(MaterialTheme.shapes.large)
            .clearAndSetSemantics {},
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Image(
                painter = painterResource(id = rescueGuideIllustrationRes(stepIndex)),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

internal fun LazyListScope.otgWalkthroughItems(highlighted: Boolean) {
    val steps = listOf(
        R.string.rescue_otg_step1_title to R.string.rescue_otg_step1_body,
        R.string.rescue_otg_step2_title to R.string.rescue_otg_step2_body,
        R.string.rescue_otg_step3_title to R.string.rescue_otg_step3_body,
        R.string.rescue_otg_step4_title to R.string.rescue_otg_step4_body
    )
    item(key = "otg_heading") {
        Text(
            text = stringResource(R.string.rescue_otg_section_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() }
        )
    }
    steps.forEachIndexed { index, (titleRes, bodyRes) ->
        item(key = "otg_step_$index") {
            OtgWalkthroughStepCard(
                stepIndex = index,
                titleRes = titleRes,
                bodyRes = bodyRes,
                highlighted = highlighted
            )
        }
    }
}

@Composable
private fun OtgWalkthroughStepCard(
    stepIndex: Int,
    @StringRes titleRes: Int,
    @StringRes bodyRes: Int,
    highlighted: Boolean
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = if (highlighted) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.sm, end = Spacing.sm, top = Spacing.sm)
            ) {
                OtgStepIllustration(stepIndex = stepIndex)
            }
            Column(
                modifier = Modifier.padding(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    StepNumberBadge(stepNumber = stepIndex + 1)
                    Text(
                        text = stringResource(titleRes),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = stringResource(bodyRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (highlighted) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

@Composable
private fun StepNumberBadge(stepNumber: Int) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.size(StepBadgeSize)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = stepNumber.toString(),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
            )
        }
    }
}
