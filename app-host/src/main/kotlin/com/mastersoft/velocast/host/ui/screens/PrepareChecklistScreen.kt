package com.mastersoft.velocast.host.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.designsystem.R as DsR
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.ui.navigation.LocalHostBottomOverlayPadding
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistEvent
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistItemUi
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistUiState
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistViewModel

private val PrepareMaxWidth = 640.dp
private val ProgressBarHeight = 8.dp
private val StatusBadgeSize = 36.dp
private val StatusIconSize = 20.dp
private const val CHEVRON_ROTATION_EXPANDED = 180f
private const val DIVIDER_ALPHA = 0.4f

/** Stateful Prepare checklist hub destination collecting [PrepareChecklistViewModel]. */
@Composable
fun PrepareChecklistScreen(
    viewModel: PrepareChecklistViewModel,
    onLaunchSettings: (Intent) -> Boolean,
    onNavigateToPairingHelper: () -> Unit,
    onNavigateToAdvanced: () -> Unit,
    onNavigateToStatus: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val resources = LocalResources.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is PrepareChecklistEvent.LaunchSettingsIntent -> {
                    if (!onLaunchSettings(event.intent)) {
                        snackbarHostState.showSnackbar(
                            resources.getString(R.string.prepare_settings_unavailable)
                        )
                    }
                }

                PrepareChecklistEvent.NavigateToPairingHelper -> onNavigateToPairingHelper()

                PrepareChecklistEvent.NavigateToAdvanced -> onNavigateToAdvanced()

                PrepareChecklistEvent.NavigateToStatus -> onNavigateToStatus()
            }
        }
    }

    val feedbackMessage = state.feedbackRes?.let { stringResource(it) } ?: state.feedbackText
    LaunchedEffect(feedbackMessage) {
        if (!feedbackMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(feedbackMessage)
            viewModel.dismissFeedback()
        }
    }

    PrepareChecklistContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onFixNext = viewModel::fixNextItem,
        onFixItem = viewModel::fixItem,
        onPairViewer = viewModel::openPairingHelper,
        onContinueToStatus = viewModel::openStatus,
        modifier = modifier
    )
}

/** Stateless Prepare checklist hub UI with animated progress hero and expandable tonal rows. */
@Composable
@Suppress("UnusedParameter")
fun PrepareChecklistContent(
    state: PrepareChecklistUiState,
    snackbarHostState: SnackbarHostState,
    onFixNext: () -> Unit,
    onFixItem: (ChecklistItemId) -> Unit,
    onPairViewer: () -> Unit,
    onContinueToStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bottomOverlayPadding = LocalHostBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = PrepareMaxWidth)
                .fillMaxSize()
                .scrollBoundaryHaptics(haptics),
            contentPadding = PaddingValues(
                start = Spacing.md,
                end = Spacing.md,
                top = Spacing.md,
                bottom = Spacing.xxl + bottomOverlayPadding
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            item(key = "header") {
                PrepareProgressHeroCard(
                    state = state,
                    onFixNext = onFixNext,
                    onPairViewer = onPairViewer,
                    onContinueToStatus = onContinueToStatus
                )
            }
            items(
                items = state.items,
                key = { it.id.storageKey }
            ) { row ->
                PrepareChecklistRowCard(
                    item = row,
                    onActionClick = { onFixItem(row.id) }
                )
            }
        }
    }
}

@Composable
private fun PrepareProgressHeroCard(
    state: PrepareChecklistUiState,
    onFixNext: () -> Unit,
    onPairViewer: () -> Unit,
    onContinueToStatus: () -> Unit
) {
    val reduceMotion = VeloCastTheme.motion.reduceMotion
    val mediumMs = VeloCastTheme.motion.mediumDurationMs
    val progress by animateFloatAsState(
        targetValue = state.progressFraction.coerceIn(0f, 1f),
        animationSpec = if (reduceMotion) snap() else tween(mediumMs),
        label = "prepareProgress"
    )
    val heroBg by animateColorAsState(
        targetValue = if (state.allRequiredDone) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = if (reduceMotion) snap() else tween(mediumMs),
        label = "prepareHeroBg"
    )
    val heroFg by animateColorAsState(
        targetValue = if (state.allRequiredDone) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = if (reduceMotion) snap() else tween(mediumMs),
        label = "prepareHeroFg"
    )

    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.xs),
        shape = MaterialTheme.shapes.extraLarge,
        color = heroBg,
        contentColor = heroFg
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            PrepareHeroHeaderText(state = state, contentColor = heroFg)
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(ProgressBarHeight).clip(CircleShape),
                strokeCap = StrokeCap.Round
            )
            PrepareHeroActions(state.allRequiredDone, onFixNext, onPairViewer, onContinueToStatus)
        }
    }
}

@Composable
private fun PrepareHeroHeaderText(state: PrepareChecklistUiState, contentColor: Color) {
    val subtitleRes = if (state.allRequiredDone) {
        R.string.prepare_all_ready_banner
    } else {
        R.string.prepare_subtitle
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            text = stringResource(
                R.string.prepare_progress_summary,
                state.requiredDoneCount,
                state.requiredTotalCount
            ),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(subtitleRes),
            style = MaterialTheme.typography.bodyMedium,
            color = contentColor.copy(alpha = 0.8f)
        )
    }
}

@Composable
private fun PrepareHeroActions(
    allRequiredDone: Boolean,
    onFixNext: () -> Unit,
    onPairViewer: () -> Unit,
    onContinueToStatus: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Button(
            onClick = {
                haptics.tick()
                if (allRequiredDone) onContinueToStatus() else onFixNext()
            },
            shape = CircleShape,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(
                text = stringResource(
                    if (allRequiredDone) {
                        R.string.prepare_done_button
                    } else {
                        R.string.prepare_fix_next_button
                    }
                )
            )
        }
        FilledTonalButton(
            onClick = {
                haptics.tick()
                onPairViewer()
            },
            shape = CircleShape,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.prepare_pair_viewer_button))
        }
    }
}

@Composable
private fun PrepareChecklistRowCard(item: PrepareChecklistItemUi, onActionClick: () -> Unit) {
    var expanded by rememberSaveable(item.id.storageKey) { mutableStateOf(item.isFocused) }
    val haptics = rememberVeloCastHaptics()
    val durationMs = VeloCastTheme.motion.shortDurationMs
    val toggleExpand = {
        haptics.tick()
        expanded = !expanded
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            PrepareChecklistRowHeader(
                item = item,
                expanded = expanded,
                durationMs = durationMs,
                onToggleExpand = toggleExpand,
                onActionClick = onActionClick
            )
            PrepareChecklistRowDetails(
                expanded = expanded,
                durationMs = durationMs,
                fixInstructions = stringResource(item.fixInstructionsRes)
            )
        }
    }
}

@Composable
private fun PrepareChecklistRowHeader(
    item: PrepareChecklistItemUi,
    expanded: Boolean,
    durationMs: Int,
    onToggleExpand: () -> Unit,
    onActionClick: () -> Unit
) {
    val title = stringResource(item.titleRes)
    val statusText = checklistStatusDescription(item.status)
    val expandedLabel = stringResource(
        if (expanded) DsR.string.vc_state_expanded else DsR.string.vc_state_collapsed
    )
    val rowState = stringResource(DsR.string.vc_checklist_row_state, statusText, expandedLabel)
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) CHEVRON_ROTATION_EXPANDED else 0f,
        animationSpec = if (VeloCastTheme.motion.reduceMotion) snap() else tween(durationMs),
        label = "checklistChevron"
    )
    val expandDescRes = if (expanded) {
        DsR.string.vc_checklist_hide_fix
    } else {
        DsR.string.vc_checklist_toggle_fix
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .clickable(onClick = onToggleExpand)
            .padding(horizontal = Spacing.md, vertical = Spacing.md)
            .semantics { stateDescription = rowState },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        PrepareStatusBadge(status = item.status)
        PrepareRowTextColumn(
            title = title,
            reason = stringResource(item.reasonRes),
            actionLabel = item.actionLabelRes?.let { stringResource(it) },
            onActionClick = onActionClick,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onToggleExpand,
            modifier = Modifier.defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.ExpandMore),
                contentDescription = stringResource(expandDescRes, title),
                modifier = Modifier.graphicsLayer { rotationZ = chevronRotation }
            )
        }
    }
}

@Composable
private fun PrepareRowTextColumn(
    title: String,
    reason: String,
    actionLabel: String?,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberVeloCastHaptics()
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = reason,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!actionLabel.isNullOrBlank()) {
            FilledTonalButton(
                onClick = {
                    haptics.tick()
                    onActionClick()
                },
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
                modifier = Modifier.padding(top = Spacing.xs)
                    .defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) { Text(text = actionLabel) }
        }
    }
}

@Composable
private fun PrepareChecklistRowDetails(
    expanded: Boolean,
    durationMs: Int,
    fixInstructions: String
) {
    AnimatedVisibility(
        visible = expanded,
        enter = fadeIn(tween(durationMs)) + expandVertically(tween(durationMs)),
        exit = fadeOut(tween(durationMs)) + shrinkVertically(tween(durationMs))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DIVIDER_ALPHA)
            )
            Text(
                text = fixInstructions,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun PrepareStatusBadge(status: ChecklistStatus) {
    val (bg, fg, iconRes) = when (status) {
        ChecklistStatus.Done -> Triple(
            VeloCastTheme.colors.successContainer,
            VeloCastTheme.colors.onSuccessContainer,
            VeloCastIcons.CheckCircle
        )

        ChecklistStatus.NeedsAction -> Triple(
            VeloCastTheme.colors.warningContainer,
            VeloCastTheme.colors.onWarningContainer,
            VeloCastIcons.Warning
        )

        ChecklistStatus.Optional -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
            VeloCastIcons.Optional
        )
    }
    Surface(
        shape = CircleShape,
        color = bg,
        contentColor = fg,
        modifier = Modifier.size(StatusBadgeSize)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(StatusIconSize)
            )
        }
    }
}

@Composable
private fun checklistStatusDescription(status: ChecklistStatus): String = stringResource(
    when (status) {
        ChecklistStatus.Done -> DsR.string.vc_checklist_state_done
        ChecklistStatus.NeedsAction -> DsR.string.vc_checklist_state_needs_action
        ChecklistStatus.Optional -> DsR.string.vc_checklist_state_optional
    }
)
