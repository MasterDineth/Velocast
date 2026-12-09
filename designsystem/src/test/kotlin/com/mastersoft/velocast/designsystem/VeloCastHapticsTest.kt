@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem

import android.content.Context
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.mastersoft.velocast.designsystem.theme.VeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.confirmHapticConstant
import com.mastersoft.velocast.designsystem.theme.rejectHapticConstant
import com.mastersoft.velocast.designsystem.theme.tickHapticConstant
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VeloCastHapticsTest {
    @Test
    fun hapticConstantsSelectApiSafeCodes() {
        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            tickHapticConstant(Build.VERSION_CODES.O)
        )
        assertEquals(
            HapticFeedbackConstants.SEGMENT_TICK,
            tickHapticConstant(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        )
        assertEquals(
            HapticFeedbackConstants.CONTEXT_CLICK,
            confirmHapticConstant(Build.VERSION_CODES.O)
        )
        assertEquals(
            HapticFeedbackConstants.CONFIRM,
            confirmHapticConstant(Build.VERSION_CODES.R)
        )
        assertEquals(
            HapticFeedbackConstants.LONG_PRESS,
            rejectHapticConstant(Build.VERSION_CODES.O)
        )
        assertEquals(
            HapticFeedbackConstants.REJECT,
            rejectHapticConstant(Build.VERSION_CODES.R)
        )
    }

    @Test
    fun hapticsHelperDispatchesExpectedFeedbackToView() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val recorded = mutableListOf<Int>()
        val spyView = object : View(context) {
            override fun performHapticFeedback(feedbackConstant: Int): Boolean {
                recorded += feedbackConstant
                return true
            }
        }
        val haptics = VeloCastHaptics(spyView)

        haptics.tick()
        haptics.confirm()
        haptics.longPress()
        haptics.reject()

        assertEquals(
            listOf(
                tickHapticConstant(Build.VERSION.SDK_INT),
                confirmHapticConstant(Build.VERSION.SDK_INT),
                HapticFeedbackConstants.LONG_PRESS,
                rejectHapticConstant(Build.VERSION.SDK_INT)
            ),
            recorded
        )
    }
}
