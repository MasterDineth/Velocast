package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.SettingsEvent
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel

/** Stateful Data & Diagnostics settings screen (`S18C`). */
@Composable
fun SettingsDataDiagnosticsScreen(
    viewModel: SettingsViewModel,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event == SettingsEvent.NavigateToDiagnostics) {
                onOpenDiagnostics()
            }
        }
    }

    SettingsDataDiagnosticsContent(
        state = state,
        onPreferenceAction = viewModel::onPreferenceAction,
        onOpenDiagnostics = viewModel::onOpenDiagnostics,
        modifier = modifier
    )
}

/** Stateless Data & Diagnostics screen covering clipboard sync, recovery, methods, and logs. */
@Composable
fun SettingsDataDiagnosticsContent(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit,
    onOpenDiagnostics: () -> Unit,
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
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "data_toggles") {
            DataTogglesCard(state = state, onPreferenceAction = onPreferenceAction)
        }
        item(key = "start_methods") {
            SupportedStartMethodsCard()
        }
        item(key = "diagnostics_card") {
            DiagnosticsEntryCard(onOpenDiagnostics = onOpenDiagnostics)
        }
    }
}

@Composable
private fun DataTogglesCard(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    SettingsExpressiveCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            ToggleRow(
                title = stringResource(R.string.settings_clipboard_host_to_viewer_title),
                supportingText = stringResource(
                    R.string.settings_clipboard_host_to_viewer_subtitle
                ),
                checked = state.clipboardHostToViewerEnabled,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetClipboardHostToViewer(it))
                }
            )
            SettingsSubtleDivider()
            ToggleRow(
                title = stringResource(R.string.settings_file_recovery_title),
                supportingText = stringResource(R.string.settings_file_recovery_subtitle),
                checked = state.fileRecoveryEnabled,
                onCheckedChange = {
                    onPreferenceAction(SettingsPreferenceAction.SetFileRecoveryEnabled(it))
                }
            )
        }
    }
}

@Composable
private fun SupportedStartMethodsCard() {
    SettingsExpressiveCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = stringResource(R.string.settings_start_methods_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.settings_advanced_methods_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DiagnosticsEntryCard(onOpenDiagnostics: () -> Unit) {
    SettingsExpressiveCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text(
                    text = stringResource(R.string.settings_diagnostics_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = stringResource(R.string.settings_diagnostics_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SettingsPillActionButton(
                label = stringResource(R.string.settings_open_diagnostics),
                onClick = onOpenDiagnostics
            )
        }
    }
}
