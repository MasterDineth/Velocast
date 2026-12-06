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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.components.StatusChip
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperEvent
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperUiState
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperViewModel

private val PairingMaxWidth = 600.dp
private val StepBadgeSize = 32.dp

/** Stateful Pairing helper destination collecting [PairingHelperViewModel]. */
@Composable
fun PairingHelperScreen(
    viewModel: PairingHelperViewModel,
    onLaunchSettings: (Intent) -> Boolean,
    onBack: () -> Unit,
    onPairingCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is PairingHelperEvent.LaunchWirelessDebuggingIntent -> {
                    if (!onLaunchSettings(event.intent)) {
                        snackbarHostState.showSnackbar(
                            resources.getString(R.string.prepare_settings_unavailable)
                        )
                    }
                }

                PairingHelperEvent.SettingsUnavailable -> snackbarHostState.showSnackbar(
                    resources.getString(R.string.prepare_settings_unavailable)
                )

                PairingHelperEvent.PairingCompleted -> onPairingCompleted()
            }
        }
    }

    PairingHelperContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onBack = onBack,
        onOpenWirelessDebugging = viewModel::openWirelessDebugging,
        onDone = viewModel::continueToPrepare,
        modifier = modifier
    )
}

/** Stateless Pairing helper UI showing numbered steps and Wireless debugging launcher. */
@Composable
fun PairingHelperContent(
    state: PairingHelperUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onOpenWirelessDebugging: () -> Unit,
    onDone: () -> Unit,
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
            PairingHelperBody(
                state = state,
                onBack = onBack,
                onOpenWirelessDebugging = onOpenWirelessDebugging,
                onDone = onDone
            )
        }
    }
}

@Composable
private fun PairingHelperBody(
    state: PairingHelperUiState,
    onBack: () -> Unit,
    onOpenWirelessDebugging: () -> Unit,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(max = PairingMaxWidth)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        PairingTopHeader(
            currentStep = state.currentStep,
            totalSteps = state.totalSteps,
            onBack = onBack
        )
        Text(
            text = stringResource(R.string.pairing_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            text = stringResource(R.string.pairing_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!state.hasWifi) {
            PairingWifiWarning()
        }
        PairingStepsList()
        PairingStatusBanner(isPaired = state.isPaired)
        Button(
            onClick = onOpenWirelessDebugging,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.pairing_open_wireless_debugging))
        }
        if (state.isPaired) {
            OutlinedButton(
                onClick = onDone,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.pairing_done_button))
            }
        }
    }
}

@Composable
private fun PairingStepsList() {
    PairingStepCard(
        number = 1,
        title = stringResource(R.string.pairing_step1_title),
        body = stringResource(R.string.pairing_step1_body)
    )
    PairingStepCard(
        number = 2,
        title = stringResource(R.string.pairing_step2_title),
        body = stringResource(R.string.pairing_step2_body)
    )
    PairingStepCard(
        number = 3,
        title = stringResource(R.string.pairing_step3_title),
        body = stringResource(R.string.pairing_step3_body)
    )
}

@Composable
private fun PairingTopHeader(currentStep: Int, totalSteps: Int, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(Spacing.minTouchTarget)
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.ArrowBack),
                contentDescription = stringResource(R.string.pairing_done_button)
            )
        }
        StepIndicator(
            currentStep = currentStep,
            totalSteps = totalSteps,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PairingWifiWarning() {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.Warning),
                contentDescription = null,
                modifier = Modifier.size(Spacing.lg)
            )
            Text(
                text = stringResource(R.string.pairing_wifi_missing),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun PairingStepCard(number: Int, title: String, body: String) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            verticalAlignment = Alignment.Top
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(StepBadgeSize)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = number.toString(),
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PairingStatusBanner(isPaired: Boolean) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isPaired) {
            VeloCastTheme.colors.successContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusChip(
                status = if (isPaired) DeviceStatus.Ready else DeviceStatus.Connecting
            )
            Text(
                text = stringResource(
                    if (isPaired) {
                        R.string.pairing_completed_status
                    } else {
                        R.string.pairing_waiting_status
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (isPaired) {
                    VeloCastTheme.colors.onSuccessContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}
