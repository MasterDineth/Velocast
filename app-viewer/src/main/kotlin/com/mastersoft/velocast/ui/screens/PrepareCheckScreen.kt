package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.ChecklistRow
import com.mastersoft.velocast.designsystem.components.ChecklistStatus
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.viewmodel.PrepareCheckEvent
import com.mastersoft.velocast.ui.viewmodel.PrepareCheckUiState
import com.mastersoft.velocast.ui.viewmodel.PrepareCheckViewModel
import com.mastersoft.velocast.ui.viewmodel.PrepareChecklistItemUi

/** Stateful Prepare Check screen collecting [PrepareCheckViewModel]. */
@Composable
fun PrepareCheckScreen(
    viewModel: PrepareCheckViewModel,
    onNavigateToDeviceDetails: (String) -> Unit,
    onNavigateToRescueGuide: () -> Unit,
    onShowDiagnosticsCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is PrepareCheckEvent.NavigateToDeviceDetails ->
                    onNavigateToDeviceDetails(event.deviceId)

                PrepareCheckEvent.NavigateToRescueGuide -> onNavigateToRescueGuide()

                PrepareCheckEvent.ShowDiagnosticsCopied -> onShowDiagnosticsCopied()
            }
        }
    }

    PrepareCheckContent(
        state = state,
        onRetry = viewModel::runChecks,
        onOpenHostInstructions = viewModel::onOpenHostInstructions,
        onDismissHostInstructions = viewModel::onDismissHostInstructions,
        onContinue = viewModel::onContinue,
        onErrorFix = { action ->
            when (action) {
                ErrorFixAction.OpenRescueGuide -> viewModel.onOpenRescueGuide()
                ErrorFixAction.CopyDiagnostics -> viewModel.onCopyDiagnostics()
                else -> viewModel.runChecks()
            }
        },
        onCopyDiagnostics = viewModel::onCopyDiagnostics,
        modifier = modifier
    )
}

/** Stateless Prepare Check checklist screen rendered with `:designsystem` `ChecklistRow`s. */
@Composable
fun PrepareCheckContent(
    state: PrepareCheckUiState,
    onRetry: () -> Unit,
    onOpenHostInstructions: () -> Unit,
    onDismissHostInstructions: () -> Unit,
    onContinue: () -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        StepIndicator(
            currentStep = state.currentStep,
            totalSteps = state.totalSteps,
            numbered = true,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        Text(
            text = stringResource(R.string.prepare_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (state.isRunning) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                text = stringResource(R.string.prepare_running),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        state.error?.let { error ->
            ViewerErrorPanel(
                error = error,
                onFixAction = onErrorFix,
                onCopyDiagnostics = onCopyDiagnostics
            )
        }

        PrepareChecklistItems(
            items = state.items,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        PrepareFooterButtons(
            state = state,
            onRetry = onRetry,
            onOpenHostInstructions = onOpenHostInstructions,
            onContinue = onContinue
        )
    }

    if (state.showHostInstructionsDialog) {
        HostInstructionsDialog(
            items = state.itemsNeedingOldScreen,
            onDismiss = onDismissHostInstructions
        )
    }
}

@Composable
private fun PrepareChecklistItems(
    items: List<PrepareChecklistItemUi>,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        items(items = items, key = { it.id.name }) { item ->
            val fixInstructions = if (item.status != ChecklistStatus.Done) {
                stringResource(item.fixInstructionsRes)
            } else {
                null
            }
            ChecklistRow(
                title = stringResource(item.titleRes),
                reason = stringResource(item.reasonRes),
                status = item.status,
                fixInstructions = fixInstructions,
                initiallyExpanded = item.status == ChecklistStatus.NeedsAction
            )
        }
    }
}

@Composable
private fun PrepareFooterButtons(
    state: PrepareCheckUiState,
    onRetry: () -> Unit,
    onOpenHostInstructions: () -> Unit,
    onContinue: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (state.itemsNeedingOldScreen.isNotEmpty()) {
            OutlinedButton(
                onClick = {
                    haptics.tick()
                    onOpenHostInstructions()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(text = stringResource(R.string.prepare_open_host_instructions))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            if (state.hasUnresolvedItems && !state.isRunning) {
                OutlinedButton(
                    onClick = {
                        haptics.tick()
                        onRetry()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(
                            minWidth = Spacing.minTouchTarget,
                            minHeight = Spacing.minTouchTarget
                        )
                ) {
                    Text(text = stringResource(R.string.prepare_retry))
                }
            }
            Button(
                onClick = {
                    haptics.confirm()
                    onContinue()
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(text = stringResource(R.string.prepare_continue))
            }
        }
    }
}

@Composable
private fun HostInstructionsDialog(items: List<PrepareChecklistItemUi>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.prepare_host_instructions_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    text = stringResource(R.string.prepare_host_instructions_body),
                    style = MaterialTheme.typography.bodyMedium
                )
                items.forEach { item ->
                    Text(
                        text = "• ${stringResource(
                            item.titleRes
                        )}: ${stringResource(item.fixInstructionsRes)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            val haptics = rememberVeloCastHaptics()
            Button(
                onClick = {
                    haptics.tick()
                    onDismiss()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.action_done))
            }
        }
    )
}
