@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.client.RecordingState
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.recording.MediaStoreRecordingOutput
import com.mastersoft.velocast.ui.screens.MirrorViewerContent
import com.mastersoft.velocast.ui.screens.formatRecordingDuration
import com.mastersoft.velocast.ui.viewmodel.MirrorSessionAction
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerUiState
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MirrorRecordingPillTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun recordingTimerPillShowsSemanticsMeetsTouchTargetAndStopsOnTap() {
        var lastAction: MirrorSessionAction? = null

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                MirrorViewerContent(
                    state = MirrorViewerUiState(
                        deviceId = "dev-1",
                        deviceName = "Pixel 4a",
                        isStreaming = true,
                        recordingState = RecordingState.Recording(
                            startedAtMs = 1_000L,
                            includesAudio = false
                        ),
                        recordingElapsedMs = 83_000L
                    ),
                    onToolboxOffsetChanged = {},
                    onToolboxAction = {},
                    onKeyboardAction = {},
                    onSessionAction = { lastAction = it },
                    onErrorFix = {},
                    onCopyDiagnostics = {}
                )
            }
        }

        val pillNode = composeRule.onNodeWithContentDescription("Recording 01:23. Tap to stop.")
        pillNode.assertIsDisplayed()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Recording")
        ).assertExists()

        val bounds = pillNode.fetchSemanticsNode().boundsInRoot
        with(composeRule.density) {
            assertTrue("Width ${bounds.width.toDp()} < 48.dp", bounds.width.toDp() >= 47.9.dp)
            assertTrue("Height ${bounds.height.toDp()} < 48.dp", bounds.height.toDp() >= 47.9.dp)
        }

        pillNode.performClick()
        assertEquals(MirrorSessionAction.StopRecording, lastAction)
    }

    @Test
    fun recordingTimerPillIsHiddenWhenIdle() {
        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                MirrorViewerContent(
                    state = MirrorViewerUiState(
                        deviceId = "dev-1",
                        deviceName = "Pixel 4a",
                        isStreaming = true,
                        recordingState = RecordingState.Idle
                    ),
                    onToolboxOffsetChanged = {},
                    onToolboxAction = {},
                    onKeyboardAction = {},
                    onSessionAction = {},
                    onErrorFix = {},
                    onCopyDiagnostics = {}
                )
            }
        }

        composeRule.onNodeWithText("00:00").assertDoesNotExist()
    }

    @Test
    fun formatsDurationAndTimestampedFilenameCleanly() {
        assertEquals("00:00", formatRecordingDuration(0L))
        assertEquals("01:05", formatRecordingDuration(65_000L))
        assertEquals("1:02:03", formatRecordingDuration(3_723_000L))

        val epochMs = Instant.parse("2026-12-18T14:05:09Z").toEpochMilli()
        assertEquals(
            "VeloCast_20261218_140509.mp4",
            MediaStoreRecordingOutput.buildFileName(epochMs, ZoneOffset.UTC)
        )
    }
}
