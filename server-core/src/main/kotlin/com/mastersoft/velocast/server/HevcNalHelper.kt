package com.mastersoft.velocast.server

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Annex-B H.265/HEVC NAL scanner for verifying VPS/SPS/PPS and IRAP keyframe framing (`PERF-11`).
 */
object HevcNalHelper {
    private const val NAL_TYPE_SHIFT = 1
    private const val NAL_TYPE_MASK = 0x3F
    private const val NAL_IRAP_MIN = 16
    private const val NAL_IRAP_MAX = 23
    private const val NAL_VPS = 32
    private const val NAL_SPS = 33
    private const val NAL_PPS = 34
    private const val SHORT_START_CODE_LEN = 3
    private const val LONG_START_CODE_LEN = 4
    private const val START_CODE_ZERO = 0.toByte()
    private const val START_CODE_ONE = 1.toByte()

    fun containsVpsSpsPps(data: ByteArray, offset: Int, length: Int): Boolean {
        var hasVps = false
        var hasSps = false
        var hasPps = false
        scanNalUnits(data, offset, length) { nalStart, _ ->
            when (nalType(data[nalStart])) {
                NAL_VPS -> hasVps = true
                NAL_SPS -> hasSps = true
                NAL_PPS -> hasPps = true
            }
        }
        return hasVps && hasSps && hasPps
    }

    /** Zero-allocation `ByteBuffer` scan for VPS + SPS + PPS in an encoded MediaCodec buffer. */
    fun containsVpsSpsPps(buffer: ByteBuffer, offset: Int, length: Int): Boolean {
        var hasVps = false
        var hasSps = false
        var hasPps = false
        val end = offset + length
        var pos = findStartCodeInBuffer(buffer, offset, end)
        while (pos >= 0 && pos < end) {
            val scLen = startCodeLenInBuffer(buffer, pos, end)
            val nalStart = pos + scLen
            val nextStart = findStartCodeInBuffer(buffer, nalStart, end)
            val nalEnd = if (nextStart >= 0) nextStart else end
            if (nalStart < nalEnd) {
                when (nalType(buffer.get(nalStart))) {
                    NAL_VPS -> hasVps = true
                    NAL_SPS -> hasSps = true
                    NAL_PPS -> hasPps = true
                }
            }
            pos = nextStart
        }
        return hasVps && hasSps && hasPps
    }

    fun containsIrap(data: ByteArray, offset: Int, length: Int): Boolean {
        var found = false
        scanNalUnits(data, offset, length) { nalStart, _ ->
            if (nalType(data[nalStart]) in NAL_IRAP_MIN..NAL_IRAP_MAX) {
                found = true
            }
        }
        return found
    }

    fun extractVpsSpsPps(data: ByteArray, offset: Int, length: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        scanNalUnits(data, offset, length) { nalStart, nalEnd ->
            val type = nalType(data[nalStart])
            if (type == NAL_VPS || type == NAL_SPS || type == NAL_PPS) {
                out.write(0)
                out.write(0)
                out.write(0)
                out.write(1)
                out.write(data, nalStart, nalEnd - nalStart)
            }
        }
        val result = out.toByteArray()
        return if (result.isNotEmpty()) result else null
    }

    private fun nalType(headerByte: Byte): Int =
        (headerByte.toInt() ushr NAL_TYPE_SHIFT) and NAL_TYPE_MASK

    private inline fun scanNalUnits(
        data: ByteArray,
        offset: Int,
        length: Int,
        onNal: (nalStart: Int, nalEnd: Int) -> Unit
    ) {
        val end = offset + length
        var pos = findStartCode(data, offset, end)
        while (pos >= 0 && pos < end) {
            val scLen = startCodeLengthAt(data, pos, end)
            val nalStart = pos + scLen
            val nextStart = findStartCode(data, nalStart, end)
            val nalEnd = if (nextStart >= 0) nextStart else end
            if (nalStart < nalEnd) {
                onNal(nalStart, nalEnd)
            }
            pos = nextStart
        }
    }

    private fun findStartCode(data: ByteArray, from: Int, end: Int): Int {
        var found = -1
        var i = from
        while (i + SHORT_START_CODE_LEN <= end && found < 0) {
            if (data[i] == START_CODE_ZERO && data[i + 1] == START_CODE_ZERO) {
                val isShort = data[i + 2] == START_CODE_ONE
                val isLong = i + LONG_START_CODE_LEN <= end &&
                    data[i + 2] == START_CODE_ZERO &&
                    data[i + SHORT_START_CODE_LEN] == START_CODE_ONE
                if (isShort || isLong) found = i
            }
            i++
        }
        return found
    }

    private fun startCodeLengthAt(data: ByteArray, index: Int, end: Int): Int =
        if (index + LONG_START_CODE_LEN <= end &&
            data[index + 2] == START_CODE_ZERO &&
            data[index + SHORT_START_CODE_LEN] == START_CODE_ONE
        ) {
            LONG_START_CODE_LEN
        } else {
            SHORT_START_CODE_LEN
        }

    private fun findStartCodeInBuffer(buffer: ByteBuffer, from: Int, end: Int): Int {
        var found = -1
        var i = from
        while (i + SHORT_START_CODE_LEN <= end && found < 0) {
            if (buffer.get(i) == START_CODE_ZERO && buffer.get(i + 1) == START_CODE_ZERO) {
                val b2 = buffer.get(i + 2)
                val isShort = b2 == START_CODE_ONE
                val isLong = i + LONG_START_CODE_LEN <= end &&
                    b2 == START_CODE_ZERO &&
                    buffer.get(i + SHORT_START_CODE_LEN) == START_CODE_ONE
                if (isShort || isLong) found = i
            }
            i++
        }
        return found
    }

    private fun startCodeLenInBuffer(buffer: ByteBuffer, index: Int, end: Int): Int =
        if (index + LONG_START_CODE_LEN <= end &&
            buffer.get(index + 2) == START_CODE_ZERO &&
            buffer.get(index + SHORT_START_CODE_LEN) == START_CODE_ONE
        ) {
            LONG_START_CODE_LEN
        } else {
            SHORT_START_CODE_LEN
        }
}
