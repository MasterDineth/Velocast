package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.DiagnosticsLog
import com.mastersoft.velocast.designsystem.components.ProgressStepItem
import com.mastersoft.velocast.designsystem.components.ProgressSteps
import com.mastersoft.velocast.designsystem.components.StepState
import com.mastersoft.velocast.designsystem.components.ToggleRow
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper

/** Connecting progress destination driven by [CoordinatorState]. */
@Composable
fun ConnectingScreen(
    deviceName: String,
    coordinatorState: CoordinatorState,
    onStreamingReady: () -> Unit,
    onCancel: () -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = coordinatorState as? CoordinatorState.Active
    val sessionState = active?.sessionState

    LaunchedEffect(sessionState) {
        if (sessionState is SessionState.Streaming) {
            onStreamingReady()
        }
    }

    val steps = buildConnectingSteps(sessionState)
    val error = when (sessionState) {
        is SessionState.Failed -> ViewerErrorMapper.map(sessionState.error)
        is SessionState.Reconnecting -> ViewerErrorMapper.map(sessionState.lastError)
        else -> null
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Text(
            text = stringResource(R.string.connecting_title, deviceName),
            style = MaterialTheme.typography.headlineMedium
        )
        ProgressSteps(steps = steps)
        error?.let { model ->
            ViewerErrorPanel(
                error = model,
                onFixAction = onErrorFix,
                onCopyDiagnostics = onCopyDiagnostics
            )
        }
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(text = stringResource(R.string.action_cancel))
        }
    }
}

@Composable
private fun buildConnectingSteps(sessionState: SessionState?): List<ProgressStepItem> {
    val stage = when (sessionState) {
        is SessionState.Discovering, is SessionState.Connecting -> 0
        is SessionState.StartingServer, is SessionState.Handshaking -> 1
        is SessionState.Streaming -> 3
        is SessionState.Reconnecting -> 1
        else -> 0
    }
    val titles = listOf(
        stringResource(R.string.connecting_step_found),
        stringResource(R.string.connecting_step_authenticated),
        stringResource(R.string.connecting_step_starting),
        stringResource(R.string.connecting_step_waking)
    )
    return titles.mapIndexed { index, title ->
        val stepState = when {
            index < stage -> StepState.Done
            index == stage -> StepState.Current
            else -> StepState.Pending
        }
        ProgressStepItem(title = title, state = stepState)
    }
}

/** Bridge destination handing off an active mirror session to [MirrorActivity]. */
@Composable
fun ViewerBridgeScreen(
    deviceName: String,
    onOpenMirrorSurface: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Text(
            text = stringResource(R.string.viewer_title, deviceName),
            style = MaterialTheme.typography.headlineMedium
        )
        Button(
            onClick = onOpenMirrorSurface,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(text = stringResource(R.string.viewer_open_surface))
        }
        OutlinedButton(
            onClick = onDisconnect,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(text = stringResource(R.string.action_disconnect))
        }
    }
}

/** Rescue guide destination (OTG mouse walkthrough + direct USB pairing entry). */
@Composable
fun RescueGuideScreen(onPairWithUsb: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Text(
            text = stringResource(R.string.rescue_guide_title),
            style = MaterialTheme.typography.headlineMedium
        )
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium
        ) {
            Text(
                text = stringResource(R.string.rescue_guide_intro),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(Spacing.md)
            )
        }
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

/** Settings destination with auto-connect, onboarding replay, and diagnostics link. */
@Composable
fun SettingsScreen(
    autoConnectEnabled: Boolean,
    onAutoConnectChanged: (Boolean) -> Unit,
    onReopenOnboarding: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium
        )
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium
        ) {
            Column {
                ToggleRow(
                    title = stringResource(R.string.settings_auto_connect_title),
                    supportingText = stringResource(R.string.settings_auto_connect_subtitle),
                    checked = autoConnectEnabled,
                    onCheckedChange = onAutoConnectChanged
                )
            }
        }
        TextButton(
            onClick = onReopenOnboarding,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(text = stringResource(R.string.settings_reopen_onboarding))
        }
        OutlinedButton(
            onClick = onOpenDiagnostics,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(text = stringResource(R.string.settings_open_diagnostics))
        }
    }
}

/** Diagnostics destination rendering redacted log lines via `:designsystem`'s [DiagnosticsLog]. */
@Composable
fun DiagnosticsScreen(
    entries: List<DiagnosticLogEntry>,
    onCopy: (List<DiagnosticLogEntry>) -> Unit,
    onShare: (List<DiagnosticLogEntry>) -> Unit,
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
            text = stringResource(R.string.diagnostics_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        DiagnosticsLog(
            entries = entries,
            onCopy = onCopy,
            onShare = onShare
        )
    }
}
