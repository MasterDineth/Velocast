package com.mastersoft.velocast.ui.screens

import android.Manifest
import android.content.Context
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.Hud
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.designsystem.components.ToolboxSheet
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.screenshot.MirrorScreenshotCapturer
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.MirrorKeyboardAction
import com.mastersoft.velocast.ui.viewmodel.MirrorSessionAction
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerEvent
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerUiState
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerViewModel

private val ControlsIconSize = 20.dp

/** Stateful Mirror viewer destination wiring [MirrorViewerViewModel], `SurfaceView`, and screenshot capture. */
@Composable
fun MirrorViewerScreen(
    viewModel: MirrorViewerViewModel,
    onReturnToDevices: () -> Unit,
    onNavigateToRescueGuide: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToAddDevice: (PairingOption) -> Unit,
    onShowMessage: (String) -> Unit,
    onShowDiagnosticsCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val capturer = remember(context, scope) { MirrorScreenshotCapturer(context, scope) }
    var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }

    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        capturer.onLegacyStoragePermissionResult(viewModel::onScreenshotResult)
    }

    DisposableEffect(capturer) { onDispose { capturer.dispose() } }
    MirrorWindowEffects(
        onHostStart = { viewModel.onHostLifecycleChanged(true) },
        onHostStop = { viewModel.onHostLifecycleChanged(false) }
    )
    MirrorViewerEventsEffect(
        viewModel = viewModel,
        context = context,
        capturer = capturer,
        surfaceViewProvider = { surfaceViewRef },
        requestLegacyStoragePermission = {
            legacyPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        },
        onReturnToDevices = onReturnToDevices,
        onNavigateToRescueGuide = onNavigateToRescueGuide,
        onNavigateToSettings = onNavigateToSettings,
        onNavigateToAddDevice = onNavigateToAddDevice,
        onShowMessage = onShowMessage,
        onShowDiagnosticsCopied = onShowDiagnosticsCopied
    )

    MirrorViewerContent(
        state = state,
        onToolboxOffsetChanged = viewModel::onToolboxOffsetChanged,
        onToolboxAction = viewModel::onToolboxAction,
        onKeyboardAction = viewModel::onKeyboardAction,
        onSessionAction = viewModel::onSessionAction,
        onErrorFix = viewModel::onErrorFix,
        onCopyDiagnostics = viewModel::onCopyDiagnostics,
        modifier = modifier,
        videoSurface = {
            MirrorSurfaceHost(
                deviceName = state.deviceName,
                streamWidth = state.streamWidth,
                streamHeight = state.streamHeight,
                touchPipelineProvider = { viewModel.touchPipeline },
                onSurfaceChanged = viewModel::onSurfaceChanged,
                onSurfaceViewReady = { surfaceViewRef = it },
                modifier = Modifier.fillMaxSize()
            )
        }
    )
}

@Composable
private fun MirrorViewerEventsEffect(
    viewModel: MirrorViewerViewModel,
    context: Context,
    capturer: MirrorScreenshotCapturer,
    surfaceViewProvider: () -> SurfaceView?,
    requestLegacyStoragePermission: () -> Unit,
    onReturnToDevices: () -> Unit,
    onNavigateToRescueGuide: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToAddDevice: (PairingOption) -> Unit,
    onShowMessage: (String) -> Unit,
    onShowDiagnosticsCopied: () -> Unit
) {
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                MirrorViewerEvent.ReturnToDevices -> onReturnToDevices()

                MirrorViewerEvent.NavigateToRescueGuide -> onNavigateToRescueGuide()

                MirrorViewerEvent.NavigateToSettings -> onNavigateToSettings()

                is MirrorViewerEvent.NavigateToAddDevice -> onNavigateToAddDevice(event.option)

                is MirrorViewerEvent.RequestScreenshotCapture ->
                    capturer.capture(
                        surfaceViewProvider(),
                        event.videoSize,
                        viewModel::onScreenshotResult
                    )

                MirrorViewerEvent.RequestLegacyStoragePermission -> requestLegacyStoragePermission()

                is MirrorViewerEvent.ShowMessage -> {
                    val text = event.arg?.let { context.getString(event.messageRes, it) }
                        ?: context.getString(event.messageRes)
                    onShowMessage(text)
                }

                MirrorViewerEvent.ShowDiagnosticsCopied -> onShowDiagnosticsCopied()
            }
        }
    }
}

/** Stateless Mirror viewer layout supporting immersive surface, HUD, ToolboxSheet, keyboard, and banners. */
@Composable
fun MirrorViewerContent(
    state: MirrorViewerUiState,
    onToolboxOffsetChanged: (IntOffset) -> Unit,
    onToolboxAction: (ToolboxAction) -> Unit,
    onKeyboardAction: (MirrorKeyboardAction) -> Unit,
    onSessionAction: (MirrorSessionAction) -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
    videoSurface: @Composable () -> Unit = {}
) {
    val liveStatusAnnouncement = buildLiveRegionAnnouncement(state)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = liveStatusAnnouncement
            }
    ) {
        videoSurface()

        Hud(
            latencyMs = state.hudLatencyMs,
            bitrateMbps = state.hudBitrateMbps,
            visible = state.hudVisible,
            opacity = state.hudOpacity,
            corner = state.hudCorner,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        )

        MirrorStatusBanners(
            state = state,
            onSessionAction = onSessionAction,
            onErrorFix = onErrorFix,
            onCopyDiagnostics = onCopyDiagnostics,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(Spacing.sm)
        )

        MirrorControlsOverlay(
            state = state,
            onToolboxOffsetChanged = onToolboxOffsetChanged,
            onToolboxAction = onToolboxAction,
            onKeyboardAction = onKeyboardAction,
            onSessionAction = onSessionAction,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(Spacing.md)
        )

        MirrorModalStateOverlay(
            state = state,
            onSessionAction = onSessionAction,
            onErrorFix = onErrorFix,
            onCopyDiagnostics = onCopyDiagnostics
        )
    }
}

@Composable
private fun MirrorControlsOverlay(
    state: MirrorViewerUiState,
    onToolboxOffsetChanged: (IntOffset) -> Unit,
    onToolboxAction: (ToolboxAction) -> Unit,
    onKeyboardAction: (MirrorKeyboardAction) -> Unit,
    onSessionAction: (MirrorSessionAction) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        horizontalAlignment = Alignment.End
    ) {
        if (state.isKeyboardSheetOpen) {
            MirrorKeyboardSheet(draft = state.keyboardDraft, onKeyboardAction = onKeyboardAction)
        }
        if (state.isToolboxExpanded) {
            ToolboxSheet(
                onAction = onToolboxAction,
                savedOffset = state.toolboxOffset,
                onOffsetChange = onToolboxOffsetChanged
            )
            OutlinedButton(
                onClick = { onSessionAction(MirrorSessionAction.Disconnect) },
                modifier = Modifier
                    .defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
                    .focusable()
            ) {
                Text(text = stringResource(R.string.action_disconnect))
            }
        }
        MirrorControlsToggleButton(
            expanded = state.isToolboxExpanded,
            onClick = { onSessionAction(MirrorSessionAction.ToggleToolbox) }
        )
    }
}

@Composable
private fun MirrorControlsToggleButton(expanded: Boolean, onClick: () -> Unit) {
    val toggleDescription = stringResource(R.string.viewer_controls_content_description)
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
            .focusable()
            .semantics { contentDescription = toggleDescription }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Icon(
                painter = painterResource(
                    if (expanded) VeloCastIcons.ExpandMore else VeloCastIcons.MoreVert
                ),
                contentDescription = null,
                modifier = Modifier.size(ControlsIconSize)
            )
            Text(text = stringResource(R.string.viewer_controls_button))
        }
    }
}

@Composable
private fun MirrorModalStateOverlay(
    state: MirrorViewerUiState,
    onSessionAction: (MirrorSessionAction) -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit
) {
    when {
        state.fatalError != null -> MirrorFailedOverlay(
            error = state.fatalError,
            onErrorFix = onErrorFix,
            onCopyDiagnostics = onCopyDiagnostics,
            onReturnToDevices = { onSessionAction(MirrorSessionAction.Disconnect) }
        )

        state.isReconnecting -> MirrorReconnectingOverlay(
            attempt = state.reconnectAttempt,
            countdownSec = state.reconnectCountdownSec,
            onRetryNow = { onSessionAction(MirrorSessionAction.RetryNow) },
            onGiveUp = { onSessionAction(MirrorSessionAction.Disconnect) }
        )

        state.isPaused -> MirrorPausedOverlay(
            onResume = { onSessionAction(MirrorSessionAction.Resume) },
            onDisconnect = { onSessionAction(MirrorSessionAction.Disconnect) }
        )
    }
}

@Composable
private fun buildLiveRegionAnnouncement(state: MirrorViewerUiState): String {
    val name = state.deviceName.ifBlank { stringResource(R.string.devices_unknown_model) }
    return when {
        state.isReconnecting ->
            stringResource(R.string.viewer_reconnecting_title, state.reconnectAttempt)

        state.isPaused -> stringResource(R.string.viewer_paused_title)

        state.isScreenOff -> stringResource(R.string.viewer_banner_screen_off)

        state.isScreenLocked -> stringResource(R.string.viewer_banner_locked)

        state.isStreaming -> stringResource(R.string.viewer_announcement_connected, name)

        else -> stringResource(R.string.viewer_title, name)
    }
}
