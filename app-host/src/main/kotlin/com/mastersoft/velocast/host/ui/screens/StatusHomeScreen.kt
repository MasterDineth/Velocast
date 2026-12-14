package com.mastersoft.velocast.host.ui.screens

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.components.StatusChip
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.ui.navigation.LocalHostBottomOverlayPadding
import com.mastersoft.velocast.host.ui.viewmodel.StatusAttentionItemUi
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeEvent
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeUiState
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeViewModel

private val StatusMaxWidth = 640.dp
private val HeroBadgeSize = 48.dp
private val HeroIconSize = 24.dp

/** Stateful Status home destination collecting [StatusHomeViewModel]. */
@Composable
fun StatusHomeScreen(
    viewModel: StatusHomeViewModel,
    onCopyAddress: (String) -> Unit,
    onLaunchSettings: (Intent) -> Boolean,
    onNavigateToPrepare: (String?) -> Unit,
    onNavigateToAdvanced: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val resources = LocalResources.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is StatusHomeEvent.CopyAddress -> onCopyAddress(event.address)

                is StatusHomeEvent.LaunchSettingsIntent -> {
                    if (!onLaunchSettings(event.intent)) {
                        snackbarHostState.showSnackbar(
                            resources.getString(R.string.prepare_settings_unavailable)
                        )
                    }
                }

                is StatusHomeEvent.NavigateToPrepare -> onNavigateToPrepare(event.focusItemId)

                StatusHomeEvent.NavigateToAdvanced -> onNavigateToAdvanced()

                is StatusHomeEvent.ShowFeedback -> {
                    val msg = event.messageRes?.let { resources.getString(it) } ?: event.text
                    if (!msg.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(msg)
                    }
                }
            }
        }
    }

    StatusHomeContent(
        state = state,
        snackbarHostState = snackbarHostState,
        onRefresh = viewModel::refresh,
        onCopyAddress = viewModel::copyAddress,
        onFixItem = viewModel::fixAttentionItem,
        onOpenPrepare = { viewModel.openPrepare(null) },
        onToggleStartAfterReboot = viewModel::toggleStartAfterReboot,
        onToggleKeepAwake = viewModel::toggleKeepAwakeWhileCharging,
        onOpenAdvanced = viewModel::openAdvanced,
        modifier = modifier
    )
}

/** Stateless Status home UI showing readiness, endpoint details, battery, and standby toggles. */
@Composable
@Suppress("UnusedParameter")
fun StatusHomeContent(
    state: StatusHomeUiState,
    snackbarHostState: SnackbarHostState,
    onRefresh: () -> Unit,
    onCopyAddress: () -> Unit,
    onFixItem: (ChecklistItemId) -> Unit,
    onOpenPrepare: () -> Unit,
    onToggleStartAfterReboot: (Boolean) -> Unit,
    onToggleKeepAwake: (Boolean) -> Unit,
    onOpenAdvanced: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bottomOverlayPadding = LocalHostBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = StatusMaxWidth)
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
            item(key = "hero") {
                StatusSummaryHeroCard(
                    state = state,
                    onFixItem = onFixItem,
                    onOpenPrepare = onOpenPrepare,
                    onRefresh = onRefresh
                )
            }
            item(key = "paired_viewer") {
                StatusPairedViewerCard(state = state)
            }
            item(key = "connection") {
                StatusConnectionDetailsCard(
                    state = state,
                    onCopyAddress = onCopyAddress
                )
            }
            item(key = "standby") {
                StatusStandbyCard(
                    startAfterRebootEnabled = state.startAfterRebootEnabled,
                    keepAwakeEnabled = state.keepAwakeWhileChargingEnabled,
                    onToggleStartAfterReboot = onToggleStartAfterReboot,
                    onToggleKeepAwake = onToggleKeepAwake,
                    onOpenAdvanced = onOpenAdvanced
                )
            }
        }
    }
}

@Composable
private fun StatusSummaryHeroCard(
    state: StatusHomeUiState,
    onFixItem: (ChecklistItemId) -> Unit,
    onOpenPrepare: () -> Unit,
    onRefresh: () -> Unit
) {
    val colorSpec = if (VeloCastTheme.motion.reduceMotion) {
        snap<Color>()
    } else {
        tween(VeloCastTheme.motion.mediumDurationMs)
    }
    val (targetBg, targetFg) = resolveHeroColors(state)
    val containerColor by animateColorAsState(targetBg, colorSpec, label = "statusHeroBg")
    val contentColor by animateColorAsState(targetFg, colorSpec, label = "statusHeroFg")
    val (titleRes, bodyRes) = resolveSummaryCopy(state)
    val needsAttention = state.readiness == HostReadiness.NEEDS_ATTENTION && !state.isStreaming

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = containerColor,
        contentColor = contentColor
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                AnimatedHeroBadge(iconRes = resolveHeroIcon(state), needsAttention = needsAttention)
                StatusChip(status = resolveSummaryChipStatus(state))
            }
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    text = stringResource(titleRes),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = stringResource(bodyRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.85f)
                )
            }
            state.attentionItems.forEach { item ->
                StatusAttentionItemRow(item = item, onFix = { onFixItem(item.id) })
            }
            StatusSummaryButtons(needsAttention, state.isRefreshing, onOpenPrepare, onRefresh)
        }
    }
}

@Composable
private fun AnimatedHeroBadge(@DrawableRes iconRes: Int, needsAttention: Boolean) {
    val badgeBg = if (needsAttention) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    val badgeFg = if (needsAttention) {
        MaterialTheme.colorScheme.onError
    } else {
        MaterialTheme.colorScheme.onPrimary
    }
    Surface(
        shape = CircleShape,
        color = badgeBg,
        contentColor = badgeFg,
        modifier = Modifier.size(HeroBadgeSize)
    ) {
        Box(contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = iconRes,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "statusHeroIcon"
            ) { icon ->
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(HeroIconSize)
                )
            }
        }
    }
}

@Composable
private fun resolveHeroColors(state: StatusHomeUiState): Pair<Color, Color> = when {
    state.isStreaming || state.readiness == HostReadiness.READY ->
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer

    state.readiness == HostReadiness.NEEDS_ATTENTION ->
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer

    else ->
        MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurface
}

@DrawableRes
private fun resolveHeroIcon(state: StatusHomeUiState): Int = when {
    state.isStreaming -> VeloCastIcons.PhoneRescue
    state.readiness == HostReadiness.READY -> VeloCastIcons.CheckCircle
    state.readiness == HostReadiness.NEEDS_ATTENTION -> VeloCastIcons.Warning
    else -> VeloCastIcons.Sync
}

private fun resolveSummaryChipStatus(state: StatusHomeUiState): DeviceStatus = when {
    state.isStreaming -> DeviceStatus.Connecting
    state.readiness == HostReadiness.READY -> DeviceStatus.Ready
    state.readiness == HostReadiness.NEEDS_ATTENTION -> DeviceStatus.NeedsAttention
    else -> DeviceStatus.Offline
}

private fun resolveSummaryCopy(state: StatusHomeUiState): Pair<Int, Int> = when {
    state.isStreaming -> R.string.status_streaming_title to R.string.status_streaming_body

    state.readiness == HostReadiness.READY ->
        R.string.status_ready_title to R.string.status_ready_body

    state.readiness == HostReadiness.NEEDS_ATTENTION ->
        R.string.status_attention_title to R.string.status_attention_body

    else -> R.string.status_unknown_title to R.string.status_unknown_body
}

@Composable
private fun StatusSummaryButtons(
    needsAttention: Boolean,
    isRefreshing: Boolean,
    onOpenPrepare: () -> Unit,
    onRefresh: () -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Button(
            onClick = {
                haptics.tick()
                onOpenPrepare()
            },
            shape = CircleShape,
            colors = if (needsAttention) {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            } else {
                ButtonDefaults.buttonColors()
            },
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(
                text = stringResource(
                    if (needsAttention) {
                        R.string.keepalive_action_fix_now
                    } else {
                        R.string.status_open_prepare
                    }
                )
            )
        }
        FilledTonalButton(
            onClick = {
                haptics.tick()
                onRefresh()
            },
            enabled = !isRefreshing,
            shape = CircleShape,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = Spacing.minTouchTarget)
        ) {
            Text(text = stringResource(R.string.status_refresh_button))
        }
    }
}

@Composable
private fun StatusAttentionItemRow(item: StatusAttentionItemUi, onFix: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
            ) {
                Text(
                    text = stringResource(item.titleRes),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(item.reasonRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = {
                    haptics.tick()
                    onFix()
                },
                shape = CircleShape,
                modifier = Modifier.defaultMinSize(minHeight = Spacing.minTouchTarget)
            ) {
                Text(text = stringResource(R.string.status_fix_button))
            }
        }
    }
}
