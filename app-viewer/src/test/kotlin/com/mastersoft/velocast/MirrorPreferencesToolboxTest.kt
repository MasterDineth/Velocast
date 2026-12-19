package com.mastersoft.velocast

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mastersoft.velocast.client.ClientCodecPreference
import com.mastersoft.velocast.client.StreamConfig
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MirrorPreferencesToolboxTest {
    @Test
    fun `enabledToolboxActions defaults to all actions, persists subsets and empty, and resets`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = MirrorPreferences(context)
        prefs.resetToolboxActions()

        assertEquals(ToolboxAction.entries.toSet(), prefs.enabledToolboxActions)

        val subset = setOf(
            ToolboxAction.Back,
            ToolboxAction.Home,
            ToolboxAction.VolumeUp,
            ToolboxAction.VolumeDown
        )
        prefs.enabledToolboxActions = subset
        assertEquals(subset, MirrorPreferences(context).enabledToolboxActions)

        prefs.enabledToolboxActions = emptySet()
        assertEquals(emptySet<ToolboxAction>(), MirrorPreferences(context).enabledToolboxActions)

        prefs.resetToolboxActions()
        assertEquals(
            ToolboxAction.entries.toSet(),
            MirrorPreferences(context).enabledToolboxActions
        )
    }

    @Test
    fun `recording and stream tuning preferences persist sanitize and resolve StreamConfig`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = MirrorPreferences(context)
        prefs.qualityPreset = StreamQualityPreset.AUTO
        prefs.clearStreamOverrides()
        prefs.streamCodecPreference = StreamCodecPreference.AUTO
        prefs.recordingIncludeAudio = true
        prefs.recordingSubfolder = "VeloCast"

        assertTrue(prefs.recordingIncludeAudio)
        assertEquals("VeloCast", prefs.recordingSubfolder)
        assertEquals(StreamCodecPreference.AUTO, prefs.streamCodecPreference)
        assertNull(prefs.customBitrateMbps)
        assertEquals(1.0f, prefs.streamResolutionScale, 0.001f)
        assertEquals(StreamConfig(8_000_000, 60, 1.0f), prefs.resolveStreamConfig())

        prefs.recordingIncludeAudio = false
        prefs.recordingSubfolder = "  ../Movies/Rescue_Clips:?*  "
        prefs.streamCodecPreference = StreamCodecPreference.HEVC
        prefs.customBitrateMbps = 16
        prefs.streamResolutionScale = 0.5f

        val reloaded = MirrorPreferences(context)
        assertFalse(reloaded.recordingIncludeAudio)
        assertEquals("Rescue_Clips", reloaded.recordingSubfolder)
        assertEquals(StreamCodecPreference.HEVC, reloaded.streamCodecPreference)
        assertEquals(
            ClientCodecPreference.PREFER_H265,
            reloaded.streamCodecPreference.toClientCodecPreference()
        )
        assertEquals(16, reloaded.customBitrateMbps)
        assertEquals(0.5f, reloaded.streamResolutionScale, 0.001f)
        assertEquals(StreamConfig(16_000_000, 60, 0.5f), reloaded.resolveStreamConfig())

        reloaded.streamCodecPreference = StreamCodecPreference.H264
        assertEquals(
            ClientCodecPreference.H264_ONLY,
            reloaded.streamCodecPreference.toClientCodecPreference()
        )

        reloaded.qualityPreset = StreamQualityPreset.BALANCED
        reloaded.clearStreamOverrides()
        assertNull(reloaded.customBitrateMbps)
        assertEquals(0.75f, reloaded.streamResolutionScale, 0.001f)
        assertEquals(StreamConfig(6_000_000, 60, 0.75f), reloaded.resolveStreamConfig())
    }
}
