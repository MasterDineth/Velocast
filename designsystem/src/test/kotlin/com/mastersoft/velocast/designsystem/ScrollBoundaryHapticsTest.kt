@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import android.content.Context
import android.os.Build
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import androidx.test.core.app.ApplicationProvider
import com.mastersoft.velocast.designsystem.theme.ScrollBoundaryHapticsConnection
import com.mastersoft.velocast.designsystem.theme.VeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.tickHapticConstant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScrollBoundaryHapticsTest {
    @Test
    fun triggersOnceAtTopAndDoesNotSpamWhileHeld() {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        connection.onPostScroll(
            consumed = Offset.Zero,
            available = Offset(0f, 8f),
            source = NestedScrollSource.UserInput
        )
        connection.onPostScroll(
            consumed = Offset.Zero,
            available = Offset(0f, 12f),
            source = NestedScrollSource.UserInput
        )
        connection.onPostScroll(
            consumed = Offset(0f, 0.2f),
            available = Offset(0f, 5f),
            source = NestedScrollSource.UserInput
        )

        assertEquals(1, hits)
    }

    @Test
    fun triggersOnceAtBottomAndDoesNotSpamWhileHeld() {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        connection.onPostScroll(
            consumed = Offset.Zero,
            available = Offset(0f, -6f),
            source = NestedScrollSource.UserInput
        )
        connection.onPostScroll(
            consumed = Offset.Zero,
            available = Offset(0f, -15f),
            source = NestedScrollSource.UserInput
        )

        assertEquals(1, hits)
    }

    @Test
    fun ignoresSubThresholdOverscrollAndNormalScroll() {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        connection.onPostScroll(
            consumed = Offset(0f, 10f),
            available = Offset(0f, 10f),
            source = NestedScrollSource.UserInput
        )
        connection.onPostScroll(
            consumed = Offset.Zero,
            available = Offset(0f, 1.5f),
            source = NestedScrollSource.UserInput
        )
        connection.onPostScroll(
            consumed = Offset.Zero,
            available = Offset(0f, -1.5f),
            source = NestedScrollSource.UserInput
        )

        assertEquals(0, hits)
    }

    @Test
    fun resetsAfterScrollingAwayAndAfterPostFling() = runBlocking {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        connection.onPostScroll(Offset.Zero, Offset(0f, 10f), NestedScrollSource.UserInput)
        assertEquals(1, hits)

        // Scroll away from top resets the flag.
        connection.onPostScroll(Offset(0f, -4f), Offset.Zero, NestedScrollSource.UserInput)
        connection.onPostScroll(Offset.Zero, Offset(0f, 10f), NestedScrollSource.UserInput)
        assertEquals(2, hits)

        // Post-fling resets the flag so a new drag against the same edge triggers once.
        assertEquals(Velocity.Zero, connection.onPostFling(Velocity.Zero, Velocity(0f, 50f)))
        connection.onPostScroll(Offset.Zero, Offset(0f, 10f), NestedScrollSource.UserInput)
        assertEquals(3, hits)
    }

    @Test
    fun dispatchesTickToVeloCastHaptics() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val recorded = mutableListOf<Int>()
        val spyView = object : View(context) {
            override fun performHapticFeedback(feedbackConstant: Int): Boolean {
                recorded += feedbackConstant
                return true
            }
        }
        val haptics = VeloCastHaptics(spyView)
        val connection = ScrollBoundaryHapticsConnection(onBoundaryHit = haptics::tick)

        connection.onPostScroll(Offset.Zero, Offset(0f, -10f), NestedScrollSource.UserInput)

        assertEquals(listOf(tickHapticConstant(Build.VERSION.SDK_INT)), recorded)
    }
}
