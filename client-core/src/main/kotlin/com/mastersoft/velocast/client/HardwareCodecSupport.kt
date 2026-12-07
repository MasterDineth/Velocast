package com.mastersoft.velocast.client

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import com.mastersoft.velocast.protocol.Codec
import java.util.Locale

/** Viewer-side video codec negotiation preference (`PERF-11`). */
enum class ClientCodecPreference {
    AUTO,
    H264_ONLY,
    PREFER_H265
}

/** Normalized decoder metadata used for hardware capability filtering and unit testing. */
data class DecoderCodecDescriptor(
    val name: String,
    val codec: Codec,
    val isHardwareAccelerated: Boolean,
    val isSoftwareOnly: Boolean,
    val isAlias: Boolean = false
)

/**
 * Queries hardware-backed video decoders on the viewer device (`PERF-11`).
 *
 * Returns `false` / `null` safely when invoked under pure-JVM unit-test environments without
 * Android's `MediaCodecList` implementation.
 */
object HardwareCodecSupport {
    private val softwarePrefixes = listOf(
        "c2.android.",
        "omx.google.",
        "omx.ffmpeg.",
        "c2.ffmpeg."
    )

    fun hasHardwareHevcDecoder(): Boolean = findHardwareDecoderName(Codec.H265) != null

    fun findHardwareDecoderName(codec: Codec): String? =
        findHardwareDecoderName(codec, queryDecoders(), Build.VERSION.SDK_INT)

    internal fun findHardwareDecoderName(
        codec: Codec,
        descriptors: List<DecoderCodecDescriptor>,
        sdkInt: Int
    ): String? {
        val candidates = descriptors.filter { desc ->
            desc.codec == codec && isHardwareDecoder(desc, sdkInt)
        }
        val lowLatency = candidates.firstOrNull {
            it.name.contains("low_latency", ignoreCase = true)
        }
        return (lowLatency ?: candidates.firstOrNull())?.name
    }

    internal fun isHardwareDecoder(desc: DecoderCodecDescriptor, sdkInt: Int): Boolean {
        val lower = desc.name.lowercase(Locale.ROOT)
        val excludedName = softwarePrefixes.any { lower.startsWith(it) } ||
            lower.contains(".sw.") ||
            lower.endsWith(".secure")
        if (excludedName || desc.isAlias || desc.isSoftwareOnly) return false
        return if (sdkInt >= Build.VERSION_CODES.Q) {
            desc.isHardwareAccelerated
        } else {
            true
        }
    }

    private fun queryDecoders(): List<DecoderCodecDescriptor> = try {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        val out = ArrayList<DecoderCodecDescriptor>(infos.size)
        for (info in infos) {
            if (info.isEncoder) continue
            addCodecIfSupported(info, Codec.H264, MediaFormat.MIMETYPE_VIDEO_AVC, out)
            addCodecIfSupported(info, Codec.H265, MediaFormat.MIMETYPE_VIDEO_HEVC, out)
        }
        out
    } catch (_: LinkageError) {
        emptyList()
    } catch (_: RuntimeException) {
        emptyList()
    }

    private fun addCodecIfSupported(
        info: MediaCodecInfo,
        codec: Codec,
        mime: String,
        out: MutableList<DecoderCodecDescriptor>
    ) {
        if (!info.supportedTypes.any { it.equals(mime, ignoreCase = true) }) return
        val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated
        } else {
            true
        }
        val isSw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isSoftwareOnly
        } else {
            false
        }
        val isAlias = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isAlias
        } else {
            false
        }
        out += DecoderCodecDescriptor(
            name = info.name,
            codec = codec,
            isHardwareAccelerated = isHw,
            isSoftwareOnly = isSw,
            isAlias = isAlias
        )
    }
}
