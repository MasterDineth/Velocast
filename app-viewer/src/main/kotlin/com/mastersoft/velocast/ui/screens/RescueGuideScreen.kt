package com.mastersoft.velocast.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.viewmodel.RescueFlowNode
import com.mastersoft.velocast.ui.viewmodel.RescueGuideUiState
import com.mastersoft.velocast.ui.viewmodel.RescueGuideViewModel

private val LimitIconSize = 20.dp
private val HighlightBorderWidth = 2.dp

/** Stateful Rescue guide destination wired to [RescueGuideViewModel] (`S13B`). */
@Composable
fun RescueGuideScreen(
    viewModel: RescueGuideViewModel,
    onPairWithUsb: () -> Unit,
    onOpenAddDevice: () -> Unit,
    onOpenDevices: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    RescueGuideContent(
        state = state,
        onAnswerYes = viewModel::answerYes,
        onAnswerNo = viewModel::answerNo,
        onStepBack = viewModel::stepBack,
        onResetFlow = viewModel::reset,
        onPairWithUsb = onPairWithUsb,
        onOpenAddDevice = onOpenAddDevice,
        onOpenDevices = onOpenDevices,
        modifier = modifier
    )
}

/** Stateless Rescue guide with decision flow, illustrated OTG-mouse walk-through, and honest limits. */
@Composable
fun RescueGuideContent(
    state: RescueGuideUiState,
    onAnswerYes: () -> Unit,
    onAnswerNo: () -> Unit,
    onStepBack: () -> Unit,
    onResetFlow: () -> Unit,
    onPairWithUsb: () -> Unit,
    onOpenAddDevice: () -> Unit,
    onOpenDevices: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Text(
            text = stringResource(R.string.rescue_guide_intro),
            style = MaterialTheme.typography.bodyLarge
        )
        RescueDecisionFlowCard(
            state = state,
            onAnswerYes = onAnswerYes,
            onAnswerNo = onAnswerNo,
            onStepBack = onStepBack,
            onResetFlow = onResetFlow,
            onPairWithUsb = onPairWithUsb,
            onOpenAddDevice = onOpenAddDevice,
            onOpenDevices = onOpenDevices
        )
        OtgWalkthroughSection(highlighted = state.highlightOtgWalkthrough)
        HonestLimitsSection(highlighted = state.highlightHonestLimits)
        Button(
            onClick = onPairWithUsb,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(text = stringResource(R.string.rescue_guide_pair_usb))
        }
    }
}

@Composable
private fun RescueDecisionFlowCard(
    state: RescueGuideUiState,
    onAnswerYes: () -> Unit,
    onAnswerNo: () -> Unit,
    onStepBack: () -> Unit,
    onResetFlow: () -> Unit,
    onPairWithUsb: () -> Unit,
    onOpenAddDevice: () -> Unit,
    onOpenDevices: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.rescue_flow_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            RescueDecisionFlowBody(
                currentNode = state.currentNode,
                onAnswerYes = onAnswerYes,
                onAnswerNo = onAnswerNo,
                onPairWithUsb = onPairWithUsb,
                onOpenAddDevice = onOpenAddDevice,
                onOpenDevices = onOpenDevices
            )
            if (state.canGoBack) {
                RescueDecisionHistoryActions(onStepBack = onStepBack, onResetFlow = onResetFlow)
            }
        }
    }
}

@Composable
private fun RescueDecisionFlowBody(
    currentNode: RescueFlowNode,
    onAnswerYes: () -> Unit,
    onAnswerNo: () -> Unit,
    onPairWithUsb: () -> Unit,
    onOpenAddDevice: () -> Unit,
    onOpenDevices: () -> Unit
) {
    when (currentNode) {
        RescueFlowNode.ScreenVisible -> QuestionStep(
            R.string.rescue_q_screen_visible,
            onAnswerYes,
            onAnswerNo
        )

        RescueFlowNode.TouchWorks -> QuestionStep(
            R.string.rescue_q_touch_works,
            onAnswerYes,
            onAnswerNo
        )

        RescueFlowNode.DebuggingEnabled -> QuestionStep(
            R.string.rescue_q_debugging_on,
            onAnswerYes,
            onAnswerNo
        )

        RescueFlowNode.AlreadyPrepared -> QuestionStep(
            R.string.rescue_q_already_prepared,
            onAnswerYes,
            onAnswerNo
        )

        RescueFlowNode.OutcomePrepareNow -> OutcomeStep(
            R.string.rescue_outcome_prepare_title,
            R.string.rescue_outcome_prepare_body,
            R.string.rescue_outcome_prepare_cta,
            onOpenAddDevice
        )

        RescueFlowNode.OutcomeConnectUsb -> OutcomeStep(
            R.string.rescue_outcome_usb_title,
            R.string.rescue_outcome_usb_body,
            R.string.rescue_guide_pair_usb,
            onPairWithUsb
        )

        RescueFlowNode.OutcomeOtgMouse -> OutcomeStep(
            R.string.rescue_outcome_otg_title,
            R.string.rescue_outcome_otg_body,
            R.string.rescue_guide_pair_usb,
            onPairWithUsb
        )

        RescueFlowNode.OutcomeConnectPrepared -> OutcomeStep(
            R.string.rescue_outcome_prepared_title,
            R.string.rescue_outcome_prepared_body,
            R.string.rescue_outcome_prepared_cta,
            onOpenDevices
        )

        RescueFlowNode.OutcomeHonestLimits -> OutcomeStep(
            R.string.rescue_outcome_limits_title,
            R.string.rescue_outcome_limits_body,
            ctaRes = null,
            onCtaClick = {}
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RescueDecisionHistoryActions(onStepBack: () -> Unit, onResetFlow: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        TextButton(
            onClick = onStepBack,
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.rescue_flow_back))
        }
        TextButton(
            onClick = onResetFlow,
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.rescue_flow_reset))
        }
    }
}

@Composable
private fun QuestionStep(
    @StringRes questionRes: Int,
    onAnswerYes: () -> Unit,
    onAnswerNo: () -> Unit
) {
    Text(text = stringResource(questionRes), style = MaterialTheme.typography.bodyLarge)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Button(
            onClick = onAnswerYes,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(text = stringResource(R.string.rescue_answer_yes))
        }
        OutlinedButton(
            onClick = onAnswerNo,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(text = stringResource(R.string.rescue_answer_no))
        }
    }
}

@Composable
private fun OutcomeStep(
    @StringRes titleRes: Int,
    @StringRes bodyRes: Int,
    @StringRes ctaRes: Int?,
    onCtaClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = VeloCastTheme.colors.infoContainer,
        contentColor = VeloCastTheme.colors.onInfoContainer
    ) {
        Column(
            modifier = Modifier.padding(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(text = stringResource(titleRes), style = MaterialTheme.typography.titleMedium)
            Text(text = stringResource(bodyRes), style = MaterialTheme.typography.bodyMedium)
            if (ctaRes != null) {
                Button(
                    onClick = onCtaClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(
                            minWidth = Spacing.minTouchTarget,
                            minHeight = Spacing.minTouchTarget
                        )
                ) {
                    Text(text = stringResource(ctaRes))
                }
            }
        }
    }
}

@Composable
private fun OtgWalkthroughSection(highlighted: Boolean) {
    val steps = listOf(
        R.string.rescue_otg_step1_title to R.string.rescue_otg_step1_body,
        R.string.rescue_otg_step2_title to R.string.rescue_otg_step2_body,
        R.string.rescue_otg_step3_title to R.string.rescue_otg_step3_body,
        R.string.rescue_otg_step4_title to R.string.rescue_otg_step4_body
    )
    val border = if (highlighted) {
        BorderStroke(HighlightBorderWidth, MaterialTheme.colorScheme.primary)
    } else {
        null
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        tonalElevation = Spacing.xxs,
        border = border
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.rescue_otg_section_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            steps.forEachIndexed { index, (titleRes, bodyRes) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.Top
                ) {
                    OtgStepIllustration(stepIndex = index)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
                    ) {
                        Text(
                            text = stringResource(titleRes),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = stringResource(bodyRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (index < steps.lastIndex) {
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun HonestLimitsSection(highlighted: Boolean) {
    val limits = listOf(
        R.string.rescue_limit_black_unprepared,
        R.string.rescue_limit_secure_lock,
        R.string.rescue_limit_ghost_touch,
        R.string.rescue_limit_flag_secure,
        R.string.rescue_limit_dead_boot
    )
    val border = if (highlighted) {
        BorderStroke(HighlightBorderWidth, VeloCastTheme.colors.warning)
    } else {
        null
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer,
        border = border
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                Icon(
                    painter = painterResource(VeloCastIcons.Warning),
                    contentDescription = null,
                    modifier = Modifier.size(LimitIconSize)
                )
                Text(
                    text = stringResource(R.string.rescue_limits_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() }
                )
            }
            limits.forEach { limitRes ->
                Text(
                    text = stringResource(limitRes),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
