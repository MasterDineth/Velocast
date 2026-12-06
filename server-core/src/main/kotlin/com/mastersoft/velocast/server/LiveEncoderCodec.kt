package com.mastersoft.velocast.server

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.view.Surface
import com.mastersoft.velocast.protocol.Codec
import java.io.IOException
import java.nio.ByteBuffer

/** Pure-JVM output buffer metadata decoupled from Android's `MediaCodec.BufferInfo`. */
class EncoderBufferInfo(
    var offset: Int = 0,
    var size: Int = 0,
    var presentationTimeUs: Long = 0L,
    var flags: Int = 0
)

/**
 * Abstraction over a configured video encoder instance (`MediaCodec` in production) so
 * [ScreenEncoder] keyframe-aligned reconfiguration and fallback paths are unit-testable (`PERF-05`).
 */
interface LiveEncoderCodec {
    val settings: SelectedEncoderSettings
    val supportsDynamicScaleAtIdr: Boolean

    fun createInputSurface(): Surface
    fun start()
    fun requestSyncFrame()
    fun tryUpdateBitrate(bitrateBps: Int): Boolean
    fun tryApplyAtIdr(
        width: Int,
        height: Int,
        fps: Int,
        bitrateBps: Int,
        sizeChanged: Boolean
    ): Boolean

    fun dequeueOutput(info: EncoderBufferInfo, timeoutUs: Long): Int
    fun getOutputBuffer(index: Int): ByteBuffer?
    fun extractCsdFromOutputFormat(): ByteArray?
    fun releaseOutputBuffer(index: Int)
    fun stopAndRelease(inputSurface: Surface?)
}

/** Factory creating configured [LiveEncoderCodec] instances for [ScreenEncoder]. */
fun interface EncoderSessionFactory {
    fun createAndConfigure(
        encodeWidth: Int,
        encodeHeight: Int,
        bitrateBps: Int,
        fps: Int,
        bitrateMode: BitrateMode,
        requestedCodec: Codec,
        preferredCodecName: String?,
        logger: Logger
    ): LiveEncoderCodec
}

/** Production [EncoderSessionFactory] backed by Android `MediaCodec`. */
object AndroidEncoderSessionFactory : EncoderSessionFactory {
    override fun createAndConfigure(
        encodeWidth: Int,
        encodeHeight: Int,
        bitrateBps: Int,
        fps: Int,
        bitrateMode: BitrateMode,
        requestedCodec: Codec,
        preferredCodecName: String?,
        logger: Logger
    ): LiveEncoderCodec {
        val configured = createAndConfigureWithFallback(
            encodeWidth = encodeWidth,
            encodeHeight = encodeHeight,
            bitrate = bitrateBps,
            frameRate = fps,
            bitrateMode = bitrateMode,
            requestedCodec = requestedCodec,
            preferredCodecName = preferredCodecName,
            logger = logger
        )
        return MediaCodecLiveEncoder(configured.codec, configured.settings, logger)
    }

    private fun createAndConfigureWithFallback(
        encodeWidth: Int,
        encodeHeight: Int,
        bitrate: Int,
        frameRate: Int,
        bitrateMode: BitrateMode,
        requestedCodec: Codec,
        preferredCodecName: String?,
        logger: Logger
    ): ConfiguredCodecResult {
        if (requestedCodec == Codec.H265) {
            try {
                return createSingleCodec(
                    encodeWidth = encodeWidth,
                    encodeHeight = encodeHeight,
                    bitrate = bitrate,
                    frameRate = frameRate,
                    bitrateMode = bitrateMode,
                    codec = Codec.H265,
                    preferredCodecName = preferredCodecName,
                    logger = logger
                )
            } catch (e: MediaCodec.CodecException) {
                logger.warn(TAG, "H.265 encoder configure failed; falling back to H.264", e)
            } catch (e: IllegalArgumentException) {
                logger.warn(TAG, "H.265 encoder rejected format; falling back to H.264", e)
            } catch (e: IllegalStateException) {
                logger.warn(TAG, "H.265 encoder illegal state; falling back to H.264", e)
            }
        }
        return createSingleCodec(
            encodeWidth = encodeWidth,
            encodeHeight = encodeHeight,
            bitrate = bitrate,
            frameRate = frameRate,
            bitrateMode = bitrateMode,
            codec = Codec.H264,
            preferredCodecName = if (requestedCodec == Codec.H264) preferredCodecName else null,
            logger = logger
        )
    }

    private fun createSingleCodec(
        encodeWidth: Int,
        encodeHeight: Int,
        bitrate: Int,
        frameRate: Int,
        bitrateMode: BitrateMode,
        codec: Codec,
        preferredCodecName: String?,
        logger: Logger
    ): ConfiguredCodecResult {
        val probe = instantiateEncoder(codec, preferredCodecName)
        val caps = queryCapabilities(probe, codec, logger)
        val candidates = EncoderFormatBuilder.buildCandidates(
            encodeWidth = encodeWidth,
            encodeHeight = encodeHeight,
            bitrateBps = bitrate,
            fps = frameRate,
            requestedMode = bitrateMode,
            caps = caps,
            codec = codec
        )

        var currentCodec: MediaCodec? = probe
        var lastError: RuntimeException? = null
        for (candidate in candidates) {
            val target = currentCodec ?: instantiateEncoder(codec, preferredCodecName)
            currentCodec = null
            try {
                target.configure(candidate.format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return ConfiguredCodecResult(target, candidate.settings)
            } catch (e: MediaCodec.CodecException) {
                lastError = e
                logger.warn(
                    TAG,
                    "Encoder format rejected (${candidate.settings.toStatusDetail()}); retrying",
                    e
                )
            } catch (e: IllegalArgumentException) {
                lastError = e
                logger.warn(
                    TAG,
                    "Encoder format invalid (${candidate.settings.toStatusDetail()}); retrying",
                    e
                )
            }
            releaseQuietly(target, logger)
        }

        throw lastError ?: IllegalStateException("Unable to configure ${codec.name} encoder")
    }

    private fun instantiateEncoder(codec: Codec, preferredCodecName: String?): MediaCodec {
        if (!preferredCodecName.isNullOrBlank()) {
            try {
                return MediaCodec.createByCodecName(preferredCodecName)
            } catch (_: IOException) {
                // Fall back to MIME-type lookup.
            } catch (_: IllegalArgumentException) {
                // Fall back to MIME-type lookup.
            }
        }
        val mime = when (codec) {
            Codec.H264 -> MediaFormat.MIMETYPE_VIDEO_AVC
            Codec.H265 -> MediaFormat.MIMETYPE_VIDEO_HEVC
        }
        return MediaCodec.createEncoderByType(mime)
    }

    private fun queryCapabilities(
        codec: MediaCodec,
        codecType: Codec,
        logger: Logger
    ): CodecCapabilitiesSnapshot? = try {
        CodecCapabilitiesSnapshot.fromMediaCodecInfo(codec.codecInfo, codecType)
    } catch (e: IllegalStateException) {
        logger.warn(TAG, "Unable to query MediaCodecInfo capabilities", e)
        null
    } catch (e: IllegalArgumentException) {
        logger.warn(TAG, "MediaCodecInfo lacks ${codecType.name} capabilities", e)
        null
    }

    private fun releaseQuietly(codec: MediaCodec, logger: Logger) {
        try {
            codec.release()
        } catch (e: IllegalStateException) {
            logger.warn(TAG, "Error releasing unconfigured encoder", e)
        }
    }

    private data class ConfiguredCodecResult(
        val codec: MediaCodec,
        val settings: SelectedEncoderSettings
    )

    private const val TAG = "ScreenEncoder"
}

private class MediaCodecLiveEncoder(
    private val codec: MediaCodec,
    override val settings: SelectedEncoderSettings,
    private val logger: Logger
) : LiveEncoderCodec {
    override val supportsDynamicScaleAtIdr: Boolean = false
    private val mcBufferInfo = MediaCodec.BufferInfo()

    override fun createInputSurface(): Surface = codec.createInputSurface()

    override fun start() {
        codec.start()
    }

    override fun requestSyncFrame() {
        try {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            codec.setParameters(params)
        } catch (e: IllegalStateException) {
            logger.warn(TAG, "Keyframe request failed", e)
        }
    }

    override fun tryUpdateBitrate(bitrateBps: Int): Boolean = try {
        val params = Bundle().apply {
            putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrateBps)
        }
        codec.setParameters(params)
        logger.info(TAG, "Updated bitrate dynamically to $bitrateBps bps")
        true
    } catch (e: IllegalStateException) {
        logger.warn(TAG, "Dynamic bitrate unsupported; scheduling reconfigure", e)
        false
    }

    override fun tryApplyAtIdr(
        width: Int,
        height: Int,
        fps: Int,
        bitrateBps: Int,
        sizeChanged: Boolean
    ): Boolean {
        if (sizeChanged) return false
        return try {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrateBps)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    putFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
                }
            }
            codec.setParameters(params)
            logger.info(TAG, "Applied live FPS=$fps, bitrate=$bitrateBps bps at IDR")
            true
        } catch (e: IllegalStateException) {
            logger.warn(TAG, "Live FPS/bitrate parameter update failed; hot-swapping codec", e)
            false
        }
    }

    override fun dequeueOutput(info: EncoderBufferInfo, timeoutUs: Long): Int {
        val index = codec.dequeueOutputBuffer(mcBufferInfo, timeoutUs)
        if (index >= 0) {
            info.offset = mcBufferInfo.offset
            info.size = mcBufferInfo.size
            info.presentationTimeUs = mcBufferInfo.presentationTimeUs
            info.flags = mcBufferInfo.flags
        }
        return index
    }

    override fun getOutputBuffer(index: Int): ByteBuffer? = codec.getOutputBuffer(index)

    override fun extractCsdFromOutputFormat(): ByteArray? =
        H264NalHelper.extractCsdFromFormat(codec.outputFormat)

    override fun releaseOutputBuffer(index: Int) {
        codec.releaseOutputBuffer(index, false)
    }

    override fun stopAndRelease(inputSurface: Surface?) {
        try {
            codec.stop()
        } catch (e: IllegalStateException) {
            logger.warn(TAG, "Error stopping MediaCodec", e)
        }
        try {
            codec.release()
        } catch (e: IllegalStateException) {
            logger.warn(TAG, "Error releasing MediaCodec", e)
        }
        if (inputSurface != null) {
            try {
                inputSurface.release()
            } catch (e: IllegalStateException) {
                logger.warn(TAG, "Error releasing encoder Surface", e)
            }
        }
    }

    private companion object {
        const val TAG = "ScreenEncoder"
    }
}
