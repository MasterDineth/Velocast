package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.ProgressStepItem
import com.mastersoft.velocast.designsystem.components.ProgressSteps
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.ConnectingEvent
import com.mastersoft.velocast.ui.viewmodel.ConnectingUiState
import com.mastersoft.velocast.ui.viewmodel.ConnectingViewModel

private val CardBorderWidth = 1.dp
private const val CARD_BORDER_ALPHA = 0.6f

/** Stateful Connecting destination driven by [ConnectingViewModel] (`S13B`). */
@Composable
fun ConnectingScreen(
    viewModel: ConnectingViewModel,
    onStreamingReady: (String) -> Unit,
    onReturnToDevices: () -> Unit,
    onNavigateToRescueGuide: () -> Unit,
    onNavigateToAddDevice: (PairingOption) -> Unit,
    onNavigateToSettings: () -> Unit,
    onShowDiagnosticsCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ConnectingEvent.NavigateToViewer -> onStreamingReady(event.deviceId)
                ConnectingEvent.ReturnToDevices -> onReturnToDevices()
                ConnectingEvent.NavigateToRescueGuide -> onNavigateToRescueGuide()
                is ConnectingEvent.NavigateToAddDevice -> onNavigateToAddDevice(event.option)
                ConnectingEvent.NavigateToSettings -> onNavigateToSettings()
                ConnectingEvent.ShowDiagnosticsCopied -> onShowDiagnosticsCopied()
            }
        }
    }

    ConnectingContent(
        state = state,
        onCancel = viewModel::onCancel,
        onErrorFix = viewModel::onErrorFix,
        onCopyDiagnostics = viewModel::onCopyDiagnostics,
        modifier = modifier
    )
}

/** Stateless Connecting progress view with progress ring, 4 steps, timeout ErrorPanel, and Cancel. */
@Composable
fun ConnectingContent(
    state: ConnectingUiState,
    onCancel: () -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val displayName = state.deviceName.ifBlank {
        stringResource(R.string.devices_unknown_model)
    }
    val progressSteps = state.steps.map { item ->
        ProgressStepItem(
            title = stringResource(item.titleRes),
            state = item.state
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = Spacing.md,
                end = Spacing.md,
                top = Spacing.md,
                bottom = Spacing.xl
            ),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg)
    ) {
        Text(
            text = stringResource(R.string.connecting_title, displayName),
            style = MaterialTheme.typography.headlineMedium
        )
        ConnectingStepsCard(progressSteps = progressSteps)
        state.activeError?.let { model ->
            ViewerErrorPanel(
                error = model,
                onFixAction = onErrorFix,
                onCopyDiagnostics = onCopyDiagnostics
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        OutlinedButton(
            onClick = onCancel,
            shape = CircleShape,
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
            ),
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
private fun ConnectingStepsCard(progressSteps: List<ProgressStepItem>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = CardBorderWidth,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = CARD_BORDER_ALPHA)
        ),
        shadowElevation = Spacing.xxs
    ) {
        ProgressSteps(
            steps = progressSteps,
            modifier = Modifier.padding(Spacing.md)
        )
    }
}
