package com.mastersoft.velocast.host.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.designsystem.components.ChecklistRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistEvent
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistItemUi
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistUiState
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistViewModel

private val PrepareMaxWidth = 640.dp

/** Stateful Prepare checklist hub destination collecting [PrepareChecklistViewModel]. */
@Composable
fun PrepareChecklistScreen(
    viewModel: PrepareChecklistViewModel,
    onLaunchSettings: (Intent) -> Boolean,
    onNavigateToPairingHelper: () -> Unit,
    onNavigateToAdvanced: () -> Unit,
    onNavigateToStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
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

/** Stateless Prepare checklist hub UI with progress bar, ChecklistRow list, and Fix next item. */
@Composable
fun PrepareChecklistContent(
    state: PrepareChecklistUiState,
    snackbarHostState: SnackbarHostState,
    onFixNext: () -> Unit,
    onFixItem: (ChecklistItemId) -> Unit,
    onPairViewer: () -> Unit,
    onContinueToStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            PrepareBottomActions(
                allRequiredDone = state.allRequiredDone,
                onFixNext = onFixNext,
                onPairViewer = onPairViewer,
                onContinueToStatus = onContinueToStatus
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = PrepareMaxWidth)
                    .fillMaxSize(),
                contentPadding = PaddingValues(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                item(key = "header") {
                    PrepareProgressCard(state = state)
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
}

@Composable
private fun PrepareProgressCard(state: PrepareChecklistUiState) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.prepare_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.prepare_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LinearProgressIndicator(
                progress = { state.progressFraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = stringResource(
                    R.string.prepare_progress_summary,
                    state.requiredDoneCount,
                    state.requiredTotalCount
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (state.allRequiredDone) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = VeloCastTheme.colors.successContainer,
                    contentColor = VeloCastTheme.colors.onSuccessContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.prepare_all_ready_banner),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(Spacing.sm)
                    )
                }
            }
        }
    }
}

@Composable
private fun PrepareChecklistRowCard(item: PrepareChecklistItemUi, onActionClick: () -> Unit) {
    ChecklistRow(
        title = stringResource(item.titleRes),
        reason = stringResource(item.reasonRes),
        status = item.status,
        fixInstructions = stringResource(item.fixInstructionsRes),
        actionLabel = item.actionLabelRes?.let { stringResource(it) },
        onActionClick = item.actionLabelRes?.let { { onActionClick() } },
        initiallyExpanded = item.isFocused
    )
}

@Composable
private fun PrepareBottomActions(
    allRequiredDone: Boolean,
    onFixNext: () -> Unit,
    onPairViewer: () -> Unit,
    onContinueToStatus: () -> Unit
) {
    Surface(
        tonalElevation = Spacing.xs,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.widthIn(max = PrepareMaxWidth).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                OutlinedButton(
                    onClick = onPairViewer,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(text = stringResource(R.string.prepare_pair_viewer_button))
                }
                Button(
                    onClick = if (allRequiredDone) onContinueToStatus else onFixNext,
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
            }
        }
    }
}
