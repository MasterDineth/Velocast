package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.UnlockAttemptState
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorUiModel
import com.mastersoft.velocast.ui.viewmodel.MirrorKeyboardAction
import com.mastersoft.velocast.ui.viewmodel.MirrorSessionAction
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerUiState
import kotlinx.coroutines.delay

private val BannerIconSize = 20.dp
private const val SCREEN_OFF_AUTO_DISMISS_MS = 2_000L

/** Top banners for Screen off, Locked, and non-fatal session errors inside `MirrorViewerScreen`. */
@Composable
internal fun MirrorStatusBanners(
    state: MirrorViewerUiState,
    onSessionAction: (MirrorSessionAction) -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    var screenOffDismissed by remember(state.isScreenOff) { mutableStateOf(false) }
    var lockedDismissed by remember(state.isScreenLocked, state.unlockAttemptState) {
        mutableStateOf(false)
    }
    var nonFatalErrorDismissed by remember(state.nonFatalError) { mutableStateOf(false) }

    LaunchedEffect(state.isScreenOff) {
        if (state.isScreenOff) {
            delay(SCREEN_OFF_AUTO_DISMISS_MS)
            screenOffDismissed = true
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        if (state.isRecordingActive) {
            MirrorRecordingPill(
                recordingState = state.recordingState,
                elapsedMs = state.recordingElapsedMs,
                onStop = { onSessionAction(MirrorSessionAction.StopRecording) }
            )
        }
        if (state.isScreenOff && !screenOffDismissed) {
            ScreenOffBanner(
                onWake = { onSessionAction(MirrorSessionAction.Wake) },
                onDismiss = { screenOffDismissed = true }
            )
        }
        if (state.isScreenLocked && !lockedDismissed) {
            LockedBanner(
                unlockAttemptState = state.unlockAttemptState,
                onTypePin = { onSessionAction(MirrorSessionAction.OpenKeyboard) },
                onOpenUnlockHelper = { onSessionAction(MirrorSessionAction.OpenUnlockHelper) },
                onDismiss = { lockedDismissed = true }
            )
        }
        state.nonFatalError?.let { error ->
            if (!nonFatalErrorDismissed) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    ViewerErrorPanel(
                        error = error,
                        onFixAction = onErrorFix,
                        onCopyDiagnostics = onCopyDiagnostics
                    )
                    BannerDismissButton(
                        onClick = { nonFatalErrorDismissed = true },
                        modifier = Modifier.align(Alignment.TopEnd)
                    )
                }
            }
        }
    }
}

@Composable
private fun ScreenOffBanner(onWake: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.warningContainer,
        contentColor = VeloCastTheme.colors.onWarningContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = Spacing.md,
                    end = Spacing.xs,
                    top = Spacing.xs,
                    bottom = Spacing.xs
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Icon(
                painter = painterResource(VeloCastIcons.ScreenOff),
                contentDescription = null,
                modifier = Modifier.size(BannerIconSize)
            )
            Text(
                text = stringResource(R.string.viewer_banner_screen_off),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            val haptics = rememberVeloCastHaptics()
            Button(
                onClick = {
                    haptics.confirm()
                    onWake()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.viewer_action_wake))
            }
            BannerDismissButton(onClick = onDismiss)
        }
    }
}

@Composable
private fun LockedBanner(
    unlockAttemptState: UnlockAttemptState,
    onTypePin: () -> Unit,
    onOpenUnlockHelper: () -> Unit,
    onDismiss: () -> Unit
) {
    val messageRes = if (unlockAttemptState == UnlockAttemptState.LockedAfterAttempt ||
        unlockAttemptState == UnlockAttemptState.Failed
    ) {
        R.string.viewer_banner_locked_after_attempt
    } else {
        R.string.viewer_banner_locked
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = VeloCastTheme.colors.infoContainer,
        contentColor = VeloCastTheme.colors.onInfoContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                Icon(
                    painter = painterResource(VeloCastIcons.Info),
                    contentDescription = null,
                    modifier = Modifier.size(BannerIconSize)
                )
                Text(
                    text = stringResource(messageRes),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                BannerDismissButton(onClick = onDismiss)
            }
            LockedBannerActions(onTypePin = onTypePin, onOpenUnlockHelper = onOpenUnlockHelper)
        }
    }
}

@Composable
private fun BannerDismissButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberVeloCastHaptics()
    IconButton(
        onClick = {
            haptics.tick()
            onClick()
        },
        modifier = modifier.size(Spacing.minTouchTarget)
    ) {
        Icon(
            painter = painterResource(VeloCastIcons.Close),
            contentDescription = stringResource(R.string.viewer_action_dismiss)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LockedBannerActions(onTypePin: () -> Unit, onOpenUnlockHelper: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Button(
            onClick = {
                haptics.confirm()
                onTypePin()
            },
            modifier = Modifier.defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
        ) { Text(text = stringResource(R.string.viewer_action_type_pin)) }
        OutlinedButton(
            onClick = {
                haptics.tick()
                onOpenUnlockHelper()
            },
            modifier = Modifier.defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
        ) { Text(text = stringResource(R.string.viewer_action_unlock_helper)) }
    }
}

/** Blocking modal overlay shown when reconnecting with countdown (`S13B`). */
@Composable
internal fun MirrorReconnectingOverlay(
    attempt: Int,
    countdownSec: Int,
    onRetryNow: () -> Unit,
    onGiveUp: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = VeloCastTheme.colors.hudScrim
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.lg),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.padding(Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md)
                ) {
                    Text(
                        text = stringResource(R.string.viewer_reconnecting_title, attempt),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = if (countdownSec > 0) {
                            stringResource(R.string.viewer_reconnecting_countdown, countdownSec)
                        } else {
                            stringResource(R.string.viewer_reconnecting_trying)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val haptics = rememberVeloCastHaptics()
                    Button(
                        onClick = {
                            haptics.confirm()
                            onRetryNow()
                        },
                        modifier = Modifier.fillMaxWidth()
                            .defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
                    ) { Text(text = stringResource(R.string.error_fix_link_lost)) }
                    OutlinedButton(
                        onClick = {
                            haptics.reject()
                            onGiveUp()
                        },
                        modifier = Modifier.fillMaxWidth()
                            .defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
                    ) { Text(text = stringResource(R.string.error_secondary_give_up)) }
                }
            }
        }
    }
}

/** Blocking modal overlay shown while the mirror session is paused (`S13B`). */
@Composable
internal fun MirrorPausedOverlay(onResume: () -> Unit, onDisconnect: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = VeloCastTheme.colors.hudScrim
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.lg),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.padding(Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md)
                ) {
                    Text(
                        text = stringResource(R.string.viewer_paused_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = stringResource(R.string.viewer_paused_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val haptics = rememberVeloCastHaptics()
                    Button(
                        onClick = {
                            haptics.confirm()
                            onResume()
                        },
                        modifier = Modifier.fillMaxWidth()
                            .defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
                    ) { Text(text = stringResource(R.string.viewer_action_resume)) }
                    OutlinedButton(
                        onClick = {
                            haptics.reject()
                            onDisconnect()
                        },
                        modifier = Modifier.fillMaxWidth()
                            .defaultMinSize(Spacing.minTouchTarget, Spacing.minTouchTarget)
                    ) { Text(text = stringResource(R.string.action_disconnect)) }
                }
            }
        }
    }
}

/** Blocking modal overlay shown when a session enters [SessionState.Failed]. */
@Composable
internal fun MirrorFailedOverlay(
    error: ViewerErrorUiModel,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    onReturnToDevices: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = VeloCastTheme.colors.hudScrim
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.lg),
            contentAlignment = Alignment.Center
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                ViewerErrorPanel(
                    error = error,
                    onFixAction = onErrorFix,
                    onCopyDiagnostics = onCopyDiagnostics
                )
                val haptics = rememberVeloCastHaptics()
                OutlinedButton(
                    onClick = {
                        haptics.tick()
                        onReturnToDevices()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(
                            minWidth = Spacing.minTouchTarget,
                            minHeight = Spacing.minTouchTarget
                        )
                ) {
                    Text(text = stringResource(R.string.viewer_action_return_devices))
                }
            }
        }
    }
}

/** Keyboard & clipboard paste sheet dispatching `TEXT`, `KEY`, and `CLIPBOARD` control packets. */
@Composable
internal fun MirrorKeyboardSheet(
    draft: String,
    onKeyboardAction: (MirrorKeyboardAction) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        tonalElevation = Spacing.xs,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            val haptics = rememberVeloCastHaptics()
            MirrorKeyboardHeader(
                onClose = {
                    haptics.tick()
                    onKeyboardAction(MirrorKeyboardAction.Close)
                }
            )
            OutlinedTextField(
                value = draft,
                onValueChange = { onKeyboardAction(MirrorKeyboardAction.DraftChanged(it)) },
                label = { Text(text = stringResource(R.string.viewer_keyboard_input_label)) },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3
            )
            MirrorKeyboardActionRow(
                sendEnabled = draft.isNotEmpty(),
                onKeyboardAction = onKeyboardAction
            )
            OutlinedButton(
                onClick = {
                    haptics.confirm()
                    onKeyboardAction(MirrorKeyboardAction.PasteFromViewerClipboard)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
            ) {
                Text(text = stringResource(R.string.viewer_keyboard_paste_clipboard))
            }
        }
    }
}

@Composable
private fun MirrorKeyboardHeader(onClose: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = stringResource(R.string.viewer_keyboard_title),
            style = MaterialTheme.typography.titleMedium
        )
        TextButton(
            onClick = onClose,
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.action_close))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MirrorKeyboardActionRow(
    sendEnabled: Boolean,
    onKeyboardAction: (MirrorKeyboardAction) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Button(
            onClick = {
                haptics.confirm()
                onKeyboardAction(MirrorKeyboardAction.SendDraft)
            },
            enabled = sendEnabled,
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.viewer_keyboard_send))
        }
        OutlinedButton(
            onClick = {
                haptics.tick()
                onKeyboardAction(MirrorKeyboardAction.SendEnter)
            },
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.viewer_keyboard_enter))
        }
        OutlinedButton(
            onClick = {
                haptics.tick()
                onKeyboardAction(MirrorKeyboardAction.SendBackspace)
            },
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.viewer_keyboard_backspace))
        }
    }
}
