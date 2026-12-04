package com.mastersoft.velocast.host.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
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
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.components.StatusChip
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.ui.viewmodel.StatusAttentionItemUi
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeEvent
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeUiState
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeViewModel

private val StatusMaxWidth = 640.dp

/** Stateful Status home destination collecting [StatusHomeViewModel]. */
@Composable
fun StatusHomeScreen(
    viewModel: StatusHomeViewModel,
    onCopyAddress: (String) -> Unit,
    onLaunchSettings: (Intent) -> Boolean,
    onNavigateToPrepare: (String?) -> Unit,
    onNavigateToAdvanced: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is StatusHomeEvent.CopyAddress -> onCopyAddress(event.address)

                is StatusHomeEvent.LaunchSettingsIntent -> {
                    if (!onLaunchSettings(event.intent)) {
                        snackbarHostState.showSnackbar(
                            resources.getString(R.string.prepare_settings_unavailable)
                        )
                    }
                }

                is StatusHomeEvent.NavigateToPrepare -> onNavigateToPrepare(event.focusItemId)

                StatusHomeEvent.NavigateToAdvanced -> onNavigateToAdvanced()

                is StatusHomeEvent.ShowFeedback -> {
                    val msg = event.messageRes?.let { resources.getString(it) } ?: event.text
                    if (!msg.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(msg)
                    }
                }
            }
        }
    }

    StatusHomeContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onRefresh = viewModel::refresh,
        onCopyAddress = viewModel::copyAddress,
        onFixItem = viewModel::fixAttentionItem,
        onOpenPrepare = { viewModel.openPrepare(null) },
        onToggleStartAfterReboot = viewModel::toggleStartAfterReboot,
        onToggleKeepAwake = viewModel::toggleKeepAwakeWhileCharging,
        onOpenAdvanced = viewModel::openAdvanced,
        modifier = modifier
    )
}

/** Stateless Status home UI showing readiness, endpoint details, battery, and standby toggles. */
@Composable
fun StatusHomeContent(
    state: StatusHomeUiState,
    snackbarHostState: SnackbarHostState,
    onRefresh: () -> Unit,
    onCopyAddress: () -> Unit,
    onFixItem: (ChecklistItemId) -> Unit,
    onOpenPrepare: () -> Unit,
    onToggleStartAfterReboot: (Boolean) -> Unit,
    onToggleKeepAwake: (Boolean) -> Unit,
    onOpenAdvanced: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = StatusMaxWidth)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                Text(
                    text = stringResource(R.string.status_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() }
                )
                StatusSummaryCard(
                    state = state,
                    onFixItem = onFixItem,
                    onOpenPrepare = onOpenPrepare,
                    onRefresh = onRefresh
                )
                StatusConnectionDetailsCard(
                    state = state,
                    onCopyAddress = onCopyAddress
                )
                StatusStandbyCard(
                    startAfterRebootEnabled = state.startAfterRebootEnabled,
                    keepAwakeEnabled = state.keepAwakeWhileChargingEnabled,
                    onToggleStartAfterReboot = onToggleStartAfterReboot,
                    onToggleKeepAwake = onToggleKeepAwake
                )
                OutlinedButton(
                    onClick = onOpenAdvanced,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = Spacing.minTouchTarget)
                ) {
                    Text(text = stringResource(R.string.status_open_advanced))
                }
            }
        }
    }
}

@Composable
private fun StatusSummaryCard(
    state: StatusHomeUiState,
    onFixItem: (ChecklistItemId) -> Unit,
    onOpenPrepare: () -> Unit,
    onRefresh: () -> Unit
) {
    val chipStatus = resolveSummaryChipStatus(state)
    val (titleRes, bodyRes) = resolveSummaryCopy(state)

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
            StatusChip(status = chipStatus)
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(bodyRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            state.attentionItems.forEach { item ->
                StatusAttentionItemRow(item = item, onFix = { onFixItem(item.id) })
            }
            StatusSummaryButtons(
                isRefreshing = state.isRefreshing,
                onOpenPrepare = onOpenPrepare,
                onRefresh = onRefresh
            )
        }
    }
}

private fun resolveSummaryChipStatus(state: StatusHomeUiState): DeviceStatus = when {
    state.isStreaming -> DeviceStatus.Connecting
    state.readiness == HostReadiness.READY -> DeviceStatus.Ready
    state.readiness == HostReadiness.NEEDS_ATTENTION -> DeviceStatus.NeedsAttention
    else -> DeviceStatus.Offline
}

private fun resolveSummaryCopy(state: StatusHomeUiState): Pair<Int, Int> = when {
    state.isStreaming -> R.string.status_streaming_title to R.string.status_streaming_body

    state.readiness == HostReadiness.READY ->
        R.string.status_ready_title to R.string.status_ready_body

    state.readiness == HostReadiness.NEEDS_ATTENTION ->
        R.string.status_attention_title to R.string.status_attention_body

    else -> R.string.status_unknown_title to R.string.status_unknown_body
}

@Composable
private fun StatusSummaryButtons(
    isRefreshing: Boolean,
    onOpenPrepare: () -> Unit,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        OutlinedButton(
            onClick = onOpenPrepare,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.status_open_prepare))
        }
        OutlinedButton(
            onClick = onRefresh,
            enabled = !isRefreshing,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.status_refresh_button))
        }
    }
}

@Composable
private fun StatusAttentionItemRow(item: StatusAttentionItemUi, onFix: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
            ) {
                Text(
                    text = stringResource(item.titleRes),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = stringResource(item.reasonRes),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Button(
                onClick = onFix,
                modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.status_fix_button))
            }
        }
    }
}
