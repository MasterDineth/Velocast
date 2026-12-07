package com.mastersoft.velocast.protocol

/**
 * Encodes the client's most recent measured RTT (in milliseconds) into the 32-bit `PING.param`
 * token so the server receives live RTT samples on every heartbeat without changing the wire
 * packet layout (`PERF-10`).
 *
 * Layout when RTT is present: `[0x56 (8b)] [seq8 (8b)] [rttMs (16b, 1..65535)]`.
 */
object PingRttTokenCodec {
    private const val MAGIC_TAG = 0x56
    private const val TAG_SHIFT = 24
    private const val SEQ_SHIFT = 16
    private const val SEQ_MASK_8 = 0xFF
    private const val SEQ_ONLY_MASK = 0x00FF_FFFF
    private const val RTT_MASK = 0xFFFF
    private const val MICROS_PER_MILLI = 1_000L

    fun encode(seq: Int, latestRttUs: Long?): Int {
        if (latestRttUs == null || latestRttUs < 0L) {
            return seq and SEQ_ONLY_MASK
        }
        val rttMs = (latestRttUs / MICROS_PER_MILLI).coerceIn(1L, RTT_MASK.toLong()).toInt()
        return (MAGIC_TAG shl TAG_SHIFT) or ((seq and SEQ_MASK_8) shl SEQ_SHIFT) or rttMs
    }

    fun decodeRttMsOrNull(token: Int): Long? {
        if ((token ushr TAG_SHIFT) != MAGIC_TAG) return null
        val rttMs = token and RTT_MASK
        return if (rttMs > 0) rttMs.toLong() else null
    }
}
