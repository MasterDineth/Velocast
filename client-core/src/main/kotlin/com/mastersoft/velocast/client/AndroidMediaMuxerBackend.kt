package com.mastersoft.velocast.client

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import com.mastersoft.velocast.protocol.Codec
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FileDescriptor
import java.nio.ByteBuffer

/** Immutable video track configuration snapshot captured from `CONFIG` + `VIDEO_SIZE` (`S18C`). */
class RecordingVideoConfig(val codec: Codec, val width: Int, val height: Int, csd: ByteArray) {
    val csd: ByteArray = csd.copyOf()

    override fun equals(other: Any?): Boolean = other is RecordingVideoConfig &&
        codec == other.codec &&
        width == other.width &&
        height == other.height &&
        csd.contentEquals(other.csd)

    override fun hashCode(): Int {
        var result = codec.hashCode()
        result = HASH_PRIME * result + width
        result = HASH_PRIME * result + height
        result = HASH_PRIME * result + csd.contentHashCode()
        return result
    }

    override fun toString(): String =
        "RecordingVideoConfig(codec=$codec, width=$width, height=$height, csd=${csd.size}B)"

    private companion object {
        const val HASH_PRIME = 31
    }
}

/** Immutable AAC-LC (`audio/mp4a-latm`) audio track configuration for [MuxerBackend] (`S18C`). */
class RecordingAudioConfig(
    val sampleRateHz: Int,
    val channelCount: Int,
    csd0: ByteArray,
    val bitrateBps: Int = DEFAULT_AAC_BITRATE_BPS
) {
    val csd0: ByteArray = csd0.copyOf()

    override fun equals(other: Any?): Boolean = other is RecordingAudioConfig &&
        sampleRateHz == other.sampleRateHz &&
        channelCount == other.channelCount &&
        bitrateBps == other.bitrateBps &&
        csd0.contentEquals(other.csd0)

    override fun hashCode(): Int {
        var result = sampleRateHz
        result = HASH_PRIME * result + channelCount
        result = HASH_PRIME * result + bitrateBps
        result = HASH_PRIME * result + csd0.contentHashCode()
        return result
    }

    override fun toString(): String = "RecordingAudioConfig(sampleRateHz=$sampleRateHz, " +
        "channelCount=$channelCount, bitrateBps=$bitrateBps, csd0=${csd0.size}B)"

    companion object {
        const val DEFAULT_AAC_BITRATE_BPS = 128_000
        private const val HASH_PRIME = 31
    }
}

/**
 * Platform-isolated MP4 muxer backend (`MediaMuxer` in production, test double in JVM unit tests).
 */
interface MuxerBackend : Closeable {
    fun addVideoTrack(config: RecordingVideoConfig): Int
    fun addAudioTrack(config: RecordingAudioConfig): Int
    fun start()
    fun writeSampleData(
        trackIndex: Int,
        data: ByteArray,
        offset: Int,
        size: Int,
        ptsUs: Long,
        isKeyframe: Boolean
    )
    fun stop()
}

/**
 * Output destination for a screen recording (e.g. `MediaStore` row on API 29+ or app-external file
 * on API 26–28) with explicit commit/discard semantics so empty clips never leave 0-byte files.
 */
interface RecordingOutputTarget {
    val displayName: String
    val uriString: String
    fun openMuxer(): MuxerBackend
    fun commit()
    fun discard()
}

/** Pure-JVM Annex-B CSD splitter preparing `csd-0` / `csd-1` buffers for Android `MediaMuxer`. */
object RecordingCsdSplitter {
    private const val AVC_NAL_TYPE_MASK = 0x1F
    private const val AVC_NAL_SPS = 7
    private const val AVC_NAL_PPS = 8
    private const val HEVC_NAL_TYPE_SHIFT = 1
    private const val HEVC_NAL_TYPE_MASK = 0x3F
    private const val HEVC_NAL_VPS = 32
    private const val HEVC_NAL_SPS = 33
    private const val HEVC_NAL_PPS = 34
    private const val SHORT_START_CODE = 3
    private const val LONG_START_CODE = 4

    /** Splits H.264 Annex-B CSD into `(sps, pps)` buffers, preserving Annex-B start codes. */
    fun splitAvcCsd(csd: ByteArray): Pair<ByteArray, ByteArray?> {
        val spsOut = ByteArrayOutputStream()
        val ppsOut = ByteArrayOutputStream()
        forEachNalUnit(csd) { start, nalStart, end ->
            val nalType = csd[nalStart].toInt() and AVC_NAL_TYPE_MASK
            if (nalType == AVC_NAL_SPS) {
                spsOut.write(csd, start, end - start)
            } else if (nalType == AVC_NAL_PPS) {
                ppsOut.write(csd, start, end - start)
            }
        }
        val sps = spsOut.toByteArray()
        val pps = ppsOut.toByteArray()
        return if (sps.isNotEmpty() && pps.isNotEmpty()) {
            sps to pps
        } else {
            csd.copyOf() to null
        }
    }

    /** Extracts HEVC VPS/SPS/PPS Annex-B parameter sets for `csd-0` (or returns [csd] as-is). */
    fun extractHevcCsd(csd: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        forEachNalUnit(csd) { start, nalStart, end ->
            val nalType = (csd[nalStart].toInt() ushr HEVC_NAL_TYPE_SHIFT) and HEVC_NAL_TYPE_MASK
            if (nalType == HEVC_NAL_VPS || nalType == HEVC_NAL_SPS || nalType == HEVC_NAL_PPS) {
                out.write(csd, start, end - start)
            }
        }
        val extracted = out.toByteArray()
        return if (extracted.isNotEmpty()) extracted else csd.copyOf()
    }

    private fun forEachNalUnit(
        data: ByteArray,
        onUnit: (unitStart: Int, nalHeaderIndex: Int, unitEnd: Int) -> Unit
    ) {
        var pos = findStartCode(data, 0)
        while (pos >= 0 && pos < data.size) {
            val scLen = startCodeLen(data, pos)
            val nalStart = pos + scLen
            val next = findStartCode(data, nalStart)
            val unitEnd = if (next >= 0) next else data.size
            if (nalStart < unitEnd) {
                onUnit(pos, nalStart, unitEnd)
            }
            pos = next
        }
    }

    private fun findStartCode(data: ByteArray, from: Int): Int {
        var i = from
        var found = -1
        while (i + SHORT_START_CODE <= data.size && found < 0) {
            val zeros = data[i] == 0.toByte() && data[i + 1] == 0.toByte()
            if (zeros && isStartCodeAt(data, i)) {
                found = i
            }
            i++
        }
        return found
    }

    private fun isStartCodeAt(data: ByteArray, index: Int): Boolean {
        val isShort = data[index + 2] == 1.toByte()
        val isLong = index + LONG_START_CODE <= data.size &&
            data[index + 2] == 0.toByte() &&
            data[index + SHORT_START_CODE] == 1.toByte()
        return isShort || isLong
    }

    private fun startCodeLen(data: ByteArray, index: Int): Int {
        val isLong = index + LONG_START_CODE <= data.size &&
            data[index + 2] == 0.toByte() &&
            data[index + SHORT_START_CODE] == 1.toByte()
        return if (isLong) LONG_START_CODE else SHORT_START_CODE
    }
}

/**
 * Production [MuxerBackend] backed by Android's [MediaMuxer] (`MUXER_OUTPUT_MPEG_4`).
 *
 * Always accessed from [SessionRecorder]'s single dedicated writer thread.
 */
class AndroidMediaMuxerBackend private constructor(
    private val muxer: MediaMuxer,
    private val sdkInt: Int,
    private val onClose: () -> Unit
) : MuxerBackend {
    private val bufferInfo = MediaCodec.BufferInfo()
    private var started = false
    private var closed = false

    constructor(
        fd: FileDescriptor,
        sdkInt: Int = Build.VERSION.SDK_INT,
        onClose: () -> Unit = {}
    ) : this(
        muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4),
        sdkInt = sdkInt,
        onClose = onClose
    )

    constructor(
        outputPath: String,
        sdkInt: Int = Build.VERSION.SDK_INT,
        onClose: () -> Unit = {}
    ) : this(
        muxer = MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4),
        sdkInt = sdkInt,
        onClose = onClose
    )

    override fun addVideoTrack(config: RecordingVideoConfig): Int {
        val mime = when (config.codec) {
            Codec.H264 -> MediaFormat.MIMETYPE_VIDEO_AVC
            Codec.H265 -> MediaFormat.MIMETYPE_VIDEO_HEVC
        }
        val format = MediaFormat.createVideoFormat(mime, config.width, config.height)
        if (config.codec == Codec.H264) {
            val (sps, pps) = RecordingCsdSplitter.splitAvcCsd(config.csd)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(sps))
            if (pps != null) {
                format.setByteBuffer("csd-1", ByteBuffer.wrap(pps))
            }
        } else {
            val hevcCsd = RecordingCsdSplitter.extractHevcCsd(config.csd)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(hevcCsd))
        }
        return muxer.addTrack(format)
    }

    override fun addAudioTrack(config: RecordingAudioConfig): Int {
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            config.sampleRateHz,
            config.channelCount
        ).apply {
            setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC
            )
            setInteger(MediaFormat.KEY_BIT_RATE, config.bitrateBps)
            setByteBuffer("csd-0", ByteBuffer.wrap(config.csd0))
        }
        return muxer.addTrack(format)
    }

    override fun start() {
        muxer.start()
        started = true
    }

    override fun writeSampleData(
        trackIndex: Int,
        data: ByteArray,
        offset: Int,
        size: Int,
        ptsUs: Long,
        isKeyframe: Boolean
    ) {
        bufferInfo.offset = 0
        bufferInfo.size = size
        bufferInfo.presentationTimeUs = ptsUs
        bufferInfo.flags = if (isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        val sampleBuffer = ByteBuffer.wrap(data, offset, size)
        muxer.writeSampleData(trackIndex, sampleBuffer, bufferInfo)
    }

    override fun stop() {
        if (!started) return
        started = false
        muxer.stop()
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            if (started) {
                started = false
                try {
                    muxer.stop()
                } catch (_: IllegalStateException) {
                    // Best-effort stop during teardown.
                }
            }
            muxer.release()
        } finally {
            onClose()
        }
    }
}
