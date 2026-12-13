package com.mastersoft.velocast.host.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.designsystem.components.ChoiceOption
import com.mastersoft.velocast.designsystem.components.ChoiceRow
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.DiagnosticsLog
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.ui.navigation.LocalHostBottomOverlayPadding
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedDialog
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedEvent
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedLaunchChoice
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedUiState
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedViewModel
import com.mastersoft.velocast.host.ui.viewmodel.DiagnosticsAction
import com.mastersoft.velocast.launcher.shizuku.ShizukuGuidance
import java.text.DateFormat
import java.util.Date

private val AdvancedMaxWidth = 640.dp
private const val DEVICE_ID_PREVIEW_CHARS = 8
internal const val ADVANCED_LIST_TAG = "host_advanced_list"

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
    appVersion: String = "2.2.0",
    onOpenPrivacyAndLicences: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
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
@Suppress("UnusedParameter")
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
    appVersion: String = "2.2.0",
    onOpenPrivacyAndLicences: () -> Unit = {}
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AdvancedSectionsList(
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
private fun AdvancedSectionsList(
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
    val bottomOverlayPadding = LocalHostBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    LazyColumn(
        modifier = Modifier
            .widthIn(max = AdvancedMaxWidth)
            .fillMaxSize()
            .testTag(ADVANCED_LIST_TAG)
            .scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.md,
            bottom = Spacing.xxl + bottomOverlayPadding
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        item(key = "launch_method") { LaunchMethodCard(state.selectedChoice, onSelectMethod) }
        if (state.selectedChoice == AdvancedLaunchChoice.SHIZUKU) {
            item(key = "shizuku") {
                ShizukuDetailsCard(state, onShizukuAction) {
                    onDialogVisible(AdvancedDialog.SHIZUKU_GUIDE, true)
                }
            }
        }
        if (state.selectedChoice == AdvancedLaunchChoice.ROOT) {
            item(key = "root") {
                RootDetailsCard(state, onCheckRoot, onToggleRootServer, onToggleRootAutoStart)
            }
        }
        item(key = "paired_viewers") {
            PairedViewersCard(
                hasPairedViewer = state.hasPairedViewer,
                pairedViewerName = state.pairedViewerName,
                pairedAtEpochMs = state.pairedAtEpochMs,
                deviceId = state.deviceId,
                isBusy = state.isBusy
            ) {
                onDialogVisible(AdvancedDialog.REVOKE, true)
            }
        }
        item(key = "diagnostics") {
            DiagnosticsCard(
                entries = state.logEntries,
                onCopy = { onDiagnosticsAction(DiagnosticsAction.Copy(it)) },
                onShare = { onDiagnosticsAction(DiagnosticsAction.Share(it)) },
                onClear = { onDiagnosticsAction(DiagnosticsAction.Clear) }
            )
        }
        item(key = "reset") {
            ResetSetupCard(state.isBusy) { onDialogVisible(AdvancedDialog.RESET, true) }
        }
        item(key = "about") { AboutAndLicencesCard(appVersion, onOpenPrivacyAndLicences) }
    }
}

@Composable
private fun LaunchMethodCard(
    selected: AdvancedLaunchChoice,
    onSelect: (AdvancedLaunchChoice) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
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
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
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
                onSelect = {
                    haptics.tick()
                    onSelect(it)
                }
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
    val haptics = rememberVeloCastHaptics()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.advanced_diagnostics_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            DiagnosticsLog(
                entries = entries,
                onCopy = {
                    haptics.confirm()
                    onCopy(it)
                },
                onShare = {
                    haptics.tick()
                    onShare(it)
                }
            )
            TextButton(
                onClick = {
                    haptics.tick()
                    onClear()
                },
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.advanced_clear_logs))
            }
        }
    }
}

@Composable
private fun ResetSetupCard(isBusy: Boolean, onRequestReset: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.advanced_reset_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.advanced_reset_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FilledTonalButton(
                onClick = {
                    haptics.tick()
                    onRequestReset()
                },
                enabled = !isBusy,
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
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
    val haptics = rememberVeloCastHaptics()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.host_about_section_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.host_about_version, appVersion),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = stringResource(R.string.host_about_licence_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FilledTonalButton(
                onClick = {
                    haptics.tick()
                    onOpenPrivacyAndLicences()
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.host_about_open_privacy_licences))
            }
        }
    }
}

@Composable
internal fun PairedViewerSummaryText(viewerName: String?, pairedAtEpochMs: Long?) {
    val label = viewerName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.status_paired_viewer_unknown_name)
    Text(
        text = label,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Medium
    )
    pairedAtEpochMs?.let { epoch ->
        val formatted = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(epoch))
        Text(
            text = stringResource(R.string.status_paired_at, formatted),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun DeviceIdPill(deviceId: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
    ) {
        Text(
            text = stringResource(
                R.string.advanced_device_id,
                deviceId.take(DEVICE_ID_PREVIEW_CHARS)
            ),
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs)
        )
    }
}
