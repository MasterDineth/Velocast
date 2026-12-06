package com.mastersoft.velocast.server

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.Features
import java.util.Locale

/** Codec selection policy controlled via `--codec auto|h264|h265` (`PERF-11`). */
enum class CodecPreference(val wireName: String) {
    AUTO("auto"),
    H264_ONLY("h264"),
    PREFER_H265("h265")
    ;

    companion object {
        val DEFAULT: CodecPreference = AUTO

        fun parse(raw: String): CodecPreference = when (raw.trim().lowercase(Locale.ROOT)) {
            "auto" -> AUTO
            "h264", "avc" -> H264_ONLY
            "h265", "hevc" -> PREFER_H265
            else -> throw IllegalArgumentException("Unknown codec preference: $raw")
        }
    }
}

/** Snapshot of an encoder entry discovered on the device for hardware capability checks. */
data class EncoderCodecDescriptor(
    val name: String,
    val codec: Codec,
    val isHardwareAccelerated: Boolean,
    val supportsSurfaceInput: Boolean,
    val capabilities: CodecCapabilitiesSnapshot? = null
)

/** Queries available video encoders; abstracted for unit testing without Android framework. */
fun interface EncoderCodecCatalog {
    fun listEncoders(): List<EncoderCodecDescriptor>
}

/** Selected codec and optional explicit MediaCodec component name (`createByCodecName`). */
data class SelectedServerCodec(val codec: Codec, val codecName: String?)

/** Queries `MediaCodecList(REGULAR_CODECS)` for hardware-backed AVC and HEVC surface encoders. */
object AndroidEncoderCodecCatalog : EncoderCodecCatalog {
    private val softwarePrefixes = listOf(
        "c2.android.",
        "omx.google.",
        "omx.ffmpeg.",
        "c2.ffmpeg."
    )

    override fun listEncoders(): List<EncoderCodecDescriptor> = try {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        val out = ArrayList<EncoderCodecDescriptor>(infos.size)
        for (info in infos) {
            if (!info.isEncoder) continue
            addIfSupported(info, Codec.H264, MediaFormat.MIMETYPE_VIDEO_AVC, out)
            addIfSupported(info, Codec.H265, MediaFormat.MIMETYPE_VIDEO_HEVC, out)
        }
        out
    } catch (_: LinkageError) {
        emptyList()
    } catch (_: RuntimeException) {
        emptyList()
    }

    private fun addIfSupported(
        info: MediaCodecInfo,
        codec: Codec,
        mime: String,
        out: MutableList<EncoderCodecDescriptor>
    ) {
        val matchesMime = info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        if (!matchesMime) return
        val caps = readCapsQuietly(info, mime) ?: return
        val supportsSurface = caps.colorFormats?.any {
            it == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
        } == true
        val snapshot = CodecCapabilitiesSnapshot.fromCodecCapabilities(caps, codec)
        out += EncoderCodecDescriptor(
            name = info.name,
            codec = codec,
            isHardwareAccelerated = isHardwareBacked(info),
            supportsSurfaceInput = supportsSurface,
            capabilities = snapshot
        )
    }

    private fun readCapsQuietly(info: MediaCodecInfo, mime: String): MediaCodecInfo.CodecCapabilities? =
        try {
            info.getCapabilitiesForType(mime)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IllegalStateException) {
            null
        }

    internal fun isHardwareName(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        val isSwPrefix = softwarePrefixes.any { lower.startsWith(it) }
        val isSwSuffix = lower.contains(".sw.") || lower.endsWith(".secure")
        return !isSwPrefix && !isSwSuffix
    }

    private fun isHardwareBacked(info: MediaCodecInfo): Boolean {
        val nameOk = isHardwareName(info.name)
        val flagsOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated && !info.isSoftwareOnly && !info.isAlias
        } else {
            true
        }
        return nameOk && flagsOk
    }
}

/** Selects H.265 only when both client and server advertise hardware support (`PERF-11`). */
object ServerCodecSelector {
    fun supportsHardwareHevc(
        catalog: EncoderCodecCatalog,
        preference: CodecPreference = CodecPreference.AUTO
    ): Boolean = preference != CodecPreference.H264_ONLY &&
        findHardwareEncoder(catalog, Codec.H265) != null

    fun selectCodec(
        negotiatedFeatures: Int,
        preference: CodecPreference,
        catalog: EncoderCodecCatalog
    ): SelectedServerCodec {
        val hevcNegotiated = (negotiatedFeatures and Features.HEVC) != 0
        if (preference != CodecPreference.H264_ONLY && hevcNegotiated) {
            val hwHevc = findHardwareEncoder(catalog, Codec.H265)
            if (hwHevc != null) {
                return SelectedServerCodec(Codec.H265, hwHevc.name)
            }
        }
        val hwAvc = findHardwareEncoder(catalog, Codec.H264)
        return SelectedServerCodec(Codec.H264, hwAvc?.name)
    }

    private fun findHardwareEncoder(
        catalog: EncoderCodecCatalog,
        codec: Codec
    ): EncoderCodecDescriptor? = catalog.listEncoders().firstOrNull { desc ->
        desc.codec == codec &&
            desc.isHardwareAccelerated &&
            desc.supportsSurfaceInput &&
            !desc.name.endsWith(".cq", ignoreCase = true) &&
            !desc.name.endsWith(".hdr", ignoreCase = true)
    }
}
