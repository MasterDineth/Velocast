package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.DiagnosticsLog
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.CapabilityReportRowUi
import com.mastersoft.velocast.ui.viewmodel.CapabilitySupportStatus
import com.mastersoft.velocast.ui.viewmodel.DiagnosticsEvent
import com.mastersoft.velocast.ui.viewmodel.DiagnosticsUiState
import com.mastersoft.velocast.ui.viewmodel.DiagnosticsViewModel
import com.mastersoft.velocast.ui.viewmodel.LatencyStatsUi

private val CapabilityIconSize = 20.dp

/** Stateful Diagnostics destination wired to [DiagnosticsViewModel] (`S13B`). */
@Composable
fun DiagnosticsScreen(
    viewModel: DiagnosticsViewModel,
    onShowCopiedFeedback: () -> Unit,
    onNavigateToRescueGuide: () -> Unit,
    onNavigateToAddDevice: (PairingOption) -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                DiagnosticsEvent.ShowCopiedFeedback -> onShowCopiedFeedback()
                DiagnosticsEvent.NavigateToRescueGuide -> onNavigateToRescueGuide()
                is DiagnosticsEvent.NavigateToAddDevice -> onNavigateToAddDevice(event.option)
                DiagnosticsEvent.NavigateToSettings -> onNavigateToSettings()
            }
        }
    }

    DiagnosticsContent(
        state = state,
        onToggleRedactIp = viewModel::onSetRedactIpAddresses,
        onCopy = viewModel::onCopy,
        onShare = viewModel::onShare,
        onErrorFix = viewModel::onErrorFix,
        modifier = modifier
    )
}

/** Stateless Diagnostics view displaying last error, latency stats, capabilities, and timeline. */
@Composable
fun DiagnosticsContent(
    state: DiagnosticsUiState,
    onToggleRedactIp: (Boolean) -> Unit,
    onCopy: (List<DiagnosticLogEntry>) -> Unit,
    onShare: (List<DiagnosticLogEntry>) -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberVeloCastHaptics()
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Text(
            text = stringResource(R.string.diagnostics_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LastErrorCard(
            state = state,
            onErrorFix = onErrorFix,
            onCopyDiagnostics = {
                haptics.tick()
                onCopy(state.timeline)
            }
        )
        LatencyStatsCard(stats = state.latencyStats)
        CapabilityReportCard(capabilities = state.capabilities)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            ToggleRow(
                title = stringResource(R.string.diagnostics_redact_ip_title),
                supportingText = stringResource(R.string.diagnostics_redact_ip_subtitle),
                checked = state.redactIpAddresses,
                onCheckedChange = {
                    haptics.tick()
                    onToggleRedactIp(it)
                }
            )
        }
        Text(
            text = stringResource(R.string.diagnostics_timeline_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() }
        )
        DiagnosticsLog(
            entries = state.timeline,
            onCopy = {
                haptics.tick()
                onCopy(it)
            },
            onShare = {
                haptics.tick()
                onShare(it)
            }
        )
    }
}

@Composable
private fun LastErrorCard(
    state: DiagnosticsUiState,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.diagnostics_last_error_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            if (state.lastError == null) {
                Text(
                    text = stringResource(R.string.diagnostics_no_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                ViewerErrorPanel(
                    error = state.lastError,
                    onFixAction = onErrorFix,
                    onCopyDiagnostics = onCopyDiagnostics
                )
            }
        }
    }
}

@Composable
private fun LatencyStatsCard(stats: LatencyStatsUi) {
    val dash = stringResource(R.string.settings_telemetry_dash)
    val decodeRenderText = if (stats.decodeMs != null && stats.renderMs != null) {
        stringResource(R.string.diagnostics_decode_render_value, stats.decodeMs, stats.renderMs)
    } else {
        dash
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(
                text = stringResource(R.string.diagnostics_latency_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            StatRow(
                label = stringResource(R.string.diagnostics_stat_e2e_median),
                value = stats.medianEndToEndMs?.let {
                    stringResource(R.string.diagnostics_ms_value, it.toInt())
                } ?: dash
            )
            StatRow(
                label = stringResource(R.string.diagnostics_stat_e2e_p95),
                value = stats.p95EndToEndMs?.let {
                    stringResource(R.string.diagnostics_ms_value, it.toInt())
                } ?: dash
            )
            StatRow(
                label = stringResource(R.string.diagnostics_stat_min_rtt),
                value = stats.minRttMs?.let {
                    stringResource(R.string.diagnostics_ms_value, it.toInt())
                } ?: dash
            )
            StatRow(
                label = stringResource(R.string.diagnostics_stat_decode_render),
                value = decodeRenderText
            )
            StatRow(
                label = stringResource(R.string.diagnostics_stat_frames),
                value = stringResource(
                    R.string.diagnostics_frames_value,
                    stats.renderedFrames,
                    stats.droppedFrames
                )
            )
            StatRow(
                label = stringResource(R.string.diagnostics_stat_channel),
                value = stats.dataChannelLabel ?: dash
            )
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun CapabilityReportCard(capabilities: List<CapabilityReportRowUi>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Text(
                text = stringResource(R.string.diagnostics_capabilities_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            if (capabilities.isEmpty()) {
                Text(
                    text = stringResource(R.string.diagnostics_capabilities_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                capabilities.forEachIndexed { index, row ->
                    CapabilityRow(row = row)
                    if (index < capabilities.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun CapabilityRow(row: CapabilityReportRowUi) {
    val (iconRes, tint, labelRes) = when (row.status) {
        CapabilitySupportStatus.Supported -> Triple(
            VeloCastIcons.CheckCircle,
            VeloCastTheme.colors.success,
            R.string.diagnostics_cap_supported
        )

        CapabilitySupportStatus.Degraded -> Triple(
            VeloCastIcons.Warning,
            VeloCastTheme.colors.warning,
            R.string.diagnostics_cap_degraded
        )

        CapabilitySupportStatus.Unsupported -> Triple(
            VeloCastIcons.Error,
            MaterialTheme.colorScheme.error,
            R.string.diagnostics_cap_unsupported
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(CapabilityIconSize)
        )
        Text(
            text = row.name,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelLarge,
            color = tint
        )
    }
}
