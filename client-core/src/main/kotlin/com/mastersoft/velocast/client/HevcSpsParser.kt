package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.ProtocolV2

private object HevcAnnexBScanner {
    private const val NAL_HEADER_BYTES = 2
    private const val NAL_TYPE_SHIFT = 1
    private const val NAL_TYPE_MASK = 0x3F
    private const val NAL_SPS = 33
    private const val SHORT_START_CODE = 3
    private const val LONG_START_CODE = 4
    private const val EMULATION_BYTE = 0x03

    fun extractSpsRbsp(data: ByteArray, start: Int, end: Int): ByteArray? {
        val slice = findSpsSlice(data, start, end)
        return if (slice != null && slice.second - slice.first > NAL_HEADER_BYTES) {
            unescapeRbsp(data, slice.first + NAL_HEADER_BYTES, slice.second).takeIf {
                it.isNotEmpty()
            }
        } else {
            null
        }
    }

    private fun findSpsSlice(data: ByteArray, start: Int, end: Int): Pair<Int, Int>? {
        var pos = findStartCode(data, start, end)
        var match: Pair<Int, Int>? = null
        while (pos >= 0 && pos < end && match == null) {
            val scLen = startCodeLen(data, pos, end)
            val nalStart = pos + scLen
            val next = findStartCode(data, nalStart, end)
            val nalEnd = if (next >= 0) next else end
            if (nalStart + 1 < nalEnd) {
                val nalType = (data[nalStart].toInt() ushr NAL_TYPE_SHIFT) and NAL_TYPE_MASK
                if (nalType == NAL_SPS) {
                    match = nalStart to nalEnd
                }
            }
            pos = next
        }
        return match
    }

    private fun findStartCode(data: ByteArray, from: Int, end: Int): Int {
        var i = from
        var found = -1
        while (i + SHORT_START_CODE <= end && found < 0) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte() && isStartCodeAt(data, i, end)) {
                found = i
            }
            i++
        }
        return found
    }

    private fun isStartCodeAt(data: ByteArray, index: Int, end: Int): Boolean {
        val isShort = data[index + 2] == 1.toByte()
        val isLong = index + LONG_START_CODE <= end &&
            data[index + 2] == 0.toByte() &&
            data[index + SHORT_START_CODE] == 1.toByte()
        return isShort || isLong
    }

    private fun startCodeLen(data: ByteArray, index: Int, end: Int): Int =
        if (index + LONG_START_CODE <= end &&
            data[index + 2] == 0.toByte() &&
            data[index + SHORT_START_CODE] == 1.toByte()
        ) {
            LONG_START_CODE
        } else {
            SHORT_START_CODE
        }

    private fun unescapeRbsp(data: ByteArray, start: Int, end: Int): ByteArray {
        val out = ByteArray((end - start).coerceAtLeast(0))
        var outLen = 0
        var zeros = 0
        for (i in start until end) {
            val b = data[i].toInt() and 0xFF
            if (zeros == 2 && b == EMULATION_BYTE) {
                zeros = 0
            } else {
                out[outLen++] = b.toByte()
                zeros = if (b == 0) zeros + 1 else 0
            }
        }
        return out.copyOf(outLen)
    }
}

/**
 * Pure-JVM Annex-B H.265/HEVC Sequence Parameter Set (SPS) parser (`PERF-11`).
 *
 * Returns `null` on truncated, corrupted, or non-SPS payloads without throwing.
 */
object HevcSpsParser {
    private const val BITS_PER_BYTE = 8
    private const val VPS_ID_BITS = 4
    private const val MAX_SUB_LAYERS_BITS = 3
    private const val PROFILE_TIER_FIXED_BITS = 88
    private const val SUB_LAYER_PROFILE_BITS = 88
    private const val LEVEL_IDC_BITS = 8
    private const val CHROMA_420 = 1
    private const val CHROMA_422 = 2
    private const val CHROMA_444 = 3
    private const val MAX_SUB_LAYERS = 7
    private const val MAX_EXP_GOLOMB_ZEROS = 30
    private const val SUB_WIDTH_DOUBLE = 2

    fun parseDimensions(
        annexB: ByteArray,
        offset: Int = 0,
        length: Int = annexB.size - offset
    ): StreamDimensions? {
        val validRange = offset >= 0 && length > 0 && offset + length <= annexB.size
        val rbsp = if (validRange) {
            HevcAnnexBScanner.extractSpsRbsp(annexB, offset, offset + length)
        } else {
            null
        }
        return if (rbsp != null) parseSpsRbsp(rbsp) else null
    }

    private fun parseSpsRbsp(rbsp: ByteArray): StreamDimensions? {
        val reader = BitReader(rbsp)
        reader.skipBits(VPS_ID_BITS) // sps_video_parameter_set_id
        val maxSubLayersMinus1 = reader.readBits(MAX_SUB_LAYERS_BITS)
        var dims: StreamDimensions? = null
        if (maxSubLayersMinus1 <= MAX_SUB_LAYERS) {
            reader.readBit() // sps_temporal_id_nesting_flag
            skipProfileTierLevel(reader, maxSubLayersMinus1)
            reader.readUe() // sps_seq_parameter_set_id
            val chromaFormatIdc = reader.readUe()
            if (chromaFormatIdc <= CHROMA_444) {
                if (chromaFormatIdc == CHROMA_444) {
                    reader.readBit() // separate_colour_plane_flag
                }
                val picWidth = reader.readUe()
                val picHeight = reader.readUe()
                val crops = if (reader.readBit() == 1) {
                    intArrayOf(reader.readUe(), reader.readUe(), reader.readUe(), reader.readUe())
                } else {
                    intArrayOf(0, 0, 0, 0)
                }
                if (!reader.failed) {
                    dims = computeDimensions(picWidth, picHeight, chromaFormatIdc, crops)
                }
            }
        }
        return dims
    }

    private fun skipProfileTierLevel(reader: BitReader, maxSubLayersMinus1: Int) {
        // general_profile_space(2) + tier_flag(1) + profile_idc(5) + compat(32) + constraint(48)
        reader.skipBits(PROFILE_TIER_FIXED_BITS)
        reader.skipBits(LEVEL_IDC_BITS) // general_level_idc
        if (maxSubLayersMinus1 <= 0) return
        val profilePresent = BooleanArray(maxSubLayersMinus1)
        val levelPresent = BooleanArray(maxSubLayersMinus1)
        for (i in 0 until maxSubLayersMinus1) {
            profilePresent[i] = reader.readBit() == 1
            levelPresent[i] = reader.readBit() == 1
        }
        for (i in maxSubLayersMinus1 until MAX_SUB_LAYERS + 1) {
            reader.skipBits(2) // reserved_zero_2bits
        }
        for (i in 0 until maxSubLayersMinus1) {
            if (profilePresent[i]) reader.skipBits(SUB_LAYER_PROFILE_BITS)
            if (levelPresent[i]) reader.skipBits(LEVEL_IDC_BITS)
        }
    }

    private fun computeDimensions(
        picWidth: Int,
        picHeight: Int,
        chromaFormatIdc: Int,
        crops: IntArray
    ): StreamDimensions? {
        val subWidthC =
            if (chromaFormatIdc == CHROMA_420 || chromaFormatIdc == CHROMA_422) {
                SUB_WIDTH_DOUBLE
            } else {
                1
            }
        val subHeightC = if (chromaFormatIdc == CHROMA_420) SUB_WIDTH_DOUBLE else 1
        val width = picWidth.toLong() - (crops[0].toLong() + crops[1].toLong()) * subWidthC
        val height = picHeight.toLong() - (crops[2].toLong() + crops[3].toLong()) * subHeightC
        val valid = width in 1..ProtocolV2.MAX_DIMENSION && height in 1..ProtocolV2.MAX_DIMENSION
        return if (valid) StreamDimensions(width.toInt(), height.toInt()) else null
    }

    private class BitReader(private val data: ByteArray) {
        private var byteOffset = 0
        private var bitOffset = 0
        var failed = false
            private set

        fun markFailed() {
            failed = true
        }

        fun skipBits(count: Int) {
            repeat(count) {
                if (failed) return
                readBit()
            }
        }

        fun readBit(): Int {
            if (failed || byteOffset >= data.size) {
                failed = true
                return 0
            }
            val bit = (data[byteOffset].toInt() ushr (7 - bitOffset)) and 1
            bitOffset++
            if (bitOffset == BITS_PER_BYTE) {
                bitOffset = 0
                byteOffset++
            }
            return bit
        }

        fun readBits(count: Int): Int {
            var value = 0
            repeat(count) {
                value = (value shl 1) or readBit()
            }
            return value
        }

        fun readUe(): Int {
            var leadingZeros = 0
            while (!failed && readBit() == 0) {
                leadingZeros++
                if (leadingZeros > MAX_EXP_GOLOMB_ZEROS) {
                    failed = true
                }
            }
            val suffix = if (failed || leadingZeros == 0) 0 else readBits(leadingZeros)
            return if (failed || leadingZeros == 0) 0 else ((1 shl leadingZeros) - 1) + suffix
        }
    }
}
