@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mastersoft.velocast.client.RecordingState
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.UnlockAttemptState
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import com.mastersoft.velocast.ui.screens.ConnectingContent
import com.mastersoft.velocast.ui.screens.MirrorViewerContent
import com.mastersoft.velocast.ui.viewmodel.ConnectingUiState
import com.mastersoft.velocast.ui.viewmodel.ConnectingViewModel
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ViewerScreensScreenshotPart3Test {
    @get:Rule
    val composeRule = createComposeRule()

    private fun captureScreen(name: String, content: @Composable () -> Unit) {
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    Box { content() }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(filePath = "src/test/snapshots/$name.png")
    }

    @Test
    fun connectingProgressScreenshot() {
        captureScreen("Connecting_progress") {
            ConnectingContent(
                state = ConnectingUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    steps = ConnectingViewModel.defaultConnectingSteps(2)
                ),
                onCancel = {},
                onErrorFix = {},
                onCopyDiagnostics = {}
            )
        }
    }

    @Test
    fun connectingTimeoutErrorScreenshot() {
        captureScreen("Connecting_timeout_error") {
            ConnectingContent(
                state = ConnectingUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    steps = ConnectingViewModel.defaultConnectingSteps(1),
                    activeError = ViewerErrorMapper.map(
                        SessionError.AuthExpired("Timed out authenticating")
                    ),
                    isTimedOut = true
                ),
                onCancel = {},
                onErrorFix = {},
                onCopyDiagnostics = {}
            )
        }
    }

    @Test
    fun mirrorViewerStreamingScreenshot() {
        captureScreen("MirrorViewer_streaming") {
            MirrorViewerContent(
                state = MirrorViewerUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    isStreaming = true,
                    hudVisible = false
                ),
                onToolboxOffsetChanged = {},
                onToolboxAction = {},
                onKeyboardAction = {},
                onSessionAction = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                videoSurface = { FakeMirrorSurfaceBox() }
            )
        }
    }

    @Test
    fun mirrorViewerHudAndToolboxScreenshot() {
        captureScreen("MirrorViewer_hud_toolbox") {
            MirrorViewerContent(
                state = MirrorViewerUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    isStreaming = true,
                    hudVisible = true,
                    hudCorner = HudCorner.TopEnd,
                    hudLatencyMs = 18,
                    hudBitrateMbps = 8.4f,
                    isToolboxExpanded = true
                ),
                onToolboxOffsetChanged = {},
                onToolboxAction = {},
                onKeyboardAction = {},
                onSessionAction = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                videoSurface = { FakeMirrorSurfaceBox() }
            )
        }
    }

    @Test
    fun mirrorViewerKeyboardSheetScreenshot() {
        captureScreen("MirrorViewer_keyboard_sheet") {
            MirrorViewerContent(
                state = MirrorViewerUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    isStreaming = true,
                    isKeyboardSheetOpen = true,
                    keyboardDraft = "Hello old phone"
                ),
                onToolboxOffsetChanged = {},
                onToolboxAction = {},
                onKeyboardAction = {},
                onSessionAction = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                videoSurface = { FakeMirrorSurfaceBox() }
            )
        }
    }

    @Test
    fun mirrorViewerBannersScreenshot() {
        captureScreen("MirrorViewer_banners") {
            MirrorViewerContent(
                state = MirrorViewerUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    isStreaming = true,
                    isScreenOff = true,
                    isScreenLocked = true,
                    unlockAttemptState = UnlockAttemptState.LockedAfterAttempt
                ),
                onToolboxOffsetChanged = {},
                onToolboxAction = {},
                onKeyboardAction = {},
                onSessionAction = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                videoSurface = { FakeMirrorSurfaceBox() }
            )
        }
    }

    @Test
    fun mirrorViewerReconnectingScreenshot() {
        captureScreen("MirrorViewer_reconnecting") {
            MirrorViewerContent(
                state = MirrorViewerUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    isReconnecting = true,
                    reconnectAttempt = 2,
                    reconnectCountdownSec = 4
                ),
                onToolboxOffsetChanged = {},
                onToolboxAction = {},
                onKeyboardAction = {},
                onSessionAction = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                videoSurface = { FakeMirrorSurfaceBox() }
            )
        }
    }

    @Test
    fun mirrorViewerPausedScreenshot() {
        captureScreen("MirrorViewer_paused") {
            MirrorViewerContent(
                state = MirrorViewerUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    isPaused = true
                ),
                onToolboxOffsetChanged = {},
                onToolboxAction = {},
                onKeyboardAction = {},
                onSessionAction = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                videoSurface = { FakeMirrorSurfaceBox() }
            )
        }
    }

    @Test
    fun mirrorViewerRecordingBadgeScreenshot() {
        captureScreen("MirrorViewer_recording_badge") {
            MirrorViewerContent(
                state = MirrorViewerUiState(
                    deviceId = "dev-1",
                    deviceName = "Pixel 4a",
                    isStreaming = true,
                    recordingState = RecordingState.Recording(
                        startedAtMs = 1_000L,
                        includesAudio = true
                    ),
                    recordingElapsedMs = 3_000L
                ),
                onToolboxOffsetChanged = {},
                onToolboxAction = {},
                onKeyboardAction = {},
                onSessionAction = {},
                onErrorFix = {},
                onCopyDiagnostics = {},
                videoSurface = { FakeMirrorSurfaceBox() }
            )
        }
    }
}

@Composable
private fun FakeMirrorSurfaceBox() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
    )
}
