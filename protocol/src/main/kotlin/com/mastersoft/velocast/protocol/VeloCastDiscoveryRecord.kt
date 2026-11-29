package com.mastersoft.velocast.protocol

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * DNS-SD TXT record advertised under [_velocast._tcp] (`SERVICE_TYPE`) by a Host-started server
 * (`S09`) and consumed by the viewer to discover live endpoints without ADB.
 */
data class VeloCastDiscoveryRecord(
    val deviceId: String,
    val protocolVersion: Int = ProtocolV2.VERSION,
    val launchMethod: String? = null
) {
    init {
        require(isValidDeviceId(deviceId)) {
            "deviceId must be 1..$MAX_DEVICE_ID_LENGTH safe printable ASCII characters"
        }
        require(protocolVersion > 0) {
            "protocolVersion must be positive, got $protocolVersion"
        }
        if (launchMethod != null) {
            require(isValidLaunchMethod(launchMethod)) {
                "launchMethod must be 1..$MAX_LAUNCH_METHOD_LENGTH lowercase [a-z0-9_-] characters"
            }
        }
    }

    /** Returns true when this advertised server speaks a compatible protocol version. */
    fun isProtocolCompatible(supportedVersion: Int = ProtocolV2.VERSION): Boolean =
        protocolVersion == supportedVersion

    /** Encodes TXT key/value attributes as UTF-8 byte arrays suitable for RFC 6763 records. */
    fun toTxtAttributes(): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>(ATTRIBUTE_CAPACITY)
        result[TXT_KEY_DEVICE_ID] = encodeEntryValue(
            TXT_KEY_DEVICE_ID,
            deviceId.toByteArray(StandardCharsets.UTF_8)
        )
        result[TXT_KEY_PROTOCOL_VERSION] = encodeEntryValue(
            TXT_KEY_PROTOCOL_VERSION,
            protocolVersion.toString().toByteArray(StandardCharsets.UTF_8)
        )
        if (launchMethod != null) {
            result[TXT_KEY_LAUNCH_METHOD] = encodeEntryValue(
                TXT_KEY_LAUNCH_METHOD,
                launchMethod.toByteArray(StandardCharsets.UTF_8)
            )
        }
        return result
    }

    /** Encodes TXT key/value attributes as strings for Android `NsdServiceInfo.setAttribute`. */
    fun toTxtStringMap(): Map<String, String> {
        val result = LinkedHashMap<String, String>(ATTRIBUTE_CAPACITY)
        for ((key, value) in toTxtAttributes()) {
            result[key] = String(value, StandardCharsets.UTF_8)
        }
        return result
    }

    /**
     * Encodes the TXT record into deterministic RFC 6763 wire bytes: sorted keys, each serialized
     * as `<u8 length><key>=<value>`.
     */
    fun encodeTxtWire(): ByteArray {
        val attrs = toTxtAttributes()
        val out = ByteArrayOutputStream()
        for (key in attrs.keys.sorted()) {
            val valueBytes = checkNotNull(attrs[key])
            val entryBytes = "$key=".toByteArray(StandardCharsets.UTF_8) + valueBytes
            require(entryBytes.size <= MAX_TXT_ENTRY_BYTES) {
                "TXT entry '$key' exceeds $MAX_TXT_ENTRY_BYTES bytes"
            }
            out.write(entryBytes.size)
            out.write(entryBytes)
        }
        return out.toByteArray()
    }

    /** Returns a bounded DNS-SD instance label (`<= 63` UTF-8 bytes) for `NsdServiceInfo`. */
    fun suggestedServiceName(): String =
        "$SERVICE_NAME_PREFIX${deviceId.take(INSTANCE_ID_PREFIX_LEN)}"

    private fun encodeEntryValue(key: String, valueBytes: ByteArray): ByteArray {
        val totalBytes = key.length + 1 + valueBytes.size
        require(totalBytes <= MAX_TXT_ENTRY_BYTES) {
            "TXT entry '$key' exceeds $MAX_TXT_ENTRY_BYTES bytes ($totalBytes)"
        }
        return valueBytes
    }

    companion object {
        const val SERVICE_TYPE = "_velocast._tcp"
        const val TXT_KEY_DEVICE_ID = "id"
        const val TXT_KEY_PROTOCOL_VERSION = "pv"
        const val TXT_KEY_LAUNCH_METHOD = "m"
        const val MAX_DEVICE_ID_LENGTH = 64
        const val MAX_LAUNCH_METHOD_LENGTH = 24
        const val MAX_TXT_ENTRY_BYTES = 255
        private const val ATTRIBUTE_CAPACITY = 4
        private const val SERVICE_NAME_PREFIX = "VeloCast-"
        private const val INSTANCE_ID_PREFIX_LEN = 12
        private const val BYTE_MASK = 0xFF
        private val DEVICE_ID_REGEX = Regex("^[A-Za-z0-9._:-]{1,$MAX_DEVICE_ID_LENGTH}$")
        private val LAUNCH_METHOD_REGEX = Regex("^[a-z0-9_-]{1,$MAX_LAUNCH_METHOD_LENGTH}$")

        fun isValidDeviceId(value: String): Boolean = DEVICE_ID_REGEX.matches(value)

        fun isValidLaunchMethod(value: String): Boolean = LAUNCH_METHOD_REGEX.matches(value)

        /** Normalizes a DNS-SD service type string by trimming a trailing dot and lowercasing. */
        fun normalizeServiceType(raw: String): String =
            raw.trim().trimEnd('.').lowercase(Locale.ROOT)

        /** Returns true when [raw] refers to [_velocast._tcp] (with or without trailing dot). */
        fun isVeloCastServiceType(raw: String?): Boolean =
            raw != null && normalizeServiceType(raw) == SERVICE_TYPE

        /**
         * Decodes [VeloCastDiscoveryRecord] from an attribute map (e.g. `NsdServiceInfo.attributes`).
         * Performs case-insensitive key matching, ignores unknown keys for forward compatibility,
         * and returns `null` if required fields are missing or invalid.
         */
        fun fromTxtAttributes(attributes: Map<String, ByteArray?>): VeloCastDiscoveryRecord? {
            val normalized = normalizeAttributes(attributes)
            val deviceId = normalized[TXT_KEY_DEVICE_ID]?.let(::decodeUtf8OrNull)
            val protocolVersion = normalized[TXT_KEY_PROTOCOL_VERSION]
                ?.let(::decodeUtf8OrNull)
                ?.trim()
                ?.toIntOrNull()
            val hasLaunchMethodKey = normalized.containsKey(TXT_KEY_LAUNCH_METHOD)
            val launchMethod = normalized[TXT_KEY_LAUNCH_METHOD]
                ?.let(::decodeUtf8OrNull)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            val validRequired = deviceId != null &&
                isValidDeviceId(deviceId) &&
                protocolVersion != null &&
                protocolVersion > 0
            val validOptional = !hasLaunchMethodKey ||
                (launchMethod != null && isValidLaunchMethod(launchMethod))

            return if (validRequired && validOptional) {
                VeloCastDiscoveryRecord(
                    deviceId = checkNotNull(deviceId),
                    protocolVersion = checkNotNull(protocolVersion),
                    launchMethod = launchMethod
                )
            } else {
                null
            }
        }

        /**
         * Decodes RFC 6763 length-prefixed TXT wire bytes into a [VeloCastDiscoveryRecord],
         * returning `null` on truncated or malformed records without throwing.
         */
        fun decodeTxtWire(bytes: ByteArray): VeloCastDiscoveryRecord? {
            val parsed = parseTxtWireEntries(bytes)
            return parsed?.let(::fromTxtAttributes)
        }

        private fun normalizeAttributes(
            attributes: Map<String, ByteArray?>
        ): Map<String, ByteArray> {
            val normalized = LinkedHashMap<String, ByteArray>(attributes.size)
            for ((rawKey, rawValue) in attributes) {
                val key = rawKey.trim().lowercase(Locale.ROOT)
                if (key.isNotEmpty() && rawValue != null && !normalized.containsKey(key)) {
                    normalized[key] = rawValue
                }
            }
            return normalized
        }

        private fun parseTxtWireEntries(bytes: ByteArray): Map<String, ByteArray>? {
            if (bytes.isEmpty()) return null
            val attributes = LinkedHashMap<String, ByteArray>()
            var offset = 0
            var valid = true
            while (offset < bytes.size && valid) {
                val entryLen = bytes[offset].toInt() and BYTE_MASK
                offset += 1
                if (entryLen == 0) continue
                if (offset + entryLen > bytes.size) {
                    valid = false
                } else {
                    val entry = String(bytes, offset, entryLen, StandardCharsets.UTF_8)
                    offset += entryLen
                    val eqIndex = entry.indexOf('=')
                    if (eqIndex <= 0) {
                        valid = false
                    } else {
                        attributes.putIfAbsent(
                            entry.substring(0, eqIndex),
                            entry.substring(eqIndex + 1).toByteArray(StandardCharsets.UTF_8)
                        )
                    }
                }
            }
            return if (valid) attributes else null
        }

        private fun decodeUtf8OrNull(bytes: ByteArray): String? =
            if (bytes.isEmpty() || bytes.size > MAX_TXT_ENTRY_BYTES) {
                null
            } else {
                String(bytes, StandardCharsets.UTF_8)
            }
    }
}
