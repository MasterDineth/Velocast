package com.mastersoft.velocast.server

import com.mastersoft.velocast.protocol.ProtocolV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveBitrateControllerTest {
    @Test
    fun `drops bitrate rapidly on pressure then recovers slowly within ceiling`() {
        val abr = AdaptiveBitrateController(initialCeilingBps = 12_000_000)

        // Baseline healthy ticks stay at ceiling.
        assertNull(
            abr.evaluate(nowMs = 0L, queueDepth = 0, totalDroppedFrames = 0L, latestRttMs = 15L)
        )
        assertNull(
            abr.evaluate(nowMs = 200L, queueDepth = 0, totalDroppedFrames = 0L, latestRttMs = 16L)
        )
        assertEquals(12_000_000, abr.currentBps)

        // Sudden queue depth spike (3) + frame drop -> fast 0.65x drop immediately.
        val firstDrop = abr.evaluate(
            nowMs = 400L,
            queueDepth = 3,
            totalDroppedFrames = 1L,
            latestRttMs = 45L
        )
        assertEquals(7_800_000, firstDrop)

        // Cooldown prevents cascading inside 250ms, then drops again if pressure persists.
        assertNull(
            abr.evaluate(nowMs = 550L, queueDepth = 3, totalDroppedFrames = 2L, latestRttMs = 60L)
        )
        val secondDrop = abr.evaluate(
            nowMs = 700L,
            queueDepth = 3,
            totalDroppedFrames = 3L,
            latestRttMs = 65L
        )
        assertEquals(5_070_000, secondDrop)

        // Queue clears: must wait healthyHoldMs (2000ms) before raising.
        assertNull(
            abr.evaluate(nowMs = 1_500L, queueDepth = 0, totalDroppedFrames = 3L, latestRttMs = 15L)
        )
        assertNull(
            abr.evaluate(nowMs = 2_500L, queueDepth = 0, totalDroppedFrames = 3L, latestRttMs = 15L)
        )

        // After 2000ms healthy hold (1500 -> 3500), increases slowly by 8% of ceiling (960 kbps).
        val firstRamp = abr.evaluate(
            nowMs = 3_600L,
            queueDepth = 0,
            totalDroppedFrames = 3L,
            latestRttMs = 15L
        )
        assertEquals(6_030_000, firstRamp)

        // Repeated healthy intervals ramp back up and clamp strictly at ceilingBps.
        var now = 3_600L
        repeat(15) {
            now += 1_600L
            abr.evaluate(nowMs = now, queueDepth = 0, totalDroppedFrames = 3L, latestRttMs = 15L)
        }
        assertEquals(12_000_000, abr.currentBps)
    }

    @Test
    fun `rising RTT trend lowers bitrate before queue overflows and respects floor and ceiling`() {
        val abr = AdaptiveBitrateController(initialCeilingBps = 8_000_000)
        // Baseline 12ms RTT.
        assertNull(
            abr.evaluate(nowMs = 0L, queueDepth = 0, totalDroppedFrames = 0L, latestRttMs = 12L)
        )
        // RTT inflates sharply even with queueDepth=1 -> rising EWMA triggers moderate cut.
        abr.evaluate(nowMs = 300L, queueDepth = 1, totalDroppedFrames = 0L, latestRttMs = 75L)
        val cut = abr.evaluate(
            nowMs = 600L,
            queueDepth = 1,
            totalDroppedFrames = 0L,
            latestRttMs = 120L
        )
        assertTrue(cut != null && cut < 8_000_000)

        // Lowering viewer ceiling immediately clamps currentBps below old rate.
        val clamped = abr.updateCeiling(4_000_000)
        assertEquals(4_000_000, clamped)
        assertEquals(4_000_000, abr.ceilingBps)

        // Repeated drops clamp at ProtocolV2.MIN_BITRATE_BPS (never below 1 Mbps).
        var t = 1_000L
        repeat(12) {
            t += 300L
            abr.evaluate(
                nowMs = t,
                queueDepth = 3,
                totalDroppedFrames = it.toLong() + 1,
                latestRttMs = 200L
            )
        }
        assertEquals(ProtocolV2.MIN_BITRATE_BPS, abr.currentBps)
    }

    @Test
    fun `simulated bursty link trace stays bounded and never exceeds viewer ceiling`() {
        val abr = AdaptiveBitrateController(initialCeilingBps = 10_000_000)
        val queueTrace = intArrayOf(0, 0, 1, 2, 3, 2, 1, 0, 0, 0, 0, 0, 0, 0, 0, 2, 0, 0, 0, 0)
        val dropTrace = longArrayOf(0, 0, 0, 0, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2)
        val rttTrace = longArrayOf(
            14, 15, 18, 28, 52, 48, 24, 16, 15, 14, 14, 14, 14, 14, 14, 42, 16, 15, 14, 14
        )

        var now = 0L
        var minSeen = Int.MAX_VALUE
        var maxSeen = 0
        for (i in queueTrace.indices) {
            now += 500L
            abr.evaluate(
                nowMs = now,
                queueDepth = queueTrace[i],
                totalDroppedFrames = dropTrace[i],
                latestRttMs = rttTrace[i]
            )
            minSeen = minOf(minSeen, abr.currentBps)
            maxSeen = maxOf(maxSeen, abr.currentBps)
            assertTrue(abr.currentBps in ProtocolV2.MIN_BITRATE_BPS..10_000_000)
        }
        assertTrue(
            "Expected ABR to react to congestion (<10 Mbps), min=$minSeen",
            minSeen < 10_000_000
        )
        assertEquals(10_000_000, maxSeen)
    }
}
