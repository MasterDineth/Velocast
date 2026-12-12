package com.mastersoft.velocast.protocol

/** Size and orientation of a display in pixels. [rotation] is in quarter turns (0..3). */
data class DisplayGeometry(val width: Int, val height: Int, val rotation: Int) {
    init {
        Validators.dimension(width)
        Validators.dimension(height)
        Validators.rotation(rotation)
    }

    internal fun writeTo(w: PayloadWriter) {
        w.u16(width)
        w.u16(height)
        w.u8(rotation)
    }

    companion object {
        internal fun read(r: PayloadReader): DisplayGeometry {
            val width = r.u16()
            val height = r.u16()
            val rotation = r.u8()
            return DisplayGeometry(width, height, rotation)
        }
    }
}

/**
 * Server to client: the encoded stream size and the geometry of the physical display. Touch
 * coordinates are normalised, and the server maps them with [display]. Sent after CONFIG and
 * again whenever either changes (FUN-01); it carries the RESET flag.
 */
data class VideoSize(val streamWidth: Int, val streamHeight: Int, val display: DisplayGeometry) :
    Payload {
    init {
        Validators.dimension(streamWidth)
        Validators.dimension(streamHeight)
    }

    override val type: MessageType get() = MessageType.VIDEO_SIZE
    override val encodedSize: Int get() = ProtocolV2.VIDEO_SIZE_PAYLOAD_SIZE

    override fun encodeTo(dest: ByteArray, offset: Int): Int {
        val w = PayloadWriter(dest, offset)
        w.u16(streamWidth)
        w.u16(streamHeight)
        display.writeTo(w)
        return w.written
    }

    companion object {
        fun decode(buf: ByteArray, offset: Int, length: Int): VideoSize {
            val r = PayloadReader(buf, offset, length)
            val streamWidth = r.u16()
            val streamHeight = r.u16()
            val display = DisplayGeometry.read(r)
            r.expectEnd()
            return VideoSize(streamWidth, streamHeight, display)
        }
    }
}

/** Server to client: codec and codec-specific data (SPS/PPS, VPS/SPS/PPS). */
class CodecConfig(val codec: Codec, csd: ByteArray) : Payload {
    val csd: ByteArray = csd.copyOf()

    init {
        if (csd.isEmpty()) {
            fail(ErrorCode.MALFORMED_MESSAGE, "codec config must not be empty")
        }
        if (csd.size > ProtocolV2.MAX_PAYLOAD - 1) {
            fail(
                ErrorCode.MESSAGE_TOO_LARGE,
                "codec config size exceeds ${ProtocolV2.MAX_PAYLOAD - 1}"
            )
        }
    }

    override val type: MessageType get() = MessageType.CONFIG
    override val encodedSize: Int get() = 1 + csd.size

    override fun encodeTo(dest: ByteArray, offset: Int): Int {
        val w = PayloadWriter(dest, offset)
        w.u8(codec.id)
        w.bytes(csd)
        return w.written
    }

    override fun equals(other: Any?): Boolean = other is CodecConfig && codec == other.codec &&
        csd.contentEquals(other.csd)

    override fun hashCode(): Int = 31 * codec.hashCode() + csd.contentHashCode()

    override fun toString(): String = "CodecConfig(codec=$codec, csd=${csd.size} bytes)"

    companion object {
        fun decode(buf: ByteArray, offset: Int, length: Int): CodecConfig {
            val r = PayloadReader(buf, offset, length)
            val codec = Codec.fromId(r.u8()) ?: fail(ErrorCode.VALUE_OUT_OF_RANGE, "unknown codec")
            return CodecConfig(codec, r.bytes(r.remaining))
        }
    }
}

/**
 * Server to client: Opus audio stream configuration carried in a [MessageType.AUDIO] frame with
 * [FrameFlags.CONFIG] set (`S18B`).
 */
class AudioConfig(
    val sampleRateHz: Int = ProtocolV2.AUDIO_SAMPLE_RATE_HZ,
    val channelCount: Int = ProtocolV2.AUDIO_CHANNEL_COUNT,
    csd: ByteArray
) : Payload {
    val csd: ByteArray = csd.copyOf()

    init {
        if (sampleRateHz !in SUPPORTED_SAMPLE_RATES) {
            fail(
                ErrorCode.VALUE_OUT_OF_RANGE,
                "unsupported Opus sample rate $sampleRateHz"
            )
        }
        if (channelCount !in MIN_CHANNELS..MAX_CHANNELS) {
            fail(
                ErrorCode.VALUE_OUT_OF_RANGE,
                "unsupported Opus channel count $channelCount"
            )
        }
        if (csd.isEmpty()) {
            fail(ErrorCode.MALFORMED_MESSAGE, "audio config csd must not be empty")
        }
        val maxCsd = ProtocolV2.MAX_AUDIO_PAYLOAD - ProtocolV2.AUDIO_CONFIG_FIXED_SIZE
        if (csd.size > maxCsd) {
            fail(ErrorCode.MESSAGE_TOO_LARGE, "audio config csd exceeds $maxCsd bytes")
        }
    }

    override val type: MessageType get() = MessageType.AUDIO
    override val encodedSize: Int get() = ProtocolV2.AUDIO_CONFIG_FIXED_SIZE + csd.size

    override fun encodeTo(dest: ByteArray, offset: Int): Int {
        val w = PayloadWriter(dest, offset)
        w.i32(sampleRateHz)
        w.u8(channelCount)
        w.bytes(csd)
        return w.written
    }

    override fun equals(other: Any?): Boolean = other is AudioConfig &&
        sampleRateHz == other.sampleRateHz &&
        channelCount == other.channelCount &&
        csd.contentEquals(other.csd)

    override fun hashCode(): Int {
        var result = sampleRateHz
        result = 31 * result + channelCount
        result = 31 * result + csd.contentHashCode()
        return result
    }

    override fun toString(): String =
        "AudioConfig(sampleRateHz=$sampleRateHz, channels=$channelCount, csd=${csd.size} bytes)"

    companion object {
        private const val MIN_CHANNELS = 1
        private const val MAX_CHANNELS = 2
        private const val OPUS_HEAD_SIZE = 19
        private const val OPUS_HEAD_VERSION: Byte = 1
        private const val OPUS_DEFAULT_PRE_SKIP = 312
        private const val OFF_VERSION = 8
        private const val OFF_CHANNELS = 9
        private const val OFF_PRE_SKIP_LO = 10
        private const val OFF_PRE_SKIP_HI = 11
        private const val OFF_RATE_0 = 12
        private const val OFF_RATE_1 = 13
        private const val OFF_RATE_2 = 14
        private const val OFF_RATE_3 = 15
        private const val OFF_GAIN_LO = 16
        private const val OFF_GAIN_HI = 17
        private const val OFF_MAPPING = 18
        private const val BYTE_MASK = 0xFF
        private const val SHIFT_8 = 8
        private const val SHIFT_16 = 16
        private const val SHIFT_24 = 24
        private val SUPPORTED_SAMPLE_RATES = intArrayOf(8_000, 12_000, 16_000, 24_000, 48_000)

        fun decode(buf: ByteArray, offset: Int, length: Int): AudioConfig {
            val r = PayloadReader(buf, offset, length)
            val sampleRateHz = r.i32()
            val channelCount = r.u8()
            return AudioConfig(sampleRateHz, channelCount, r.bytes(r.remaining))
        }

        /**
         * Builds a standard 19-byte RFC 7845 `OpusHead` identification header suitable for Android
         * `MediaCodec` `audio/opus` `csd-0`.
         */
        fun buildOpusHead(
            sampleRateHz: Int = ProtocolV2.AUDIO_SAMPLE_RATE_HZ,
            channelCount: Int = ProtocolV2.AUDIO_CHANNEL_COUNT,
            preSkipSamples: Int = OPUS_DEFAULT_PRE_SKIP
        ): ByteArray {
            if (sampleRateHz !in SUPPORTED_SAMPLE_RATES) {
                fail(ErrorCode.VALUE_OUT_OF_RANGE, "unsupported Opus sample rate $sampleRateHz")
            }
            if (channelCount !in MIN_CHANNELS..MAX_CHANNELS) {
                fail(ErrorCode.VALUE_OUT_OF_RANGE, "unsupported Opus channel count $channelCount")
            }
            val head = ByteArray(OPUS_HEAD_SIZE)
            "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(head, 0)
            head[OFF_VERSION] = OPUS_HEAD_VERSION
            head[OFF_CHANNELS] = channelCount.toByte()
            head[OFF_PRE_SKIP_LO] = (preSkipSamples and BYTE_MASK).toByte()
            head[OFF_PRE_SKIP_HI] = ((preSkipSamples ushr SHIFT_8) and BYTE_MASK).toByte()
            head[OFF_RATE_0] = (sampleRateHz and BYTE_MASK).toByte()
            head[OFF_RATE_1] = ((sampleRateHz ushr SHIFT_8) and BYTE_MASK).toByte()
            head[OFF_RATE_2] = ((sampleRateHz ushr SHIFT_16) and BYTE_MASK).toByte()
            head[OFF_RATE_3] = ((sampleRateHz ushr SHIFT_24) and BYTE_MASK).toByte()
            head[OFF_GAIN_LO] = 0
            head[OFF_GAIN_HI] = 0
            head[OFF_MAPPING] = 0
            return head
        }
    }
}
