package com.mastersoft.velocast.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RescueProtocolTest {
    @Test
    fun deviceActionAndStatusKindConstantsMatchExpectedIds() {
        assertEquals(4, DeviceAction.ACTION_DISPLAY_POWER_ON)
        assertEquals(5, DeviceAction.ACTION_DISPLAY_POWER_OFF)
        assertEquals(6, DeviceAction.ACTION_WAKE)
        assertEquals(DeviceAction.ACTION_DISPLAY_POWER_ON, DeviceAction.DISPLAY_POWER_ON.id)
        assertEquals(DeviceAction.ACTION_DISPLAY_POWER_OFF, DeviceAction.DISPLAY_POWER_OFF.id)
        assertEquals(DeviceAction.ACTION_WAKE, DeviceAction.WAKE.id)

        assertEquals(StatusKind.SCREEN_LOCKED, StatusKind.LOCKED)
        assertEquals(2, StatusKind.LOCKED.id)
        assertEquals(9, StatusKind.SCREEN_OFF.id)
        assertEquals(StatusKind.SCREEN_OFF, StatusKind.fromId(9))
    }

    @Test
    fun screenOffAndLockedStatusesAcceptOnlyZeroOrOne() {
        for (kind in listOf(StatusKind.SCREEN_OFF, StatusKind.LOCKED)) {
            val off = Status(kind, 0)
            val on = Status(kind, 1)
            assertEquals(off, Status.decode(off.encode(), 0, off.encodedSize))
            assertEquals(on, Status.decode(on.encode(), 0, on.encodedSize))

            for (bad in listOf(-1, 2, 100)) {
                val err = try {
                    Status(kind, bad)
                    null
                } catch (e: ProtocolException) {
                    e
                }
                assertEquals(ErrorCode.VALUE_OUT_OF_RANGE, err?.code)
            }
        }
    }

    @Test
    fun keyCodesForDigitMapsZeroThroughNineWithoutEchoingInvalidInput() {
        val expected = listOf(
            KeyCodes.KEY_0,
            KeyCodes.KEY_1,
            KeyCodes.KEY_2,
            KeyCodes.KEY_3,
            KeyCodes.KEY_4,
            KeyCodes.KEY_5,
            KeyCodes.KEY_6,
            KeyCodes.KEY_7,
            KeyCodes.KEY_8,
            KeyCodes.KEY_9
        )
        for (i in 0..9) {
            val ch = ('0'.code + i).toChar()
            val code = KeyCodes.forDigit(ch)
            assertEquals(expected[i], code)
            assertTrue(KeyCodes.isAllowed(code))
        }
        val err = try {
            KeyCodes.forDigit('x')
            null
        } catch (e: IllegalArgumentException) {
            e
        }
        assertEquals("Invalid PIN digit", err?.message)
    }

    @Test
    fun controlPacketToStringAndSecretRedactorMaskPinDigits() {
        val keyPacket = ControlPacket().apply {
            type = MessageType.KEY
            pointer = KeyAction.DOWN.id
            seq = 1
            param = KeyCodes.KEY_7
        }
        val rendered = keyPacket.toString()
        assertFalse(rendered.contains(KeyCodes.KEY_7.toString()))
        assertTrue(rendered.contains(SecretRedactor.REDACTED_MARKER))

        val redacted = SecretRedactor.redact("unlock_pin=1234 pin_code=9999 pin=0489")
        assertFalse(redacted.contains("1234"))
        assertFalse(redacted.contains("9999"))
        assertFalse(redacted.contains("0489"))
        assertEquals(
            "unlock_pin=<redacted> pin_code=<redacted> pin=<redacted>",
            redacted
        )
    }

    @Test
    fun secretRedactorScrubsUserMediaPathsAndNamesWithoutMaskingServerTmpPath() {
        val raw = "pull failed on '/storage/emulated/0/DCIM/Camera/IMG_2026_secret.jpg' " +
            "file_name=bank_statement.pdf " +
            "dest_uri=content://com.android.externalstorage.documents/tree/primary%3ARescue " +
            "server=/data/local/tmp/velocast-server.jar"
        val scrubbed = SecretRedactor.redact(raw)
        assertFalse(scrubbed.contains("IMG_2026_secret.jpg"))
        assertFalse(scrubbed.contains("bank_statement.pdf"))
        assertFalse(scrubbed.contains("externalstorage.documents"))
        assertTrue(scrubbed.contains("/data/local/tmp/velocast-server.jar"))
    }
}
