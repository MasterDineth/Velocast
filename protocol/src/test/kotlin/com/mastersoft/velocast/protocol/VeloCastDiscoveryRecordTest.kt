package com.mastersoft.velocast.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VeloCastDiscoveryRecordTest {

    @Test
    fun `round trips TXT attributes and wire encoding with and without launch method`() {
        val withMethod = VeloCastDiscoveryRecord(
            deviceId = "host-1234-abcd",
            protocolVersion = ProtocolV2.VERSION,
            launchMethod = "shizuku"
        )
        val attrs = withMethod.toTxtAttributes()
        assertEquals(withMethod, VeloCastDiscoveryRecord.fromTxtAttributes(attrs))

        val wire = withMethod.encodeTxtWire()
        assertEquals(withMethod, VeloCastDiscoveryRecord.decodeTxtWire(wire))

        val withoutMethod = VeloCastDiscoveryRecord(
            deviceId = "host-minimal_01:ab",
            protocolVersion = 2
        )
        assertEquals(
            withoutMethod,
            VeloCastDiscoveryRecord.fromTxtAttributes(withoutMethod.toTxtAttributes())
        )
        assertEquals(
            withoutMethod,
            VeloCastDiscoveryRecord.decodeTxtWire(withoutMethod.encodeTxtWire())
        )
        assertEquals("VeloCast-host-minimal", withoutMethod.suggestedServiceName())
    }

    @Test
    fun `decodes case-insensitive keys and ignores unknown attributes`() {
        val decoded = VeloCastDiscoveryRecord.fromTxtAttributes(
            mapOf(
                "ID" to "dev-42".toByteArray(),
                "PV" to "2".toByteArray(),
                "M" to "shizuku".toByteArray(),
                "extra" to "ignored".toByteArray(),
                "nullable" to null
            )
        )
        assertNotNull(decoded)
        assertEquals("dev-42", decoded?.deviceId)
        assertEquals(2, decoded?.protocolVersion)
        assertEquals("shizuku", decoded?.launchMethod)
    }

    @Test
    fun `normalizes service type and checks protocol compatibility`() {
        assertTrue(VeloCastDiscoveryRecord.isVeloCastServiceType("_velocast._tcp"))
        assertTrue(VeloCastDiscoveryRecord.isVeloCastServiceType(" _VELOCAST._TCP. "))
        assertFalse(VeloCastDiscoveryRecord.isVeloCastServiceType("_adb-tls-connect._tcp"))
        assertFalse(VeloCastDiscoveryRecord.isVeloCastServiceType(null))

        val v2 = VeloCastDiscoveryRecord(deviceId = "dev-1", protocolVersion = 2)
        val v3 = VeloCastDiscoveryRecord(deviceId = "dev-1", protocolVersion = 3)
        assertTrue(v2.isProtocolCompatible())
        assertFalse(v3.isProtocolCompatible())
    }

    @Test
    fun `rejects missing invalid or truncated discovery records cleanly`() {
        assertNull(VeloCastDiscoveryRecord.fromTxtAttributes(emptyMap()))
        assertNull(
            VeloCastDiscoveryRecord.fromTxtAttributes(
                mapOf("id" to "dev-1".toByteArray())
            )
        )
        assertNull(
            VeloCastDiscoveryRecord.fromTxtAttributes(
                mapOf("pv" to "2".toByteArray())
            )
        )
        assertNull(
            VeloCastDiscoveryRecord.fromTxtAttributes(
                mapOf(
                    "id" to "bad id with spaces".toByteArray(),
                    "pv" to "2".toByteArray()
                )
            )
        )
        assertNull(
            VeloCastDiscoveryRecord.fromTxtAttributes(
                mapOf(
                    "id" to "dev-1".toByteArray(),
                    "pv" to "not-a-number".toByteArray()
                )
            )
        )
        assertNull(
            VeloCastDiscoveryRecord.fromTxtAttributes(
                mapOf(
                    "id" to "dev-1".toByteArray(),
                    "pv" to "0".toByteArray()
                )
            )
        )
        assertNull(
            VeloCastDiscoveryRecord.fromTxtAttributes(
                mapOf(
                    "id" to "dev-1".toByteArray(),
                    "pv" to "2".toByteArray(),
                    "m" to "BAD METHOD".toByteArray()
                )
            )
        )
        // Truncated RFC 6763 wire length byte
        assertNull(VeloCastDiscoveryRecord.decodeTxtWire(byteArrayOf(10, 'i'.code.toByte())))
        // Missing '=' separator
        assertNull(
            VeloCastDiscoveryRecord.decodeTxtWire(
                byteArrayOf(
                    4,
                    'i'.code.toByte(),
                    'd'.code.toByte(),
                    '1'.code.toByte(),
                    '2'.code.toByte()
                )
            )
        )
        assertNull(VeloCastDiscoveryRecord.decodeTxtWire(ByteArray(0)))
    }
}
