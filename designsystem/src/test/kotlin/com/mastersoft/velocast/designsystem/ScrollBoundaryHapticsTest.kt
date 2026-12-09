@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import androidx.test.core.app.ApplicationProvider
import com.mastersoft.velocast.designsystem.theme.ScrollBoundaryHapticsConnection
import com.mastersoft.velocast.designsystem.theme.VeloCastHaptics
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
    fun pullingAtTopOnInitialLoadIsSilent() = runBlocking {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        connection.onPostScroll(Offset.Zero, Offset(0f, 10f), NestedScrollSource.UserInput)
        connection.onPostScroll(Offset.Zero, Offset(0f, 20f), NestedScrollSource.UserInput)
        assertEquals(Velocity.Zero, connection.onPostFling(Velocity.Zero, Velocity(0f, 300f)))

        assertEquals(0, hits)
    }

    @Test
    fun scrollingDownAndHittingBottomFiresOnceOnImpactFrameEvenWithConsumedDelta() {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        // Scroll down and impact the bottom on the exact frame that finishes the last pixels.
        connection.onPostScroll(
            consumed = Offset(0f, -12f),
            available = Offset(0f, -6f),
            source = NestedScrollSource.UserInput
        )
        assertEquals(1, hits)

        // Pulling down again while already parked at the bottom stays silent.
        connection.onPostScroll(Offset.Zero, Offset(0f, -15f), NestedScrollSource.UserInput)
        connection.onPostScroll(Offset.Zero, Offset(0f, -20f), NestedScrollSource.UserInput)
        assertEquals(1, hits)
    }

    @Test
    fun pullingAgainAtBottomAfterPostFlingRemainsSilent() = runBlocking {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        connection.onPostScroll(Offset(0f, -20f), Offset(0f, -5f), NestedScrollSource.UserInput)
        assertEquals(1, hits)

        assertEquals(Velocity.Zero, connection.onPostFling(Velocity.Zero, Velocity(0f, -250f)))
        connection.onPostScroll(Offset.Zero, Offset(0f, -10f), NestedScrollSource.UserInput)
        assertEquals(1, hits)
    }

    @Test
    fun scrollingBackUpAndHittingTopFiresOnceOnImpact() {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        // Scroll down away from top.
        connection.onPostScroll(Offset(0f, -40f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(0, hits)

        // Scroll back up and hit top on the exact impact frame.
        connection.onPostScroll(Offset(0f, 40f), Offset(0f, 4f), NestedScrollSource.UserInput)
        assertEquals(1, hits)

        // Continued pulling at top stays silent.
        connection.onPostScroll(Offset.Zero, Offset(0f, 12f), NestedScrollSource.UserInput)
        assertEquals(1, hits)
    }

    @Test
    fun flingSlammingIntoBottomAndTopFiresOnceEach() = runBlocking {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        // Fling down into bottom.
        connection.onPostScroll(Offset(0f, -100f), Offset.Zero, NestedScrollSource.SideEffect)
        assertEquals(
            Velocity.Zero,
            connection.onPostFling(Velocity(0f, -400f), Velocity(0f, -120f))
        )
        assertEquals(1, hits)

        // Another downward fling while parked at bottom stays silent.
        assertEquals(Velocity.Zero, connection.onPostFling(Velocity.Zero, Velocity(0f, -200f)))
        assertEquals(1, hits)

        // Fling back up into top.
        connection.onPostScroll(Offset(0f, 100f), Offset.Zero, NestedScrollSource.SideEffect)
        assertEquals(Velocity.Zero, connection.onPostFling(Velocity(0f, 400f), Velocity(0f, 120f)))
        assertEquals(2, hits)

        // Another upward fling while parked at top stays silent.
        assertEquals(Velocity.Zero, connection.onPostFling(Velocity.Zero, Velocity(0f, 200f)))
        assertEquals(2, hits)
    }

    @Test
    fun ignoresSubThresholdOverscrollAndFling() = runBlocking {
        var hits = 0
        val connection = ScrollBoundaryHapticsConnection { hits++ }

        connection.onPostScroll(Offset(0f, -10f), Offset(0f, -1.5f), NestedScrollSource.UserInput)
        connection.onPostScroll(Offset(0f, 10f), Offset(0f, 1.5f), NestedScrollSource.UserInput)
        assertEquals(Velocity.Zero, connection.onPostFling(Velocity.Zero, Velocity(0f, 50f)))
        assertEquals(Velocity.Zero, connection.onPostFling(Velocity.Zero, Velocity(0f, -50f)))

        assertEquals(0, hits)
    }

    @Test
    fun dispatchesClockTickToVeloCastHaptics() {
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

        connection.onPostScroll(Offset(0f, -20f), Offset(0f, -10f), NestedScrollSource.UserInput)

        assertEquals(listOf(HapticFeedbackConstants.CLOCK_TICK), recorded)
    }
}
