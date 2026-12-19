package com.mastersoft.velocast.client

import android.media.MediaCodec
import android.view.Surface
import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.CodecConfig
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.FrameFlags
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HevcDecoderAndSpsTest {
    @Test
    fun `hardware codec filter ignores software and secure decoders across api levels`() {
        val listWithOnlySw = listOf(
            DecoderCodecDescriptor(
                name = "c2.android.hevc.decoder",
                codec = Codec.H265,
                isHardwareAccelerated = false,
                isSoftwareOnly = true
            ),
            DecoderCodecDescriptor(
                name = "c2.qti.hevc.decoder.secure",
                codec = Codec.H265,
                isHardwareAccelerated = true,
                isSoftwareOnly = false
            )
        )
        assertNull(HardwareCodecSupport.findHardwareDecoderName(Codec.H265, listWithOnlySw, 36))
        assertNull(HardwareCodecSupport.findHardwareDecoderName(Codec.H265, listWithOnlySw, 28))

        val listWithHw = listWithOnlySw + listOf(
            DecoderCodecDescriptor(
                name = "c2.qti.hevc.decoder",
                codec = Codec.H265,
                isHardwareAccelerated = true,
                isSoftwareOnly = false
            ),
            DecoderCodecDescriptor(
                name = "c2.qti.hevc.decoder.low_latency",
                codec = Codec.H265,
                isHardwareAccelerated = true,
                isSoftwareOnly = false
            )
        )
        assertEquals(
            "c2.qti.hevc.decoder.low_latency",
            HardwareCodecSupport.findHardwareDecoderName(Codec.H265, listWithHw, 36)
        )

        val featuresWithHw = SessionConfig.defaultWantedFeatures(
            codecPreference = ClientCodecPreference.AUTO,
            hwHevcSupported = true
        )
        val featuresPreferHevc = SessionConfig.defaultWantedFeatures(
            codecPreference = ClientCodecPreference.PREFER_H265,
            hwHevcSupported = false
        )
        val featuresH264Only = SessionConfig.defaultWantedFeatures(
            codecPreference = ClientCodecPreference.H264_ONLY,
            hwHevcSupported = true
        )
        assertTrue((featuresWithHw and Features.HEVC) != 0)
        assertTrue((featuresPreferHevc and Features.HEVC) != 0)
        assertEquals(0, featuresH264Only and Features.HEVC)
    }

    @Test
    fun `hevc sps parser extracts coded and cropped dimensions and rejects bad inputs`() {
        val sps1080x2400 = buildSyntheticHevcSps(1080, 2400)
        assertEquals(StreamDimensions(1080, 2400), HevcSpsParser.parseDimensions(sps1080x2400))

        // Coded 1920x1088 with bottom conformance crop of 4 -> 1920x1080 (subHeightC=2 for 4:2:0).
        val sps1080p = buildSyntheticHevcSps(1920, 1088, cropBottom = 4)
        assertEquals(StreamDimensions(1920, 1080), HevcSpsParser.parseDimensions(sps1080p))

        assertNull(HevcSpsParser.parseDimensions(ByteArray(0)))
        assertNull(HevcSpsParser.parseDimensions(byteArrayOf(0, 0, 0, 1, 0x42, 0x01)))
    }

    @Test
    fun `video decoder instantiates H265 decoder when receiving HEVC CodecConfig`() {
        val requestedCodecs = CopyOnWriteArrayList<Codec>()
        val createdFormats = CopyOnWriteArrayList<DecoderFormatConfig>()
        val factory = object : DecoderCodecFactory {
            override fun createAvcDecoder(): DecoderCodecAdapter = createDecoder(Codec.H264)

            override fun createDecoder(codec: Codec): DecoderCodecAdapter {
                requestedCodecs += codec
                return object : DecoderCodecAdapter {
                    override fun setCallback(callback: DecoderCodecCallback) = Unit
                    override fun configure(config: DecoderFormatConfig, surface: Surface) {
                        createdFormats += config
                    }
                    override fun start() = Unit
                    override fun flush() = Unit
                    override fun reset() = Unit
                    override fun setOutputSurface(surface: Surface) = Unit
                    override fun getInputBuffer(index: Int): ByteBuffer? = null
                    override fun queueInputBuffer(
                        index: Int,
                        offset: Int,
                        size: Int,
                        presentationTimeUs: Long,
                        flags: Int
                    ) = Unit
                    override fun releaseOutputBuffer(index: Int, render: Boolean) = Unit
                    override fun stop() = Unit
                    override fun release() = Unit
                }
            }
        }
        val decoder = VideoDecoder(
            codecFactory = factory,
            initialWidth = 1080,
            initialHeight = 2400,
            recoveryExecutor = Executor { it.run() }
        )
        decoder.start(dummySurface())
        try {
            val hevcSps = buildSyntheticHevcSps(1080, 2400)
            decoder.onCodecConfig(CodecConfig(Codec.H265, hevcSps), FrameFlags.CONFIG)

            assertEquals(listOf(Codec.H264, Codec.H265), requestedCodecs)
            assertEquals(Codec.H265, createdFormats.last().codec)
            assertEquals(1080, createdFormats.last().width)
            assertEquals(2400, createdFormats.last().height)
        } finally {
            decoder.stop()
        }
    }

    private fun buildSyntheticHevcSps(width: Int, height: Int, cropBottom: Int = 0): ByteArray {
        val bits = BitWriter()
        bits.writeBits(0, 4) // sps_video_parameter_set_id
        bits.writeBits(0, 3) // sps_max_sub_layers_minus1
        bits.writeBits(1, 1) // sps_temporal_id_nesting_flag
        // profile_tier_level(1, 0): 88 + 8 = 96 zero/profile bits
        bits.writeBits(1, 8) // space/tier/profile_idc=1
        repeat(10) { bits.writeBits(0, 8) }
        bits.writeBits(120, 8) // general_level_idc
        bits.writeUe(0) // sps_seq_parameter_set_id
        bits.writeUe(1) // chroma_format_idc = 1 (4:2:0)
        bits.writeUe(width)
        bits.writeUe(height)
        if (cropBottom > 0) {
            bits.writeBits(1, 1)
            bits.writeUe(0)
            bits.writeUe(0)
            bits.writeUe(0)
            bits.writeUe(cropBottom)
        } else {
            bits.writeBits(0, 1)
        }
        val rbsp = bits.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x42, 0x01))
        out.write(rbsp)
        return out.toByteArray()
    }

    private fun dummySurface(): Surface {
        val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null)
        val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        return allocate.invoke(unsafe, Surface::class.java) as Surface
    }

    private class BitWriter {
        private val out = ByteArrayOutputStream()
        private var cur = 0
        private var bitCount = 0

        fun writeBits(value: Int, count: Int) {
            for (i in (count - 1) downTo 0) {
                cur = (cur shl 1) or ((value ushr i) and 1)
                bitCount++
                if (bitCount == 8) {
                    out.write(cur)
                    cur = 0
                    bitCount = 0
                }
            }
        }

        fun writeUe(value: Int) {
            val code = value + 1
            val bits = 32 - Integer.numberOfLeadingZeros(code)
            repeat(bits - 1) { writeBits(0, 1) }
            writeBits(code, bits)
        }

        fun toByteArray(): ByteArray {
            if (bitCount > 0) {
                out.write(cur shl (8 - bitCount))
            }
            return out.toByteArray()
        }
    }
}
