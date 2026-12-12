package com.mastersoft.velocast.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AudioProtocolTest {
    @Test
    fun handshakeNegotiatesAudioOpusFeatureBit() {
        val secret = ByteArray(ProtocolV2.SECRET_SIZE) { (it + 1).toByte() }
        val clientAuth = HkdfAuthenticator(secret, AuthMode.SESSION_SECRET)
        val serverAuth = HkdfAuthenticator(secret, AuthMode.SESSION_SECRET)
        val clientNonce = ByteArray(ProtocolV2.NONCE_SIZE) { 0x11 }
        val serverNonce = ByteArray(ProtocolV2.NONCE_SIZE) { 0x22 }

        val client = ClientHandshake(
            authenticator = clientAuth,
            features = Features.SECURE_CHANNEL or Features.AUDIO_OPUS,
            clientNonce = clientNonce
        )
        val server = ServerHandshake(
            authenticator = serverAuth,
            capabilities = Features.SECURE_CHANNEL or Features.AUDIO_OPUS,
            serverNonce = serverNonce
        )

        val hello = client.hello()
        val serverHello = server.onHello(hello.encode(), 0, hello.encodedSize)
        val clientProof = client.onServerHello(serverHello.encode(), 0, serverHello.encodedSize)
        val serverProof = server.onClientProof(clientProof.encode(), 0, clientProof.encodedSize)
        client.onServerProof(serverProof.encode(), 0, serverProof.encodedSize)

        assertTrue((client.negotiatedFeatures and Features.AUDIO_OPUS) != 0)
        assertTrue((server.negotiatedFeatures and Features.AUDIO_OPUS) != 0)
    }

    @Test
    fun audioConfigAndPacketFramesRoundTripOverAead() {
        val secret = ByteArray(ProtocolV2.SECRET_SIZE) { (it + 7).toByte() }
        val clientNonce = ByteArray(ProtocolV2.NONCE_SIZE) { 0x33 }
        val serverNonce = ByteArray(ProtocolV2.NONCE_SIZE) { 0x44 }
        val keys = HkdfAuthenticator(secret, AuthMode.SESSION_SECRET)
            .deriveSessionKeys(clientNonce, serverNonce)

        val out = ByteArrayOutputStream()
        val writer = FrameWriter(out).apply {
            cipher = keys.newServerOutboundCipher()
            phase = Phase.SESSION
        }
        val config = AudioConfig(
            sampleRateHz = ProtocolV2.AUDIO_SAMPLE_RATE_HZ,
            channelCount = ProtocolV2.AUDIO_CHANNEL_COUNT,
            csd = AudioConfig.buildOpusHead()
        )
        writer.writeMessage(config, FrameFlags.CONFIG)

        val opusPacket = byteArrayOf(0x78, 0x01, 0x02, 0x03, 0x04, 0x05)
        val pktHeader = FrameHeader().apply {
            type = MessageType.AUDIO
            flags = FrameFlags.RESET
            seq = 1
            ptsUs = 12_345_678L
            captureUs = 12_340_000L
        }
        writer.write(pktHeader, opusPacket, 0, opusPacket.size)

        val reader = FrameReader(ByteArrayInputStream(out.toByteArray())).apply {
            cipher = keys.newClientInboundCipher()
            phase = Phase.SESSION
        }

        val h1 = FrameHeader()
        assertTrue(reader.readHeader(h1))
        assertEquals(MessageType.AUDIO, h1.type)
        assertTrue(h1.isConfig)
        assertFalse(h1.isReset)
        val len1 = reader.readPayload(h1)
        val decodedConfig = AudioConfig.decode(reader.payload, 0, len1)
        assertEquals(config, decodedConfig)
        assertEquals("OpusHead", String(decodedConfig.csd, 0, 8, Charsets.US_ASCII))

        val h2 = FrameHeader()
        assertTrue(reader.readHeader(h2))
        assertEquals(MessageType.AUDIO, h2.type)
        assertFalse(h2.isConfig)
        assertTrue(h2.isReset)
        assertEquals(12_345_678L, h2.ptsUs)
        assertEquals(12_340_000L, h2.captureUs)
        val len2 = reader.readPayload(h2)
        assertArrayEquals(opusPacket, reader.payload.copyOf(len2))
        assertFalse(reader.readHeader(FrameHeader()))
        keys.close()
    }

    @Test
    fun audioFrameValidationRejectsMalformedInputs() {
        // AUDIO in handshake phase
        expectProtocolError(ErrorCode.UNEXPECTED_MESSAGE) {
            val h = FrameHeader().apply {
                type = MessageType.AUDIO
                flags = 0
                length = 4
            }
            FrameWriter(ByteArrayOutputStream()).write(h, ByteArray(4), 0, 4)
        }

        // AUDIO as client-to-server control packet
        expectProtocolError(ErrorCode.UNEXPECTED_MESSAGE) {
            val p = ControlPacket().apply { type = MessageType.AUDIO }
            ControlWriter(ByteArrayOutputStream()).apply { phase = Phase.SESSION }.write(p)
        }

        // KEYFRAME flag disallowed on AUDIO
        expectProtocolError(ErrorCode.MALFORMED_MESSAGE) {
            val h = FrameHeader().apply {
                type = MessageType.AUDIO
                flags = FrameFlags.KEYFRAME
                ptsUs = 100L
            }
            FrameWriter(ByteArrayOutputStream()).apply { phase = Phase.SESSION }
                .write(h, ByteArray(4), 0, 4)
        }

        // Negative PTS rejected
        expectProtocolError(ErrorCode.VALUE_OUT_OF_RANGE) {
            val h = FrameHeader().apply {
                type = MessageType.AUDIO
                flags = 0
                ptsUs = -1L
            }
            FrameWriter(ByteArrayOutputStream()).apply { phase = Phase.SESSION }
                .write(h, ByteArray(4), 0, 4)
        }

        // Empty payload rejected
        expectProtocolError(ErrorCode.MALFORMED_MESSAGE) {
            val h = FrameHeader().apply {
                type = MessageType.AUDIO
                flags = 0
            }
            FrameWriter(ByteArrayOutputStream()).apply { phase = Phase.SESSION }
                .write(h, ByteArray(0), 0, 0)
        }

        // Oversized AUDIO payload rejected
        expectProtocolError(ErrorCode.MESSAGE_TOO_LARGE) {
            val oversized = ByteArray(ProtocolV2.MAX_AUDIO_PAYLOAD + 1)
            val h = FrameHeader().apply {
                type = MessageType.AUDIO
                flags = 0
            }
            FrameWriter(ByteArrayOutputStream()).apply { phase = Phase.SESSION }
                .write(h, oversized, 0, oversized.size)
        }

        // Truncated AUDIO CONFIG frame rejected
        expectProtocolError(ErrorCode.MALFORMED_MESSAGE) {
            val h = FrameHeader().apply {
                type = MessageType.AUDIO
                flags = FrameFlags.CONFIG
            }
            FrameWriter(ByteArrayOutputStream()).apply { phase = Phase.SESSION }
                .write(h, ByteArray(ProtocolV2.AUDIO_CONFIG_FIXED_SIZE), 0, 5)
        }
    }

    @Test
    fun audioConfigValidationRejectsInvalidParameters() {
        expectProtocolError(ErrorCode.VALUE_OUT_OF_RANGE) {
            AudioConfig(sampleRateHz = 44_100, channelCount = 2, csd = byteArrayOf(1))
        }
        expectProtocolError(ErrorCode.VALUE_OUT_OF_RANGE) {
            AudioConfig(sampleRateHz = 48_000, channelCount = 6, csd = byteArrayOf(1))
        }
        expectProtocolError(ErrorCode.MALFORMED_MESSAGE) {
            AudioConfig(sampleRateHz = 48_000, channelCount = 2, csd = ByteArray(0))
        }
        expectProtocolError(ErrorCode.MESSAGE_TOO_LARGE) {
            AudioConfig(
                sampleRateHz = 48_000,
                channelCount = 2,
                csd = ByteArray(ProtocolV2.MAX_AUDIO_PAYLOAD)
            )
        }
    }

    private fun expectProtocolError(expected: ErrorCode, block: () -> Unit) {
        try {
            block()
        } catch (e: ProtocolException) {
            assertEquals(expected, e.code)
            return
        }
        fail("Expected ProtocolException($expected)")
    }
}
