package com.mastersoft.velocast.client

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import com.mastersoft.velocast.clientcore.R
import com.mastersoft.velocast.protocol.ConstantTime
import com.mastersoft.velocast.protocol.EnvelopeCipher
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import com.mastersoft.velocast.protocol.ProtocolV2
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.GeneralSecurityException
import java.security.KeyStore as JcaKeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Plain-language security warning metadata that must be presented and explicitly acknowledged
 * before saving an opt-in unlock PIN (`RQ-04`).
 */
object UnlockHelperSecurityWarning {
    const val REQUIRES_EXPLICIT_ACKNOWLEDGEMENT = true
    const val TITLE_KEY = "unlock_helper_warning_title"
    const val BODY_KEY = "unlock_helper_warning_body"
    const val CONFIRM_KEY = "unlock_helper_warning_confirm"
    const val DEFAULT_TITLE = "Storing a PIN reduces security"
    const val DEFAULT_BODY =
        "Anyone who can unlock this viewer phone may be able to unlock your old phone. " +
            "Turn on screen-lock verification for stronger protection."
    const val DEFAULT_CONFIRM = "Save PIN anyway"

    val titleResId: Int
        get() = R.string.unlock_helper_warning_title

    val bodyResId: Int
        get() = R.string.unlock_helper_warning_body

    val confirmResId: Int
        get() = R.string.unlock_helper_warning_confirm
}

/**
 * Keystore protection policy for an opt-in stored unlock PIN.
 */
sealed interface UnlockPinAuthPolicy {
    /** Encrypted with an app-accessible `AndroidKeyStore` AES-256-GCM key in `noBackupFilesDir`. */
    data object KeystoreOnly : UnlockPinAuthPolicy

    /**
     * Encrypted with an `AndroidKeyStore` AES-256-GCM key gated by biometric or device
     * credential authentication (`UserNotAuthenticatedException` if locked/expired).
     */
    data class RequireUserAuthentication(val validitySeconds: Int = DEFAULT_VALIDITY_SECONDS) :
        UnlockPinAuthPolicy {
        init {
            require(validitySeconds > 0) { "validitySeconds must be positive" }
        }

        companion object {
            const val DEFAULT_VALIDITY_SECONDS = 30
        }
    }
}

/**
 * Raised when decrypting or encrypting a credential-gated unlock PIN requires fresh biometric or
 * device-credential authentication.
 */
class PinAuthenticationRequiredException(message: String, cause: Throwable? = null) :
    GeneralSecurityException(message, cause)

/**
 * `AndroidKeyStore` 256-bit `AES/GCM/NoPadding` [EnvelopeCipher] requiring user authentication
 * (biometric strong or device credential) before cryptographic operations are allowed.
 */
class AuthGatedAndroidKeyStoreEnvelopeCipher(
    private val masterKeyAlias: String = DEFAULT_AUTH_MASTER_KEY_ALIAS,
    private val validitySeconds: Int =
        UnlockPinAuthPolicy.RequireUserAuthentication.DEFAULT_VALIDITY_SECONDS
) : EnvelopeCipher {
    private val keyLock = Any()

    init {
        require(validitySeconds > 0) { "validitySeconds must be positive" }
    }

    override fun encrypt(aad: ByteArray, plaintext: ByteArray): ByteArray {
        val secretKey = getOrCreateMasterKey()
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            if (aad.isNotEmpty()) {
                cipher.updateAAD(aad)
            }
            val sealed = cipher.doFinal(plaintext)
            val iv = requireValidIv(cipher.iv)
            val out = ByteArray(1 + iv.size + sealed.size)
            out[0] = iv.size.toByte()
            iv.copyInto(out, 1)
            sealed.copyInto(out, 1 + iv.size)
            out
        } catch (e: UserNotAuthenticatedException) {
            throw PinAuthenticationRequiredException(
                "Biometric or device credential authentication required",
                e
            )
        }
    }

    private fun requireValidIv(iv: ByteArray?): ByteArray {
        val valid = iv ?: throw KeyStoreSecurityException(
            "AndroidKeyStore cipher did not provide an IV"
        )
        if (valid.size != GCM_IV_BYTES) {
            throw KeyStoreSecurityException(
                "Unexpected AndroidKeyStore GCM IV size: ${valid.size}"
            )
        }
        return valid
    }

    override fun decrypt(aad: ByteArray, ciphertext: ByteArray): ByteArray {
        val iv = extractEnvelopeIv(ciphertext)
        val secretKey = loadExistingMasterKey()
            ?: throw KeyStoreSecurityException(
                "Missing AndroidKeyStore auth-gated key '$masterKeyAlias'"
            )
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            if (aad.isNotEmpty()) {
                cipher.updateAAD(aad)
            }
            cipher.doFinal(ciphertext, 1 + iv.size, ciphertext.size - (1 + iv.size))
        } catch (e: UserNotAuthenticatedException) {
            throw PinAuthenticationRequiredException(
                "Biometric or device credential authentication required",
                e
            )
        }
    }

    private fun extractEnvelopeIv(ciphertext: ByteArray): ByteArray {
        val valid = ciphertext.isNotEmpty() &&
            (ciphertext[0].toInt() and BYTE_MASK) == GCM_IV_BYTES &&
            ciphertext.size >= 1 + GCM_IV_BYTES + ProtocolV2.AEAD_TAG_SIZE
        if (!valid) {
            throw KeyStoreSecurityException("Malformed AndroidKeyStore IV or truncated ciphertext")
        }
        return ciphertext.copyOfRange(1, 1 + GCM_IV_BYTES)
    }

    private fun getOrCreateMasterKey(): SecretKey = synchronized(keyLock) {
        loadExistingMasterKey() ?: generateMasterKey()
    }

    private fun loadExistingMasterKey(): SecretKey? {
        val ks = JcaKeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
        val entry = ks.getEntry(masterKeyAlias, null) as? JcaKeyStore.SecretKeyEntry
        return entry?.secretKey
    }

    private fun generateMasterKey(): SecretKey {
        try {
            val generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE_PROVIDER
            )
            val builder = KeyGenParameterSpec.Builder(
                masterKeyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(AES_KEY_BITS)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setUserAuthenticationParameters(
                    validitySeconds,
                    KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
                )
            } else {
                @Suppress("DEPRECATION")
                builder.setUserAuthenticationValidityDurationSeconds(validitySeconds)
            }
            generator.init(builder.build())
            return generator.generateKey()
        } catch (e: GeneralSecurityException) {
            throw KeyStoreSecurityException(
                "Failed generating auth-gated AndroidKeyStore key '$masterKeyAlias'",
                e
            )
        }
    }

    override fun toString(): String =
        "AuthGatedAndroidKeyStoreEnvelopeCipher(alias=$masterKeyAlias)"

    companion object {
        const val DEFAULT_AUTH_MASTER_KEY_ALIAS =
            "com.mastersoft.velocast.viewer.unlock_pin_auth_key.v1"
        private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES_KEY_BITS = 256
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val BYTE_MASK = 0xFF
    }
}

/**
 * Per-device opt-in unlock PIN store backed by Keystore-sealed storage under `noBackupFilesDir`.
 */
interface UnlockPinStore {
    val securityWarning: UnlockHelperSecurityWarning
        get() = UnlockHelperSecurityWarning

    fun savePin(
        deviceId: String,
        pinDigits: CharArray,
        authPolicy: UnlockPinAuthPolicy = UnlockPinAuthPolicy.KeystoreOnly,
        securityWarningAcknowledged: Boolean
    )

    fun isEnabled(deviceId: String): Boolean

    fun setEnabled(deviceId: String, enabled: Boolean): Boolean

    fun getAuthPolicy(deviceId: String): UnlockPinAuthPolicy?

    fun hasPin(deviceId: String): Boolean

    fun loadPin(deviceId: String): CharArray?

    fun removePin(deviceId: String): Boolean

    fun clear()
}

/**
 * File-backed [UnlockPinStore] storing encrypted per-device metadata (`<alias>.vlcm`) and PIN
 * ciphertext (`<alias>.vlcp`) under `Context.noBackupFilesDir`.
 */
class FileUnlockPinStore(
    private val directory: Path,
    private val standardCipher: EnvelopeCipher,
    private val authGatedCipher: EnvelopeCipher
) : UnlockPinStore {
    constructor(
        context: Context,
        subDirectory: String = DEFAULT_SUBDIRECTORY,
        standardCipher: EnvelopeCipher = AndroidKeyStoreEnvelopeCipher(DEFAULT_PIN_KEY_ALIAS),
        authGatedCipher: EnvelopeCipher = AuthGatedAndroidKeyStoreEnvelopeCipher()
    ) : this(
        directory = context.applicationContext.noBackupFilesDir.toPath().resolve(subDirectory),
        standardCipher = standardCipher,
        authGatedCipher = authGatedCipher
    )

    private val lock = Any()
    private val codec = PinBlobCodec(standardCipher, authGatedCipher)

    override fun savePin(
        deviceId: String,
        pinDigits: CharArray,
        authPolicy: UnlockPinAuthPolicy,
        securityWarningAcknowledged: Boolean
    ) {
        UnlockPinRules.validateDeviceId(deviceId)
        UnlockPinRules.requireWarningAcknowledged(securityWarningAcknowledged)
        UnlockPinRules.validatePinDigits(pinDigits)

        val pinBytes = UnlockPinStorageIo.digitsToAsciiBytes(pinDigits)
        val meta = UnlockPinMeta(enabled = true, authPolicy = authPolicy)
        try {
            val pinBlob = codec.sealPinBlob(deviceId, authPolicy, pinBytes)
            val metaBlob = codec.sealMetaBlob(deviceId, meta)
            synchronized(lock) {
                val safeName = UnlockPinStorageIo.fileStem(deviceId)
                DeviceStoreEnvelopeIo.writeAtomically(
                    directory,
                    directory.resolve("$safeName$PIN_FILE_SUFFIX"),
                    pinBlob
                )
                DeviceStoreEnvelopeIo.writeAtomically(
                    directory,
                    directory.resolve("$safeName$META_FILE_SUFFIX"),
                    metaBlob
                )
            }
        } finally {
            pinBytes.fill(0)
        }
    }

    override fun isEnabled(deviceId: String): Boolean {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) {
            codec.readMeta(directory, deviceId)?.enabled == true &&
                codec.hasPin(directory, deviceId)
        }
    }

    override fun setEnabled(deviceId: String, enabled: Boolean): Boolean {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) {
            val existing = codec.readMeta(directory, deviceId)
            if (existing == null || !codec.hasPin(directory, deviceId)) {
                false
            } else {
                val updated = existing.copy(enabled = enabled)
                val metaBlob = codec.sealMetaBlob(deviceId, updated)
                val safeName = UnlockPinStorageIo.fileStem(deviceId)
                DeviceStoreEnvelopeIo.writeAtomically(
                    directory,
                    directory.resolve("$safeName$META_FILE_SUFFIX"),
                    metaBlob
                )
                true
            }
        }
    }

    override fun getAuthPolicy(deviceId: String): UnlockPinAuthPolicy? {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) { codec.readMeta(directory, deviceId)?.authPolicy }
    }

    override fun hasPin(deviceId: String): Boolean {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) {
            codec.hasPin(directory, deviceId) && codec.readMeta(directory, deviceId) != null
        }
    }

    override fun loadPin(deviceId: String): CharArray? {
        UnlockPinRules.validateDeviceId(deviceId)
        val (meta, rawPinFile) = synchronized(lock) {
            val loadedMeta = codec.readMeta(directory, deviceId)
            val target = directory.resolve(
                "${UnlockPinStorageIo.fileStem(deviceId)}$PIN_FILE_SUFFIX"
            )
            val raw = if (Files.isRegularFile(target)) Files.readAllBytes(target) else null
            loadedMeta to raw
        }
        val validMeta = if (meta != null && meta.enabled &&
            rawPinFile != null
        ) {
            meta
        } else {
            return null
        }
        val expectedAad = UnlockPinStorageIo.buildPinAad(deviceId, validMeta.authPolicy)
        if (rawPinFile.size <= expectedAad.size ||
            !ConstantTime.equals(expectedAad, rawPinFile.copyOfRange(0, expectedAad.size))
        ) {
            throw KeyStoreSecurityException("Tampered or mismatched unlock PIN header")
        }
        val cipherSlice = rawPinFile.copyOfRange(expectedAad.size, rawPinFile.size)
        val decrypted = codec.decryptPinSlice(validMeta.authPolicy, expectedAad, cipherSlice)
        return try {
            val chars = UnlockPinStorageIo.asciiBytesToDigits(decrypted)
            UnlockPinRules.validatePinDigits(chars)
            chars
        } finally {
            decrypted.fill(0)
        }
    }

    override fun removePin(deviceId: String): Boolean {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) {
            val safeName = UnlockPinStorageIo.fileStem(deviceId)
            val removedPin = Files.deleteIfExists(directory.resolve("$safeName$PIN_FILE_SUFFIX"))
            val removedMeta = Files.deleteIfExists(directory.resolve("$safeName$META_FILE_SUFFIX"))
            removedPin || removedMeta
        }
    }

    override fun clear() {
        synchronized(lock) {
            if (!Files.isDirectory(directory)) return
            Files.newDirectoryStream(directory).use { stream ->
                for (path in stream) {
                    val name = path.fileName.toString()
                    if (name.endsWith(PIN_FILE_SUFFIX) ||
                        name.endsWith(META_FILE_SUFFIX) ||
                        name.endsWith(TEMP_SUFFIX)
                    ) {
                        Files.deleteIfExists(path)
                    }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_SUBDIRECTORY = "velocast_unlock_pins"
        const val DEFAULT_PIN_KEY_ALIAS = "com.mastersoft.velocast.viewer.unlock_pin_key.v1"
        internal const val PIN_FILE_SUFFIX = ".vlcp"
        internal const val META_FILE_SUFFIX = ".vlcm"
        private const val TEMP_SUFFIX = ".tmp"
    }
}

private class PinBlobCodec(
    private val standardCipher: EnvelopeCipher,
    private val authGatedCipher: EnvelopeCipher
) {
    fun hasPin(directory: Path, deviceId: String): Boolean = Files.isRegularFile(
        directory.resolve(
            "${UnlockPinStorageIo.fileStem(deviceId)}${FileUnlockPinStore.PIN_FILE_SUFFIX}"
        )
    )

    fun sealPinBlob(
        deviceId: String,
        authPolicy: UnlockPinAuthPolicy,
        pinBytes: ByteArray
    ): ByteArray {
        val pinAad = UnlockPinStorageIo.buildPinAad(deviceId, authPolicy)
        val encryptedPin = try {
            cipherFor(authPolicy).encrypt(pinAad, pinBytes)
        } catch (e: PinAuthenticationRequiredException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw KeyStoreSecurityException("Failed encrypting unlock PIN", e)
        }
        return UnlockPinStorageIo.join(pinAad, encryptedPin)
    }

    fun sealMetaBlob(deviceId: String, meta: UnlockPinMeta): ByteArray {
        val metaBytes = UnlockPinStorageIo.encodeMeta(meta)
        val metaAad = UnlockPinStorageIo.buildMetaAad(deviceId)
        val encryptedMeta = try {
            standardCipher.encrypt(metaAad, metaBytes)
        } catch (e: GeneralSecurityException) {
            throw KeyStoreSecurityException("Failed encrypting unlock PIN metadata", e)
        } finally {
            metaBytes.fill(0)
        }
        return UnlockPinStorageIo.join(metaAad, encryptedMeta)
    }

    fun decryptPinSlice(
        authPolicy: UnlockPinAuthPolicy,
        expectedAad: ByteArray,
        cipherSlice: ByteArray
    ): ByteArray = try {
        cipherFor(authPolicy).decrypt(expectedAad, cipherSlice)
    } catch (e: PinAuthenticationRequiredException) {
        throw e
    } catch (e: GeneralSecurityException) {
        throw KeyStoreSecurityException("Failed authenticating unlock PIN", e)
    }

    fun readMeta(directory: Path, deviceId: String): UnlockPinMeta? {
        val stem = UnlockPinStorageIo.fileStem(deviceId)
        val target = directory.resolve("$stem${FileUnlockPinStore.META_FILE_SUFFIX}")
        if (!Files.isRegularFile(target)) return null
        val raw = Files.readAllBytes(target)
        val expectedAad = UnlockPinStorageIo.buildMetaAad(deviceId)
        if (raw.size <= expectedAad.size ||
            !ConstantTime.equals(expectedAad, raw.copyOfRange(0, expectedAad.size))
        ) {
            throw KeyStoreSecurityException("Tampered or mismatched unlock PIN metadata header")
        }
        val decrypted = try {
            standardCipher.decrypt(expectedAad, raw.copyOfRange(expectedAad.size, raw.size))
        } catch (e: GeneralSecurityException) {
            throw KeyStoreSecurityException("Failed authenticating unlock PIN metadata", e)
        }
        return try {
            UnlockPinStorageIo.decodeMeta(decrypted)
        } finally {
            decrypted.fill(0)
        }
    }

    private fun cipherFor(policy: UnlockPinAuthPolicy): EnvelopeCipher = when (policy) {
        UnlockPinAuthPolicy.KeystoreOnly -> standardCipher
        is UnlockPinAuthPolicy.RequireUserAuthentication -> authGatedCipher
    }
}

/**
 * In-memory [UnlockPinStore] for unit testing `UnlockSequencer` and `SessionEngine`.
 */
class InMemoryUnlockPinStore : UnlockPinStore {
    private data class Entry(
        val pin: CharArray,
        val enabled: Boolean,
        val authPolicy: UnlockPinAuthPolicy
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    @Volatile
    var simulatedAuthRequired: Boolean = false

    override fun savePin(
        deviceId: String,
        pinDigits: CharArray,
        authPolicy: UnlockPinAuthPolicy,
        securityWarningAcknowledged: Boolean
    ) {
        UnlockPinRules.validateDeviceId(deviceId)
        UnlockPinRules.requireWarningAcknowledged(securityWarningAcknowledged)
        UnlockPinRules.validatePinDigits(pinDigits)
        synchronized(lock) {
            val old = entries.put(
                deviceId,
                Entry(pinDigits.copyOf(), enabled = true, authPolicy = authPolicy)
            )
            old?.pin?.fill('\u0000')
        }
    }

    override fun isEnabled(deviceId: String): Boolean {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) { entries[deviceId]?.enabled == true }
    }

    override fun setEnabled(deviceId: String, enabled: Boolean): Boolean {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) {
            val current = entries[deviceId]
            if (current == null) {
                false
            } else {
                entries[deviceId] = current.copy(enabled = enabled)
                true
            }
        }
    }

    override fun getAuthPolicy(deviceId: String): UnlockPinAuthPolicy? {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) { entries[deviceId]?.authPolicy }
    }

    override fun hasPin(deviceId: String): Boolean {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) { entries.containsKey(deviceId) }
    }

    override fun loadPin(deviceId: String): CharArray? {
        UnlockPinRules.validateDeviceId(deviceId)
        val entry = synchronized(lock) { entries[deviceId] }
        val result: CharArray?
        if (entry == null || !entry.enabled) {
            result = null
        } else if (entry.authPolicy is UnlockPinAuthPolicy.RequireUserAuthentication &&
            simulatedAuthRequired
        ) {
            throw PinAuthenticationRequiredException("Simulated credential authentication required")
        } else {
            result = entry.pin.copyOf()
        }
        return result
    }

    override fun removePin(deviceId: String): Boolean {
        UnlockPinRules.validateDeviceId(deviceId)
        return synchronized(lock) {
            val old = entries.remove(deviceId)
            old?.pin?.fill('\u0000')
            old != null
        }
    }

    override fun clear() {
        synchronized(lock) {
            for (entry in entries.values) entry.pin.fill('\u0000')
            entries.clear()
        }
    }
}

private data class UnlockPinMeta(val enabled: Boolean, val authPolicy: UnlockPinAuthPolicy)

internal object UnlockPinRules {
    const val MIN_PIN_LENGTH = 4
    const val MAX_PIN_LENGTH = 16

    fun validateDeviceId(deviceId: String) {
        require(deviceId.isNotBlank()) { "deviceId must not be blank" }
    }

    fun requireWarningAcknowledged(acknowledged: Boolean) {
        require(acknowledged) {
            "Explicit security warning acknowledgement is required before storing an unlock PIN"
        }
    }

    fun validatePinDigits(pinDigits: CharArray) {
        require(pinDigits.size in MIN_PIN_LENGTH..MAX_PIN_LENGTH) {
            "Unlock PIN length must be $MIN_PIN_LENGTH..$MAX_PIN_LENGTH digits"
        }
        for (ch in pinDigits) {
            require(ch in '0'..'9') { "Unlock PIN must contain digits 0..9 only" }
        }
    }
}

private object UnlockPinStorageIo {
    private const val FILE_VERSION = 1
    private const val MODE_KEYSTORE_ONLY = 0
    private const val MODE_REQUIRE_USER_AUTH = 1
    private const val BYTE_SHIFT_8 = 8
    private const val BYTE_SHIFT_16 = 16
    private const val BYTE_SHIFT_24 = 24
    private const val BYTE_MASK = 0xFF
    private const val AAD_INT_BYTES = 4
    private const val PIN_AAD_FIXED_SIZE = 4 + 1 + 1 + AAD_INT_BYTES + 2
    private const val META_AAD_FIXED_SIZE = 4 + 1 + 2
    private val PIN_MAGIC =
        byteArrayOf('V'.code.toByte(), 'L'.code.toByte(), 'C'.code.toByte(), 'P'.code.toByte())
    private val META_MAGIC =
        byteArrayOf('V'.code.toByte(), 'L'.code.toByte(), 'C'.code.toByte(), 'M'.code.toByte())

    fun fileStem(deviceId: String): String = DeviceStoreEnvelopeIo.buildSecretAlias(deviceId)

    fun digitsToAsciiBytes(digits: CharArray): ByteArray = ByteArray(digits.size) { index ->
        digits[index].code.toByte()
    }

    fun asciiBytesToDigits(bytes: ByteArray): CharArray = CharArray(bytes.size) { index ->
        (bytes[index].toInt() and BYTE_MASK).toChar()
    }

    fun buildPinAad(deviceId: String, authPolicy: UnlockPinAuthPolicy): ByteArray {
        val idBytes = deviceId.toByteArray(Charsets.UTF_8)
        val out = ByteArray(PIN_AAD_FIXED_SIZE + idBytes.size)
        PIN_MAGIC.copyInto(out, 0)
        var pos = PIN_MAGIC.size
        out[pos++] = FILE_VERSION.toByte()
        val (mode, validity) = when (authPolicy) {
            UnlockPinAuthPolicy.KeystoreOnly -> MODE_KEYSTORE_ONLY to 0

            is UnlockPinAuthPolicy.RequireUserAuthentication ->
                MODE_REQUIRE_USER_AUTH to authPolicy.validitySeconds
        }
        out[pos++] = mode.toByte()
        putIntBe(out, pos, validity)
        pos += AAD_INT_BYTES
        out[pos++] = ((idBytes.size ushr BYTE_SHIFT_8) and BYTE_MASK).toByte()
        out[pos++] = (idBytes.size and BYTE_MASK).toByte()
        idBytes.copyInto(out, pos)
        return out
    }

    fun buildMetaAad(deviceId: String): ByteArray {
        val idBytes = deviceId.toByteArray(Charsets.UTF_8)
        val out = ByteArray(META_AAD_FIXED_SIZE + idBytes.size)
        META_MAGIC.copyInto(out, 0)
        var pos = META_MAGIC.size
        out[pos++] = FILE_VERSION.toByte()
        out[pos++] = ((idBytes.size ushr BYTE_SHIFT_8) and BYTE_MASK).toByte()
        out[pos++] = (idBytes.size and BYTE_MASK).toByte()
        idBytes.copyInto(out, pos)
        return out
    }

    fun encodeMeta(meta: UnlockPinMeta): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeBoolean(meta.enabled)
            when (val policy = meta.authPolicy) {
                UnlockPinAuthPolicy.KeystoreOnly -> {
                    out.writeByte(MODE_KEYSTORE_ONLY)
                    out.writeInt(0)
                }

                is UnlockPinAuthPolicy.RequireUserAuthentication -> {
                    out.writeByte(MODE_REQUIRE_USER_AUTH)
                    out.writeInt(policy.validitySeconds)
                }
            }
        }
        return baos.toByteArray()
    }

    fun decodeMeta(bytes: ByteArray): UnlockPinMeta = try {
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val enabled = input.readBoolean()
            val mode = input.readUnsignedByte()
            val validity = input.readInt()
            val policy = when (mode) {
                MODE_KEYSTORE_ONLY -> UnlockPinAuthPolicy.KeystoreOnly
                MODE_REQUIRE_USER_AUTH -> UnlockPinAuthPolicy.RequireUserAuthentication(validity)
                else -> throw KeyStoreSecurityException("Unknown unlock PIN auth mode: $mode")
            }
            UnlockPinMeta(enabled = enabled, authPolicy = policy)
        }
    } catch (e: EOFException) {
        throw KeyStoreSecurityException("Truncated unlock PIN metadata", e)
    } catch (e: IOException) {
        throw KeyStoreSecurityException("Malformed unlock PIN metadata", e)
    } catch (e: IllegalArgumentException) {
        throw KeyStoreSecurityException("Invalid unlock PIN metadata", e)
    }

    fun join(aad: ByteArray, ciphertext: ByteArray): ByteArray {
        val out = ByteArray(aad.size + ciphertext.size)
        aad.copyInto(out, 0)
        ciphertext.copyInto(out, aad.size)
        return out
    }

    private fun putIntBe(dest: ByteArray, offset: Int, value: Int) {
        var pos = offset
        dest[pos++] = ((value ushr BYTE_SHIFT_24) and BYTE_MASK).toByte()
        dest[pos++] = ((value ushr BYTE_SHIFT_16) and BYTE_MASK).toByte()
        dest[pos++] = ((value ushr BYTE_SHIFT_8) and BYTE_MASK).toByte()
        dest[pos] = (value and BYTE_MASK).toByte()
    }
}
