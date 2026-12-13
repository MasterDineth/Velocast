package com.mastersoft.velocast.host.ui.screens

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.designsystem.components.StepIndicator
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperEvent
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperUiState
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperViewModel
import kotlinx.coroutines.launch

private val PairingMaxWidth = 600.dp
private val BackButtonSurfaceSize = 40.dp
private val BackIconSize = 20.dp
private val StepBadgeSize = 32.dp
private val WaitingSpinnerSize = 16.dp
private val WaitingSpinnerStrokeWidth = 2.dp
private val PairedIconSize = 18.dp
private val IllustrationCornerRadius = 24.dp
private const val ILLUSTRATION_ASPECT_RATIO = 16f / 9f

private data class PairingStepSpec(
    val number: Int,
    @DrawableRes val illustrationRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int
)

private val PairingSteps = listOf(
    PairingStepSpec(
        number = 1,
        illustrationRes = R.drawable.host_pairing_step1_wireless_debugging,
        titleRes = R.string.pairing_step1_title,
        bodyRes = R.string.pairing_step1_body
    ),
    PairingStepSpec(
        number = 2,
        illustrationRes = R.drawable.host_pairing_step2_code_or_qr,
        titleRes = R.string.pairing_step2_title,
        bodyRes = R.string.pairing_step2_body
    ),
    PairingStepSpec(
        number = 3,
        illustrationRes = R.drawable.host_pairing_step3_paired_confirm,
        titleRes = R.string.pairing_step3_title,
        bodyRes = R.string.pairing_step3_body
    )
)

/** Stateful Pairing helper destination collecting [PairingHelperViewModel]. */
@Composable
fun PairingHelperScreen(
    viewModel: PairingHelperViewModel,
    onLaunchSettings: (Intent) -> Boolean,
    onBack: () -> Unit,
    onPairingCompleted: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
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

/** Stateless Pairing helper UI featuring full-bleed 16:9 illustrated steps and live status. */
@Composable
@Suppress("UnusedParameter")
fun PairingHelperContent(
    state: PairingHelperUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onOpenWirelessDebugging: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val initialPage = (state.currentStep - 1).coerceIn(0, PairingSteps.lastIndex)
    val pagerState = rememberPagerState(initialPage = initialPage) { PairingSteps.size }
    val haptics = rememberVeloCastHaptics()
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.isPaired) {
        if (state.isPaired) {
            haptics.confirm()
            if (pagerState.currentPage != PairingSteps.lastIndex) {
                pagerState.animateScrollToPage(PairingSteps.lastIndex)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = PairingMaxWidth)
                .fillMaxSize()
                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            PairingTopBar(
                currentStep = pagerState.currentPage + 1,
                totalSteps = PairingSteps.size,
                onBack = onBack
            )
            PairingScrollableSteps(
                hasWifi = state.hasWifi,
                pagerState = pagerState,
                onSelectPage = { target ->
                    haptics.tick()
                    scope.launch { pagerState.animateScrollToPage(target) }
                },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            PairingBottomDock(
                isPaired = state.isPaired,
                pairedViewerName = state.pairedViewerName,
                isLastStep = pagerState.currentPage == PairingSteps.lastIndex,
                onNextStep = {
                    val nextPage = (pagerState.currentPage + 1).coerceAtMost(PairingSteps.lastIndex)
                    scope.launch { pagerState.animateScrollToPage(nextPage) }
                },
                onOpenWirelessDebugging = onOpenWirelessDebugging,
                onDone = onDone
            )
        }
    }
}

@Composable
private fun PairingScrollableSteps(
    hasWifi: Boolean,
    pagerState: androidx.compose.foundation.pager.PagerState,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberVeloCastHaptics()
    Column(
        modifier = modifier
            .scrollBoundaryHaptics(haptics)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            Text(
                text = stringResource(R.string.pairing_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.pairing_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        AnimatedVisibility(
            visible = !hasWifi,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            PairingWifiWarning()
        }
        HorizontalPager(
            state = pagerState,
            pageSpacing = Spacing.md,
            modifier = Modifier.fillMaxWidth()
        ) { page ->
            PairingIllustratedStepCard(step = PairingSteps[page])
        }
        PairingStepNavigationRow(
            currentPage = pagerState.currentPage,
            totalPages = PairingSteps.size,
            onSelectPage = onSelectPage
        )
    }
}

@Composable
private fun PairingTopBar(currentStep: Int, totalSteps: Int, onBack: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        IconButton(
            onClick = {
                haptics.tick()
                onBack()
            },
            modifier = Modifier.size(Spacing.minTouchTarget)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(BackButtonSurfaceSize)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(VeloCastIcons.ArrowBack),
                        contentDescription = stringResource(R.string.host_nav_back),
                        modifier = Modifier.size(BackIconSize)
                    )
                }
            }
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ) {
            Text(
                text = stringResource(R.string.pairing_step_badge, currentStep, totalSteps),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs)
            )
        }
    }
}

@Composable
private fun PairingIllustratedStepCard(step: PairingStepSpec) {
    val cardShape = RoundedCornerShape(IllustrationCornerRadius)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(step.illustrationRes),
                contentDescription = stringResource(step.titleRes),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ILLUSTRATION_ASPECT_RATIO)
                    .clip(cardShape)
            )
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
                            text = step.number.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    Text(
                        text = stringResource(step.titleRes),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(step.bodyRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun PairingStepNavigationRow(
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        TextButton(
            onClick = { onSelectPage((currentPage - 1).coerceAtLeast(0)) },
            enabled = currentPage > 0,
            modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.pairing_step_previous))
        }
        StepIndicator(
            currentStep = currentPage + 1,
            totalSteps = totalPages
        )
        TextButton(
            onClick = { onSelectPage((currentPage + 1).coerceAtMost(totalPages - 1)) },
            enabled = currentPage < totalPages - 1,
            modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.first_run_next))
        }
    }
}

@Composable
private fun PairingWifiWarning() {
    Surface(
        shape = MaterialTheme.shapes.large,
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
private fun PairingBottomDock(
    isPaired: Boolean,
    pairedViewerName: String?,
    isLastStep: Boolean,
    onNextStep: () -> Unit,
    onOpenWirelessDebugging: () -> Unit,
    onDone: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        AnimatedContent(
            targetState = isPaired,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "pairingStatusPill"
        ) { paired ->
            PairingStatusBanner(isPaired = paired, pairedViewerName = pairedViewerName)
        }
        AnimatedContent(
            targetState = isLastStep,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "pairingPrimaryAction"
        ) { onLastStep ->
            Button(
                onClick = {
                    haptics.tick()
                    if (onLastStep) onOpenWirelessDebugging() else onNextStep()
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(
                    text = stringResource(
                        if (onLastStep) {
                            R.string.pairing_open_wireless_debugging
                        } else {
                            R.string.first_run_next
                        }
                    )
                )
            }
        }
        if (isPaired) {
            FilledTonalButton(
                onClick = {
                    haptics.confirm()
                    onDone()
                },
                shape = CircleShape,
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
private fun PairingStatusBanner(isPaired: Boolean, pairedViewerName: String?) {
    val statusText = when {
        !isPaired -> stringResource(R.string.pairing_waiting_status)

        !pairedViewerName.isNullOrBlank() ->
            stringResource(R.string.pairing_completed_with_name, pairedViewerName)

        else -> stringResource(R.string.pairing_completed_status)
    }
    Surface(
        shape = CircleShape,
        color = if (isPaired) {
            VeloCastTheme.colors.successContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isPaired) {
                Icon(
                    painter = painterResource(VeloCastIcons.CheckCircle),
                    contentDescription = null,
                    tint = VeloCastTheme.colors.onSuccessContainer,
                    modifier = Modifier.size(PairedIconSize)
                )
            } else {
                CircularProgressIndicator(
                    strokeWidth = WaitingSpinnerStrokeWidth,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(WaitingSpinnerSize)
                )
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isPaired) {
                    VeloCastTheme.colors.onSuccessContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}
