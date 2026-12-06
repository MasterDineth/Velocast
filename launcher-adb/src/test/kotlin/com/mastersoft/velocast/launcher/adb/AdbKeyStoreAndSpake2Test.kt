package com.mastersoft.velocast.launcher.adb

import com.mastersoft.velocast.protocol.JvmAesGcmEnvelopeCipher
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import java.nio.file.Files
import java.security.SecureRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdbKeyStoreAndSpake2Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `KeystoreProtectedAdbKeyStore persists RSA-2048 identity and detects tampering`() {
        val masterKey = ByteArray(32) { (it + 7).toByte() }
        val dir = tempFolder.newFolder("adb_keys").toPath()
        val store1 = KeystoreProtectedAdbKeyStore(dir, JvmAesGcmEnvelopeCipher(masterKey))

        val created = store1.getOrCreateIdentity("viewer_primary")
        assertTrue(store1.hasIdentity("viewer_primary"))
        assertEquals(setOf("viewer_primary"), store1.listAliases())
        created.certificate.verify(created.publicKey)

        // Reload from disk in a brand-new instance with the same master key.
        val store2 = KeystoreProtectedAdbKeyStore(dir, JvmAesGcmEnvelopeCipher(masterKey))
        val reloaded = store2.loadIdentity("viewer_primary")
        assertNotNull(reloaded)
        assertEquals(created.sha256FingerprintHex, reloaded!!.sha256FingerprintHex)
        assertArrayEquals(created.encodedAuthorizedKey(), reloaded.encodedAuthorizedKey())

        // Verify Android 524-byte RSA public key binary struct round-trips cleanly.
        val binaryPub = AndroidPubkeyCodec.encodeBinaryStruct(created.publicKey)
        assertEquals(AndroidPubkeyCodec.ANDROID_PUBKEY_STRUCT_BYTES, binaryPub.size)
        val decodedPub = AndroidPubkeyCodec.decodeBinaryStruct(binaryPub)
        assertEquals(created.publicKey.modulus, decodedPub.modulus)
        assertEquals(created.publicKey.publicExponent, decodedPub.publicExponent)

        // Cross-alias file swap must fail AEAD AAD authentication.
        store2.getOrCreateIdentity("viewer_secondary")
        val primaryFile = dir.resolve("viewer_primary.adbkey")
        val secondaryFile = dir.resolve("viewer_secondary.adbkey")
        Files.copy(secondaryFile, primaryFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        try {
            store2.loadIdentity("viewer_primary")
            fail("Expected KeyStoreSecurityException on swapped alias file")
        } catch (_: KeyStoreSecurityException) {
            // Expected.
        }
    }

    @Test
    fun `Spake25519Context derives matching keys and rejects bit corruptions`() {
        val aliceName = "adb pair client\u0000".toByteArray(Charsets.UTF_8)
        val bobName = "adb pair server\u0000".toByteArray(Charsets.UTF_8)
        val password = "482915-exported-tls-material".toByteArray(Charsets.UTF_8)
        val random = SecureRandom()

        repeat(10) {
            Spake25519Context(Spake2Role.ALICE, aliceName, bobName, random).use { alice ->
                Spake25519Context(Spake2Role.BOB, bobName, aliceName, random).use { bob ->
                    val aliceMsg = alice.generateMessage(password)
                    val bobMsg = bob.generateMessage(password)
                    val aliceKey = alice.processMessage(bobMsg)
                    val bobKey = bob.processMessage(aliceMsg)
                    assertNotNull(aliceKey)
                    assertNotNull(bobKey)
                    assertArrayEquals(aliceKey, bobKey)
                }
            }
        }

        // Wrong password must never match.
        Spake25519Context(Spake2Role.ALICE, aliceName, bobName, random).use { alice ->
            Spake25519Context(Spake2Role.BOB, bobName, aliceName, random).use { bob ->
                val aliceMsg = alice.generateMessage(password)
                val bobMsg = bob.generateMessage("999999-exported-tls-material".toByteArray())
                val aliceKey = alice.processMessage(bobMsg)!!
                val bobKey = bob.processMessage(aliceMsg)!!
                assertFalse(aliceKey.contentEquals(bobKey))
            }
        }

        // Corrupting every single bit (0..255) of Alice's 32-byte message must fail or mismatch.
        for (bit in 0 until 256) {
            Spake25519Context(Spake2Role.ALICE, aliceName, bobName, random).use { alice ->
                Spake25519Context(Spake2Role.BOB, bobName, aliceName, random).use { bob ->
                    val aliceMsg = alice.generateMessage(password)
                    val bobMsg = bob.generateMessage(password)
                    aliceMsg[bit / 8] = (aliceMsg[bit / 8].toInt() xor (1 shl (bit and 7))).toByte()
                    val aliceKey = alice.processMessage(bobMsg)
                    val bobKey = bob.processMessage(aliceMsg)
                    val matched =
                        aliceKey != null && bobKey != null && aliceKey.contentEquals(bobKey)
                    assertFalse("Bit $bit corruption unexpectedly produced matching keys", matched)
                }
            }
        }
    }

    @Test
    fun `Spake25519Context matches deterministic BoringSSL known-answer vectors`() {
        // Vector 1: ADB Wireless Debugging names + pairing code + 64-byte TLS exporter bytes.
        val aliceName1 = "adb pair client\u0000".toByteArray(Charsets.UTF_8)
        val bobName1 = "adb pair server\u0000".toByteArray(Charsets.UTF_8)
        val password1 = "123456".toByteArray(Charsets.UTF_8) + ByteArray(64) { it.toByte() }
        val aliceRand1 = FixedSecureRandom(ByteArray(64) { (it + 1).toByte() })
        val bobRand1 = FixedSecureRandom(ByteArray(64) { (it + 65).toByte() })

        Spake25519Context(Spake2Role.ALICE, aliceName1, bobName1, aliceRand1).use { alice ->
            Spake25519Context(Spake2Role.BOB, bobName1, aliceName1, bobRand1).use { bob ->
                val aliceMsg = alice.generateMessage(password1)
                val bobMsg = bob.generateMessage(password1)
                assertEquals(
                    "18021ab6f94baaad3f460edc2d2af18255f1f3f783346fe32c5d7c59ba508794",
                    aliceMsg.toHex()
                )
                assertEquals(
                    "8fde901cb926026cc019593e933bfc3b530263f7c633ec6ae813463ff2c2f3a6",
                    bobMsg.toHex()
                )
                val expectedKey =
                    "b4d612c372ffe68abdadc42cb3e8ec1982ebe2f54b45d3172077fa47a4efb67a" +
                        "3d7cb8b48ea8b2047a42b5feee00463cc7821540fda3a51b9fff0721478bcf85"
                assertEquals(expectedKey, alice.processMessage(bobMsg)!!.toHex())
                assertEquals(expectedKey, bob.processMessage(aliceMsg)!!.toHex())
            }
        }

        // Vector 2: exercises cofactor-clearing bit-1 addition (`w0 & 3 == 2`).
        val aliceName2 = "alice".toByteArray(Charsets.UTF_8)
        val bobName2 = "bob".toByteArray(Charsets.UTF_8)
        val password2 = "pair-3".toByteArray(Charsets.UTF_8)
        val aliceRand2 = FixedSecureRandom(ByteArray(64) { 0x11 })
        val bobRand2 = FixedSecureRandom(ByteArray(64) { 0x22 })

        Spake25519Context(Spake2Role.ALICE, aliceName2, bobName2, aliceRand2).use { alice ->
            Spake25519Context(Spake2Role.BOB, bobName2, aliceName2, bobRand2).use { bob ->
                val aliceMsg = alice.generateMessage(password2)
                val bobMsg = bob.generateMessage(password2)
                assertEquals(
                    "ef58390ba296dd8896f229891c1f877e95e1d7d02c1e20bf9db72120349f1c19",
                    aliceMsg.toHex()
                )
                assertEquals(
                    "226ae499b101fe0d144ac16ebed2d18e0123fa8a9132dee3cc2415e056736275",
                    bobMsg.toHex()
                )
                val expectedKey =
                    "0bb870321a95923601e3bc47cb9b5432cf7ea8ccfcf1ba5e561afe4752c82141" +
                        "27bb6eddc78c99bd6838df07b4fd582b3c6498c2d891251e19854c0f7d28feed"
                assertEquals(expectedKey, alice.processMessage(bobMsg)!!.toHex())
                assertEquals(expectedKey, bob.processMessage(aliceMsg)!!.toHex())
            }
        }
    }

    private class FixedSecureRandom(private val fixedBytes: ByteArray) : SecureRandom() {
        override fun nextBytes(bytes: ByteArray) {
            fixedBytes.copyInto(bytes, 0, 0, minOf(fixedBytes.size, bytes.size))
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
