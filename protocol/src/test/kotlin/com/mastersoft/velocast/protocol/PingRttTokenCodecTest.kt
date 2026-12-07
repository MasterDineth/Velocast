package com.mastersoft.velocast.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PingRttTokenCodecTest {
    @Test
    fun `encodes and decodes rtt ms while keeping tokens distinct across sequences`() {
        assertNull(PingRttTokenCodec.decodeRttMsOrNull(PingRttTokenCodec.encode(seq = 1, null)))
        assertNull(PingRttTokenCodec.decodeRttMsOrNull(PingRttTokenCodec.encode(seq = 9, -1L)))

        val subMs = PingRttTokenCodec.encode(seq = 1, latestRttUs = 300L)
        assertEquals(1L, PingRttTokenCodec.decodeRttMsOrNull(subMs))

        val normal = PingRttTokenCodec.encode(seq = 2, latestRttUs = 42_500L)
        assertEquals(42L, PingRttTokenCodec.decodeRttMsOrNull(normal))
        assertNotEquals(
            PingRttTokenCodec.encode(seq = 2, latestRttUs = 42_000L),
            PingRttTokenCodec.encode(seq = 3, latestRttUs = 42_000L)
        )

        val clampedMax = PingRttTokenCodec.encode(seq = 4, latestRttUs = 90_000_000L)
        assertEquals(65_535L, PingRttTokenCodec.decodeRttMsOrNull(clampedMax))
    }
}
