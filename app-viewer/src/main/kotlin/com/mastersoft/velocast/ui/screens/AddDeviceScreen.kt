package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.ui.components.QrCodeSurface
import com.mastersoft.velocast.ui.components.SecureWindowEffect
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.AddDeviceEvent
import com.mastersoft.velocast.ui.viewmodel.AddDeviceUiState
import com.mastersoft.velocast.ui.viewmodel.AddDeviceViewModel

/** Stateful Add Old Phone pairing wizard collecting [AddDeviceViewModel]. */
@Composable
fun AddDeviceScreen(
    viewModel: AddDeviceViewModel,
    onNavigateToPrepareCheck: (String) -> Unit,
    onNavigateToRescueGuide: () -> Unit,
    onShowDiagnosticsCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is AddDeviceEvent.NavigateToPrepareCheck ->
                    onNavigateToPrepareCheck(event.deviceId)

                AddDeviceEvent.NavigateToRescueGuide -> onNavigateToRescueGuide()

                AddDeviceEvent.ShowDiagnosticsCopied -> onShowDiagnosticsCopied()
            }
        }
    }

    LaunchedEffect(state.selectedOption) {
        if (shouldAutoStartQr(state)) {
            viewModel.startQrPairing()
        }
    }

    AddDeviceContent(
        state = state,
        onSelectOption = viewModel::selectOption,
        onStartQrPairing = viewModel::startQrPairing,
        onHostChanged = viewModel::onHostChanged,
        onPortChanged = viewModel::onPortChanged,
        onCodeChanged = viewModel::onCodeChanged,
        onPairWithCode = viewModel::pairWithCode,
        onRequestUsbPermission = viewModel::requestUsbPermission,
        onConnectUsb = viewModel::connectUsb,
        onOpenRescueGuide = viewModel::onOpenRescueGuide,
        onErrorFix = viewModel::onErrorFix,
        modifier = modifier
    )
}

/** Stateless Add Old Phone wizard layout supporting QR, 6-digit code, and USB OTG options. */
@Composable
fun AddDeviceContent(
    state: AddDeviceUiState,
    onSelectOption: (PairingOption) -> Unit,
    onStartQrPairing: () -> Unit,
    onHostChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit,
    onCodeChanged: (String) -> Unit,
    onPairWithCode: () -> Unit,
    onRequestUsbPermission: () -> Unit,
    onConnectUsb: () -> Unit,
    onOpenRescueGuide: () -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    modifier: Modifier = Modifier
) {
    SecureWindowEffect(enabled = state.selectedOption == PairingOption.CODE)

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        StepIndicator(
            currentStep = state.currentStep,
            totalSteps = state.totalSteps,
            numbered = true,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        PairingOptionSelector(
            selected = state.selectedOption,
            onSelect = onSelectOption
        )

        state.error?.let { error ->
            ViewerErrorPanel(
                error = error,
                onFixAction = onErrorFix,
                onCopyDiagnostics = { onErrorFix(ErrorFixAction.CopyDiagnostics) }
            )
        }

        when (state.selectedOption) {
            PairingOption.QR -> QrPairingSection(
                qrPayloadText = state.qrPayloadText,
                isListening = state.isListeningQr,
                onRegenerate = onStartQrPairing
            )

            PairingOption.CODE -> CodePairingSection(
                state = state,
                onHostChanged = onHostChanged,
                onPortChanged = onPortChanged,
                onCodeChanged = onCodeChanged,
                onPairWithCode = onPairWithCode
            )

            PairingOption.USB -> UsbPairingSection(
                usbState = state.usbState,
                isBusy = state.isBusy,
                onRequestPermission = onRequestUsbPermission,
                onConnectUsb = onConnectUsb
            )
        }

        TextButton(
            onClick = onOpenRescueGuide,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
        ) {
            Text(text = stringResource(R.string.add_device_rescue_link))
        }
    }
}

@Composable
private fun PairingOptionSelector(selected: PairingOption, onSelect: (PairingOption) -> Unit) {
    val options = listOf(
        PairingOption.QR to R.string.add_device_option_qr,
        PairingOption.CODE to R.string.add_device_option_code,
        PairingOption.USB to R.string.add_device_option_usb
    )
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (option, labelRes) ->
            SegmentedButton(
                selected = selected == option,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun QrPairingSection(
    qrPayloadText: String?,
    isListening: Boolean,
    onRegenerate: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Text(
                text = stringResource(R.string.add_device_qr_instructions),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (qrPayloadText != null) {
                QrCodeSurface(payload = qrPayloadText)
            }
            if (isListening) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = stringResource(R.string.add_device_qr_listening),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            OutlinedButton(
                onClick = onRegenerate,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(
                    text = stringResource(
                        if (qrPayloadText == null) {
                            R.string.add_device_qr_start
                        } else {
                            R.string.add_device_qr_regenerate
                        }
                    )
                )
            }
        }
    }
}

@Composable
private fun CodePairingSection(
    state: AddDeviceUiState,
    onHostChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit,
    onCodeChanged: (String) -> Unit,
    onPairWithCode: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.add_device_code_instructions),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HostAndPortFields(
                state = state,
                onHostChanged = onHostChanged,
                onPortChanged = onPortChanged
            )
            OutlinedTextField(
                value = state.codeInput,
                onValueChange = onCodeChanged,
                label = { Text(text = stringResource(R.string.add_device_code_label)) },
                isError = state.codeErrorRes != null,
                supportingText = state.codeErrorRes?.let { res -> { Text(stringResource(res)) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done
                ),
                modifier = Modifier.fillMaxWidth()
            )
            if (state.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Button(
                onClick = onPairWithCode,
                enabled = !state.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(text = stringResource(R.string.add_device_pair_button))
            }
        }
    }
}

@Composable
private fun HostAndPortFields(
    state: AddDeviceUiState,
    onHostChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        OutlinedTextField(
            value = state.hostInput,
            onValueChange = onHostChanged,
            label = { Text(text = stringResource(R.string.add_device_host_label)) },
            isError = state.hostErrorRes != null,
            supportingText = state.hostErrorRes?.let { res ->
                { Text(stringResource(res)) }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.weight(2f)
        )
        OutlinedTextField(
            value = state.portInput,
            onValueChange = onPortChanged,
            label = { Text(text = stringResource(R.string.add_device_port_label)) },
            isError = state.portErrorRes != null,
            supportingText = state.portErrorRes?.let { res ->
                { Text(stringResource(res)) }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Next
            ),
            modifier = Modifier.weight(1f)
        )
    }
}

private fun shouldAutoStartQr(state: AddDeviceUiState): Boolean =
    state.selectedOption == PairingOption.QR &&
        state.qrPayloadText == null &&
        !state.isListeningQr &&
        state.error == null
