package com.mastersoft.velocast.host.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.mastersoft.velocast.designsystem.components.ChoiceOption
import com.mastersoft.velocast.designsystem.components.ChoiceRow
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.DiagnosticsLog
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedDialog
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedEvent
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedLaunchChoice
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedUiState
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedViewModel
import com.mastersoft.velocast.host.ui.viewmodel.DiagnosticsAction
import com.mastersoft.velocast.launcher.shizuku.ShizukuGuidance

private val AdvancedMaxWidth = 640.dp

/** Stateful Advanced destination collecting [AdvancedViewModel]. */
@Composable
fun AdvancedScreen(
    viewModel: AdvancedViewModel,
    onOpenUrl: (String) -> Boolean,
    onLaunchIntent: (Intent) -> Boolean,
    onCopyDiagnostics: (String) -> Unit,
    onShareDiagnostics: (String) -> Unit,
    onResetCompleted: () -> Unit,
    modifier: Modifier = Modifier,
    appVersion: String = "2.1.0",
    onOpenPrivacyAndLicences: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is AdvancedEvent.OpenUrl -> {
                    if (!onOpenUrl(event.url)) {
                        snackbarHostState.showSnackbar(
                            resources.getString(R.string.shizuku_no_browser)
                        )
                    }
                }

                is AdvancedEvent.LaunchIntent -> {
                    if (!onLaunchIntent(event.intent) && !onOpenUrl(event.fallbackUrl)) {
                        snackbarHostState.showSnackbar(
                            resources.getString(R.string.shizuku_no_browser)
                        )
                    }
                }

                is AdvancedEvent.CopyText -> onCopyDiagnostics(event.text)

                is AdvancedEvent.ShareText -> onShareDiagnostics(event.text)

                AdvancedEvent.NavigateToFirstRun -> onResetCompleted()

                is AdvancedEvent.ShowFeedback -> {
                    val msg = event.messageRes?.let { resources.getString(it) } ?: event.text
                    if (!msg.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(msg)
                    }
                }
            }
        }
    }

    AdvancedContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onSelectMethod = viewModel::selectLaunchMethod,
        onShizukuAction = viewModel::performShizukuAction,
        onCheckRoot = viewModel::checkRootAndRefresh,
        onToggleRootServer = viewModel::toggleRootServer,
        onToggleRootAutoStart = viewModel::toggleRootAutoStart,
        onDialogVisible = viewModel::setDialogVisible,
        onConfirmRevoke = viewModel::confirmRevokePairedViewer,
        onConfirmReset = viewModel::confirmResetAll,
        onDiagnosticsAction = viewModel::onDiagnosticsAction,
        onOpenUrl = onOpenUrl,
        modifier = modifier,
        appVersion = appVersion,
        onOpenPrivacyAndLicences = onOpenPrivacyAndLicences
    )
}

/** Stateless Advanced UI for launch methods (ADB, Shizuku, Root), Revoke, Logs, and Reset. */
@Composable
fun AdvancedContent(
    state: AdvancedUiState,
    snackbarHostState: SnackbarHostState,
    onSelectMethod: (AdvancedLaunchChoice) -> Unit,
    onShizukuAction: () -> Unit,
    onCheckRoot: () -> Unit,
    onToggleRootServer: () -> Unit,
    onToggleRootAutoStart: (Boolean) -> Unit,
    onDialogVisible: (AdvancedDialog, Boolean) -> Unit,
    onConfirmRevoke: () -> Unit,
    onConfirmReset: () -> Unit,
    onDiagnosticsAction: (DiagnosticsAction) -> Unit,
    onOpenUrl: (String) -> Boolean,
    modifier: Modifier = Modifier,
    appVersion: String = "2.1.0",
    onOpenPrivacyAndLicences: () -> Unit = {}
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
            AdvancedBodyColumn(
                state = state,
                onSelectMethod = onSelectMethod,
                onShizukuAction = onShizukuAction,
                onCheckRoot = onCheckRoot,
                onToggleRootServer = onToggleRootServer,
                onToggleRootAutoStart = onToggleRootAutoStart,
                onDialogVisible = onDialogVisible,
                onDiagnosticsAction = onDiagnosticsAction,
                appVersion = appVersion,
                onOpenPrivacyAndLicences = onOpenPrivacyAndLicences
            )
        }
    }

    AdvancedConfirmationDialogs(
        state = state,
        onDismissRevoke = { onDialogVisible(AdvancedDialog.REVOKE, false) },
        onConfirmRevoke = onConfirmRevoke,
        onDismissReset = { onDialogVisible(AdvancedDialog.RESET, false) },
        onConfirmReset = onConfirmReset,
        onDismissShizukuGuide = { onDialogVisible(AdvancedDialog.SHIZUKU_GUIDE, false) },
        onOpenShizukuSetup = {
            onDialogVisible(AdvancedDialog.SHIZUKU_GUIDE, false)
            onOpenUrl(ShizukuGuidance.SETUP_GUIDE_URL)
        },
        onOpenShizukuDownload = {
            onDialogVisible(AdvancedDialog.SHIZUKU_GUIDE, false)
            onOpenUrl(ShizukuGuidance.DOWNLOAD_URL)
        }
    )
}

@Composable
private fun AdvancedBodyColumn(
    state: AdvancedUiState,
    onSelectMethod: (AdvancedLaunchChoice) -> Unit,
    onShizukuAction: () -> Unit,
    onCheckRoot: () -> Unit,
    onToggleRootServer: () -> Unit,
    onToggleRootAutoStart: (Boolean) -> Unit,
    onDialogVisible: (AdvancedDialog, Boolean) -> Unit,
    onDiagnosticsAction: (DiagnosticsAction) -> Unit,
    appVersion: String,
    onOpenPrivacyAndLicences: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(max = AdvancedMaxWidth)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Text(
            text = stringResource(R.string.advanced_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() }
        )
        LaunchMethodCard(
            selected = state.selectedChoice,
            onSelect = onSelectMethod
        )
        if (state.selectedChoice == AdvancedLaunchChoice.SHIZUKU) {
            ShizukuDetailsCard(
                state = state,
                onAction = onShizukuAction,
                onShowGuide = { onDialogVisible(AdvancedDialog.SHIZUKU_GUIDE, true) }
            )
        }
        if (state.selectedChoice == AdvancedLaunchChoice.ROOT) {
            RootDetailsCard(
                state = state,
                onCheckRoot = onCheckRoot,
                onToggleRootServer = onToggleRootServer,
                onToggleRootAutoStart = onToggleRootAutoStart
            )
        }
        PairedViewersCard(
            hasPairedViewer = state.hasPairedViewer,
            deviceId = state.deviceId,
            isBusy = state.isBusy,
            onRequestRevoke = { onDialogVisible(AdvancedDialog.REVOKE, true) }
        )
        DiagnosticsCard(
            entries = state.logEntries,
            onCopy = { onDiagnosticsAction(DiagnosticsAction.Copy(it)) },
            onShare = { onDiagnosticsAction(DiagnosticsAction.Share(it)) },
            onClear = { onDiagnosticsAction(DiagnosticsAction.Clear) }
        )
        ResetSetupCard(
            isBusy = state.isBusy,
            onRequestReset = { onDialogVisible(AdvancedDialog.RESET, true) }
        )
        AboutAndLicencesCard(
            appVersion = appVersion,
            onOpenPrivacyAndLicences = onOpenPrivacyAndLicences
        )
    }
}

@Composable
private fun LaunchMethodCard(
    selected: AdvancedLaunchChoice,
    onSelect: (AdvancedLaunchChoice) -> Unit
) {
    val options = listOf(
        ChoiceOption(
            value = AdvancedLaunchChoice.ADB,
            label = stringResource(R.string.advanced_method_adb_title),
            supportingText = stringResource(R.string.advanced_method_adb_desc)
        ),
        ChoiceOption(
            value = AdvancedLaunchChoice.SHIZUKU,
            label = stringResource(R.string.advanced_method_shizuku_title),
            supportingText = stringResource(R.string.advanced_method_shizuku_desc)
        ),
        ChoiceOption(
            value = AdvancedLaunchChoice.ROOT,
            label = stringResource(R.string.advanced_method_root_title),
            supportingText = stringResource(R.string.advanced_method_root_desc)
        )
    )
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            ChoiceRow(
                title = stringResource(R.string.advanced_launch_method_title),
                supportingText = stringResource(R.string.advanced_launch_method_desc),
                options = options,
                selectedValue = selected,
                onSelect = onSelect
            )
            if (selected != AdvancedLaunchChoice.ROOT) {
                Box(modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs)) {
                    RootSecurityWarningBanner()
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsCard(
    entries: List<DiagnosticLogEntry>,
    onCopy: (List<DiagnosticLogEntry>) -> Unit,
    onShare: (List<DiagnosticLogEntry>) -> Unit,
    onClear: () -> Unit
) {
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
                text = stringResource(R.string.advanced_diagnostics_title),
                style = MaterialTheme.typography.titleMedium
            )
            DiagnosticsLog(
                entries = entries,
                onCopy = onCopy,
                onShare = onShare
            )
            TextButton(
                onClick = onClear,
                modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.advanced_clear_logs))
            }
        }
    }
}

@Composable
private fun ResetSetupCard(isBusy: Boolean, onRequestReset: () -> Unit) {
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
                text = stringResource(R.string.advanced_reset_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(R.string.advanced_reset_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onRequestReset,
                enabled = !isBusy,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.advanced_reset_button))
            }
        }
    }
}

@Composable
private fun AboutAndLicencesCard(appVersion: String, onOpenPrivacyAndLicences: () -> Unit) {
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
                text = stringResource(R.string.host_about_section_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(R.string.host_about_version, appVersion),
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = stringResource(R.string.host_about_licence_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = onOpenPrivacyAndLicences,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.host_about_open_privacy_licences))
            }
        }
    }
}
