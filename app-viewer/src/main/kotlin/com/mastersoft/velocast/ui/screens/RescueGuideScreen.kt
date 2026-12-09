package com.mastersoft.velocast.ui.screens

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.RescueFlowNode
import com.mastersoft.velocast.ui.viewmodel.RescueGuideUiState
import com.mastersoft.velocast.ui.viewmodel.RescueGuideViewModel

private val LimitIconSize = 20.dp
private val StepBadgeSize = 26.dp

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
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.md,
            bottom = Spacing.xxl + bottomOverlayPadding
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg)
    ) {
        item(key = "rescue_intro") {
            Text(
                text = stringResource(R.string.rescue_guide_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item(key = "rescue_decision_flow") {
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
        }
        otgWalkthroughItems(highlighted = state.highlightOtgWalkthrough)
        item(key = "rescue_honest_limits") {
            HonestLimitsSection(highlighted = state.highlightHonestLimits)
        }
        item(key = "rescue_pair_usb") {
            Button(
                onClick = {
                    haptics.confirm()
                    onPairWithUsb()
                },
                shape = CircleShape,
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
    val reduceMotion = VeloCastTheme.motion.reduceMotion
    val durationMs = VeloCastTheme.motion.mediumDurationMs
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Text(
                text = stringResource(R.string.rescue_flow_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            val enterAnim = if (reduceMotion) {
                EnterTransition.None
            } else {
                expandVertically(tween(durationMs)) + fadeIn(tween(durationMs))
            }
            val exitAnim = if (reduceMotion) {
                ExitTransition.None
            } else {
                shrinkVertically(tween(durationMs)) + fadeOut(tween(durationMs))
            }
            AnimatedContent(
                targetState = state.currentNode,
                transitionSpec = { enterAnim togetherWith exitAnim },
                label = "rescueDecisionNode"
            ) { node ->
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    RescueDecisionFlowBody(
                        currentNode = node,
                        onAnswerYes = onAnswerYes,
                        onAnswerNo = onAnswerNo,
                        onPairWithUsb = onPairWithUsb,
                        onOpenAddDevice = onOpenAddDevice,
                        onOpenDevices = onOpenDevices
                    )
                }
            }
            AnimatedVisibility(visible = state.canGoBack, enter = enterAnim, exit = exitAnim) {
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
    val haptics = rememberVeloCastHaptics()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        TextButton(
            onClick = {
                haptics.tick()
                onStepBack()
            },
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.rescue_flow_back))
        }
        TextButton(
            onClick = {
                haptics.tick()
                onResetFlow()
            },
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
    Text(
        text = stringResource(questionRes),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        val haptics = rememberVeloCastHaptics()
        Button(
            onClick = {
                haptics.tick()
                onAnswerYes()
            },
            shape = CircleShape,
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
            onClick = {
                haptics.tick()
                onAnswerNo()
            },
            shape = CircleShape,
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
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
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.infoContainer,
        contentColor = VeloCastTheme.colors.onInfoContainer
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(text = stringResource(bodyRes), style = MaterialTheme.typography.bodyMedium)
            if (ctaRes != null) {
                val haptics = rememberVeloCastHaptics()
                Button(
                    onClick = {
                        haptics.confirm()
                        onCtaClick()
                    },
                    shape = CircleShape,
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
private fun HonestLimitsSection(highlighted: Boolean) {
    val limits = listOf(
        R.string.rescue_limit_black_unprepared,
        R.string.rescue_limit_secure_lock,
        R.string.rescue_limit_ghost_touch,
        R.string.rescue_limit_flag_secure,
        R.string.rescue_limit_dead_boot
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (highlighted) {
            VeloCastTheme.colors.warningContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = if (highlighted) {
            VeloCastTheme.colors.onWarningContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            HonestLimitsHeader()
            limits.forEach { limitRes ->
                HonestLimitItemCard(limitRes = limitRes)
            }
        }
    }
}

@Composable
private fun HonestLimitsHeader() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        modifier = Modifier.padding(bottom = Spacing.xxs)
    ) {
        Icon(
            painter = painterResource(VeloCastIcons.Warning),
            contentDescription = null,
            tint = VeloCastTheme.colors.warning,
            modifier = Modifier.size(LimitIconSize)
        )
        Text(
            text = stringResource(R.string.rescue_limits_section_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() }
        )
    }
}

@Composable
private fun HonestLimitItemCard(@StringRes limitRes: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Text(
            text = stringResource(limitRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)
        )
    }
}
