package com.mastersoft.velocast.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.components.QrCodeSurface
import com.mastersoft.velocast.ui.components.SecureWindowEffect
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.AddDeviceEvent
import com.mastersoft.velocast.ui.viewmodel.AddDeviceUiState
import com.mastersoft.velocast.ui.viewmodel.AddDeviceViewModel
import kotlin.math.abs

private val SegmentCheckIconSize = 16.dp
private val ProgressTrackHeight = 8.dp
private const val PILL_SPRING_DAMPING = 0.78f
private const val PILL_STRETCH_FACTOR = 0.14f
private const val SLIDE_OFFSET_DIVISOR = 3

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
    val haptics = rememberVeloCastHaptics()
    LaunchedEffect(state.error) {
        if (state.error != null) haptics.reject()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(
                start = Spacing.md,
                end = Spacing.md,
                top = Spacing.md,
                bottom = Spacing.xl
            ),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg)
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

        AddDeviceOptionContent(
            state = state,
            onStartQrPairing = onStartQrPairing,
            onHostChanged = onHostChanged,
            onPortChanged = onPortChanged,
            onCodeChanged = onCodeChanged,
            onPairWithCode = onPairWithCode,
            onRequestUsbPermission = onRequestUsbPermission,
            onConnectUsb = onConnectUsb
        )

        TextButton(
            onClick = onOpenRescueGuide,
            shape = CircleShape,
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
private fun AddDeviceOptionContent(
    state: AddDeviceUiState,
    onStartQrPairing: () -> Unit,
    onHostChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit,
    onCodeChanged: (String) -> Unit,
    onPairWithCode: () -> Unit,
    onRequestUsbPermission: () -> Unit,
    onConnectUsb: () -> Unit
) {
    val reduceMotion = VeloCastTheme.motion.reduceMotion
    val durationMs = VeloCastTheme.motion.mediumDurationMs
    AnimatedContent(
        targetState = state.selectedOption,
        transitionSpec = {
            if (reduceMotion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val forward = targetState.ordinal >= initialState.ordinal
                val slideSpec = tween<IntOffset>(durationMillis = durationMs)
                val fadeSpec = tween<Float>(durationMillis = durationMs)
                val enter = slideInHorizontally(slideSpec) { w ->
                    if (forward) w / SLIDE_OFFSET_DIVISOR else -w / SLIDE_OFFSET_DIVISOR
                } + fadeIn(fadeSpec)
                val exit = slideOutHorizontally(slideSpec) { w ->
                    if (forward) -w / SLIDE_OFFSET_DIVISOR else w / SLIDE_OFFSET_DIVISOR
                } + fadeOut(fadeSpec)
                enter togetherWith exit
            }
        },
        label = "addDeviceOptionContent"
    ) { option ->
        when (option) {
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
    }
}

@Composable
private fun PairingOptionSelector(selected: PairingOption, onSelect: (PairingOption) -> Unit) {
    val options = listOf(
        PairingOption.QR to R.string.add_device_option_qr,
        PairingOption.CODE to R.string.add_device_option_code,
        PairingOption.USB to R.string.add_device_option_usb
    )
    val selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val animSpec = if (VeloCastTheme.motion.reduceMotion) {
        snap<Float>()
    } else {
        spring(dampingRatio = PILL_SPRING_DAMPING, stiffness = Spring.StiffnessMediumLow)
    }
    val animatedIndex by animateFloatAsState(
        selectedIndex.toFloat(),
        animSpec,
        label = "pairingPill"
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(Spacing.xxs)) {
            val gap = Spacing.xxs
            val slotWidth = (maxWidth - gap * (options.size - 1)) / options.size
            val directionSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
            val stepPx = with(LocalDensity.current) { (slotWidth + gap).toPx() }
            val haptics = rememberVeloCastHaptics()
            Box(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Box(
                    modifier = Modifier.align(Alignment.CenterStart).width(slotWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = directionSign * animatedIndex * stepPx
                            val dist = abs(animatedIndex - selectedIndex).coerceIn(0f, 1f)
                            scaleX = 1f + (dist * PILL_STRETCH_FACTOR)
                        }
                        .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    options.forEach { (option, labelRes) ->
                        PairingOptionChip(
                            label = stringResource(labelRes),
                            selected = selected == option,
                            onClick = {
                                haptics.tick()
                                onSelect(option)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PairingOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorSpec = if (VeloCastTheme.motion.reduceMotion) {
        snap<Color>()
    } else {
        tween(VeloCastTheme.motion.shortDurationMs)
    }
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = colorSpec,
        label = "pairingOptionFg"
    )
    Surface(
        selected = selected,
        onClick = onClick,
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = contentColor,
        modifier = modifier
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .semantics { role = Role.Tab }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selected) {
                Icon(
                    painter = painterResource(VeloCastIcons.Check),
                    contentDescription = null,
                    modifier = Modifier.size(SegmentCheckIconSize)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun QrPairingSection(
    qrPayloadText: String?,
    isListening: Boolean,
    onRegenerate: () -> Unit
) {
    AddDeviceExpressiveCard {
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
                color = MaterialTheme.colorScheme.onSurface
            )
            if (qrPayloadText != null) {
                QrPayloadFrame(qrPayloadText = qrPayloadText)
            }
            if (isListening) {
                QrListeningIndicator()
            }
            OutlinedButton(
                onClick = onRegenerate,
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
private fun QrPayloadFrame(qrPayloadText: String) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        QrCodeSurface(payload = qrPayloadText, modifier = Modifier.padding(Spacing.md))
    }
}

@Composable
private fun QrListeningIndicator() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(ProgressTrackHeight)
                .clip(CircleShape)
        )
        Text(
            text = stringResource(R.string.add_device_qr_listening),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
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
    AddDeviceExpressiveCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Text(
                text = stringResource(R.string.add_device_code_instructions),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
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
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = FontFamily.Monospace
                ),
                shape = MaterialTheme.shapes.medium,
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
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ProgressTrackHeight)
                        .clip(CircleShape)
                )
            }
            val haptics = rememberVeloCastHaptics()
            Button(
                onClick = {
                    haptics.confirm()
                    onPairWithCode()
                },
                enabled = !state.isBusy,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) { Text(text = stringResource(R.string.add_device_pair_button)) }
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
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            shape = MaterialTheme.shapes.medium,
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
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            shape = MaterialTheme.shapes.medium,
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
