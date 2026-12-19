package com.mastersoft.velocast.ui.screens

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.HudBitrateUnit
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.Hud
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.designsystem.components.ToolboxSheet
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.recording.MediaStoreRecordingOutput
import com.mastersoft.velocast.screenshot.MirrorScreenshotCapturer
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.DoubleBackHandler
import com.mastersoft.velocast.ui.navigation.PairingOption
import com.mastersoft.velocast.ui.viewmodel.MirrorKeyboardAction
import com.mastersoft.velocast.ui.viewmodel.MirrorSessionAction
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerEvent
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerUiState
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerViewModel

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
    modifier: Modifier = Modifier,
    onShowMessageWithAction: ((String, String, () -> Unit) -> Unit)? = null,
    nowMs: () -> Long = SystemClock::elapsedRealtime
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val capturer = remember(context, scope) { MirrorScreenshotCapturer(context, scope) }
    var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }
    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { capturer.onLegacyStoragePermissionResult(viewModel::onScreenshotResult) }

    DisposableEffect(capturer) { onDispose { capturer.dispose() } }
    DoubleBackHandler(
        hintMessage = stringResource(R.string.viewer_back_again_to_disconnect),
        nowMs = nowMs,
        onShowMessage = onShowMessage,
        onConfirmed = { viewModel.onSessionAction(MirrorSessionAction.Disconnect) }
    )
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
        onShowMessageWithAction = onShowMessageWithAction,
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
                modifier = Modifier.fillMaxSize(),
                registerNextFrameCallback = viewModel::registerNextFrameRenderedCallback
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
    onShowMessageWithAction: ((String, String, () -> Unit) -> Unit)?,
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

                is MirrorViewerEvent.ShowRecordingSaved -> {
                    val relativePath = MediaStoreRecordingOutput.buildRelativePath(event.subfolder)
                    val savedMsg = context.getString(
                        R.string.viewer_recording_saved_to,
                        relativePath
                    )
                    val openLabel = context.getString(R.string.viewer_recording_action_open)
                    val openFailedMsg = context.getString(R.string.viewer_recording_open_failed)
                    if (onShowMessageWithAction != null && event.uriString.isNotBlank()) {
                        onShowMessageWithAction(savedMsg, openLabel) {
                            openSavedRecording(context, event.uriString) {
                                onShowMessage(openFailedMsg)
                            }
                        }
                    } else {
                        onShowMessage(savedMsg)
                    }
                }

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

private fun openSavedRecording(context: Context, uriString: String, onOpenFailed: () -> Unit) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(uriString), "video/mp4")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        onOpenFailed()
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

        MirrorHudOverlay(
            state = state,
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

        MirrorKeyboardOverlay(
            visible = state.isKeyboardSheetOpen,
            draft = state.keyboardDraft,
            onKeyboardAction = onKeyboardAction,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(Spacing.md)
        )

        MirrorControlsOverlay(
            state = state,
            onToolboxOffsetChanged = onToolboxOffsetChanged,
            onToolboxAction = onToolboxAction,
            onSessionAction = onSessionAction,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(Spacing.xs)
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
private fun MirrorHudOverlay(state: MirrorViewerUiState, modifier: Modifier = Modifier) {
    Hud(
        latencyMs = state.hudLatencyMs,
        bitrateMbps = state.hudBitrateMbps,
        fps = state.hudFps,
        visible = state.hudVisible,
        opacity = state.hudOpacity,
        corner = state.hudCorner,
        showFps = state.hudShowFps,
        showLatency = state.hudShowLatency,
        showBitrate = state.hudShowBitrate,
        useMegabytesPerSecond = state.hudBitrateUnit == HudBitrateUnit.MB_PER_SEC,
        modifier = modifier
    )
}

@Composable
private fun MirrorKeyboardOverlay(
    visible: Boolean,
    draft: String,
    onKeyboardAction: (MirrorKeyboardAction) -> Unit,
    modifier: Modifier = Modifier
) {
    if (visible) {
        MirrorKeyboardSheet(draft = draft, onKeyboardAction = onKeyboardAction, modifier = modifier)
    }
}

@Composable
private fun MirrorControlsOverlay(
    state: MirrorViewerUiState,
    onToolboxOffsetChanged: (IntOffset) -> Unit,
    onToolboxAction: (ToolboxAction) -> Unit,
    onSessionAction: (MirrorSessionAction) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier) {
        val viewportSize = IntSize(constraints.maxWidth, constraints.maxHeight)
        ToolboxSheet(
            onAction = onToolboxAction,
            modifier = Modifier.align(Alignment.CenterEnd),
            expanded = state.isToolboxExpanded,
            onExpandedChange = { onSessionAction(MirrorSessionAction.ToggleToolbox) },
            savedOffset = state.toolboxOffset,
            onOffsetChange = onToolboxOffsetChanged,
            dragBounds = viewportSize,
            endAlignedBounds = true,
            visibleActions = state.visibleToolboxActions,
            enabledActions = state.visibleToolboxActions,
            isAudioMuted = state.isAudioMuted,
            isRecording = state.isRecordingActive,
            showStatusDot = state.isStreaming,
            onDisconnect = { onSessionAction(MirrorSessionAction.Disconnect) }
        )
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
