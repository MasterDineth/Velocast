package com.mastersoft.velocast

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import org.junit.Assert.assertEquals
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
}
