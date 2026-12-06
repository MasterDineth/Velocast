package com.mastersoft.velocast.server

import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HevcNegotiationAndNalTest {
    @Test
    fun `server advertises and selects H265 only when both ends support hardware HEVC`() {
        val hwHevcAndAvc = EncoderCodecCatalog {
            listOf(
                EncoderCodecDescriptor(
                    name = "c2.android.hevc.encoder",
                    codec = Codec.H265,
                    isHardwareAccelerated = false,
                    supportsSurfaceInput = true
                ),
                EncoderCodecDescriptor(
                    name = "c2.qti.hevc.encoder",
                    codec = Codec.H265,
                    isHardwareAccelerated = true,
                    supportsSurfaceInput = true
                ),
                EncoderCodecDescriptor(
                    name = "c2.qti.avc.encoder",
                    codec = Codec.H264,
                    isHardwareAccelerated = true,
                    supportsSurfaceInput = true
                )
            )
        }
        val swOnlyHevc = EncoderCodecCatalog {
            listOf(
                EncoderCodecDescriptor(
                    name = "c2.android.hevc.encoder",
                    codec = Codec.H265,
                    isHardwareAccelerated = false,
                    supportsSurfaceInput = true
                ),
                EncoderCodecDescriptor(
                    name = "c2.qti.avc.encoder",
                    codec = Codec.H264,
                    isHardwareAccelerated = true,
                    supportsSurfaceInput = true
                )
            )
        }

        assertTrue(ServerCodecSelector.supportsHardwareHevc(hwHevcAndAvc, CodecPreference.AUTO))
        assertFalse(
            ServerCodecSelector.supportsHardwareHevc(hwHevcAndAvc, CodecPreference.H264_ONLY)
        )
        assertFalse(ServerCodecSelector.supportsHardwareHevc(swOnlyHevc, CodecPreference.AUTO))

        // Both sides support HEVC -> chooses hardware H.265 encoder.
        val bothHw = ServerCodecSelector.selectCodec(
            negotiatedFeatures = Features.SECURE_CHANNEL or Features.HEVC,
            preference = CodecPreference.AUTO,
            catalog = hwHevcAndAvc
        )
        assertEquals(Codec.H265, bothHw.codec)
        assertEquals("c2.qti.hevc.encoder", bothHw.codecName)

        // Client did not set HEVC -> stays on H.264.
        val clientNoHevc = ServerCodecSelector.selectCodec(
            negotiatedFeatures = Features.SECURE_CHANNEL,
            preference = CodecPreference.AUTO,
            catalog = hwHevcAndAvc
        )
        assertEquals(Codec.H264, clientNoHevc.codec)
        assertEquals("c2.qti.avc.encoder", clientNoHevc.codecName)

        // Server forced to H264 -> stays on H.264 even if client wants HEVC.
        val forcedH264 = ServerCodecSelector.selectCodec(
            negotiatedFeatures = Features.SECURE_CHANNEL or Features.HEVC,
            preference = CodecPreference.H264_ONLY,
            catalog = hwHevcAndAvc
        )
        assertEquals(Codec.H264, forcedH264.codec)

        // Software-only HEVC -> never selects H.265.
        val serverSwHevc = ServerCodecSelector.selectCodec(
            negotiatedFeatures = Features.SECURE_CHANNEL or Features.HEVC,
            preference = CodecPreference.PREFER_H265,
            catalog = swOnlyHevc
        )
        assertEquals(Codec.H264, serverSwHevc.codec)
    }

    @Test
    fun `server args parse codec and abr flags and encoder status keeps H264 format`() {
        val args = ServerArgs.parse(arrayOf("--codec", "h265", "--abr", "off"))
        assertEquals(CodecPreference.PREFER_H265, args.codecPreference)
        assertFalse(args.adaptiveBitrate)

        val caps = CodecCapabilitiesSnapshot(
            supportsCbr = true,
            supportsVbr = true,
            supportsConstrainedBaseline = false,
            supportsHevcMain = true,
            maxHevcMainLevel = 120
        )
        val hevcSettings = EncoderFormatBuilder.selectPrimarySettings(
            bitrateBps = 6_000_000,
            fps = 60,
            requestedMode = BitrateMode.CBR,
            caps = caps,
            sdkInt = 35,
            codec = Codec.H265
        )
        assertEquals(Codec.H265, hevcSettings.codec)
        assertEquals("MAIN", hevcSettings.profileName)
        val status = Status(StatusKind.BITRATE, 6_000_000, hevcSettings.toStatusDetail())
        assertTrue(status.detail.contains("codec=H265"))
    }

    @Test
    fun `hevc nal helper detects and extracts vps sps pps and irap in array and ByteBuffer`() {
        // NAL types in byte0: (type << 1)
        // VPS=32 -> 0x40, SPS=33 -> 0x42, PPS=34 -> 0x44, IDR_W_RADL=19 -> 0x26, TRAIL_R=1 -> 0x02
        val vpsSpsPpsIdr = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x40, 0x01, 0x0C,
            0x00, 0x00, 0x00, 0x01, 0x42, 0x01, 0x01,
            0x00, 0x00, 0x00, 0x01, 0x44, 0x01, 0xC1.toByte(),
            0x00, 0x00, 0x00, 0x01, 0x26, 0x01, 0xAF.toByte()
        )
        assertTrue(HevcNalHelper.containsVpsSpsPps(vpsSpsPpsIdr, 0, vpsSpsPpsIdr.size))
        assertTrue(
            HevcNalHelper.containsVpsSpsPps(
                ByteBuffer.wrap(vpsSpsPpsIdr),
                0,
                vpsSpsPpsIdr.size
            )
        )
        assertTrue(HevcNalHelper.containsIrap(vpsSpsPpsIdr, 0, vpsSpsPpsIdr.size))

        val csd = HevcNalHelper.extractVpsSpsPps(vpsSpsPpsIdr, 0, vpsSpsPpsIdr.size)
        assertNotNull(csd)
        assertArrayEquals(vpsSpsPpsIdr.copyOfRange(0, 21), csd)

        val trailSlice = byteArrayOf(0x00, 0x00, 0x01, 0x02, 0x01, 0x99.toByte())
        assertFalse(HevcNalHelper.containsVpsSpsPps(trailSlice, 0, trailSlice.size))
        assertFalse(
            HevcNalHelper.containsVpsSpsPps(ByteBuffer.wrap(trailSlice), 0, trailSlice.size)
        )
        assertFalse(HevcNalHelper.containsIrap(trailSlice, 0, trailSlice.size))
        assertNull(HevcNalHelper.extractVpsSpsPps(trailSlice, 0, trailSlice.size))
    }
}
