package com.mastersoft.velocast.integration

import com.mastersoft.velocast.protocol.ProtocolV2
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

/** Fault-injection settings applied live by [FaultInjectingTcpProxy]. */
data class ProxyFaultConfig(
    val baseDelayMs: Long = 0L,
    val jitterMs: Long = 0L,
    val bandwidthCapBytesPerSec: Long = 0L,
    val stallServerToClientUntilMs: Long = 0L,
    val linkDown: Boolean = false
)

/** Stream forwarding strategy for one direction of a proxied TCP connection. */
interface ProxyStreamForwarder {
    fun forward(
        source: InputStream,
        dest: OutputStream,
        configRef: AtomicReference<ProxyFaultConfig>,
        isServerToClient: Boolean,
        onBytes: (Int) -> Unit,
        onClosePair: () -> Unit
    )
}

/**
 * Default chunked stream forwarder supporting configurable delay, jitter, token-bucket bandwidth
 * throttling, one-way stall, and immediate link-down disconnection.
 */
class FaultyStreamForwarder(seed: Long = DEFAULT_SEED) : ProxyStreamForwarder {
    private val random = Random(seed)

    override fun forward(
        source: InputStream,
        dest: OutputStream,
        configRef: AtomicReference<ProxyFaultConfig>,
        isServerToClient: Boolean,
        onBytes: (Int) -> Unit,
        onClosePair: () -> Unit
    ) {
        val buffer = ByteArray(CHUNK_SIZE)
        var bucketTokens = 0.0
        var lastRefillNs = System.nanoTime()

        var keepForwarding = true
        while (keepForwarding) {
            val read = source.read(buffer)
            val cfg = configRef.get()
            if (read <= 0 || cfg.linkDown) {
                if (cfg.linkDown) onClosePair()
                keepForwarding = false
            } else {
                if (isServerToClient) {
                    awaitStallIfActive(cfg, configRef, onClosePair)
                }
                if (configRef.get().linkDown) {
                    keepForwarding = false
                } else {
                    applyLatencyAndJitter(configRef.get())
                    val updated = throttleBandwidth(
                        bytesCount = read,
                        capBytesPerSec = configRef.get().bandwidthCapBytesPerSec,
                        currentTokens = bucketTokens,
                        lastRefillNs = lastRefillNs
                    )
                    bucketTokens = updated.first
                    lastRefillNs = updated.second
                    dest.write(buffer, 0, read)
                    dest.flush()
                    onBytes(read)
                }
            }
        }
    }

    private fun awaitStallIfActive(
        initialCfg: ProxyFaultConfig,
        configRef: AtomicReference<ProxyFaultConfig>,
        onClosePair: () -> Unit
    ) {
        var cfg = initialCfg
        while (!cfg.linkDown && cfg.stallServerToClientUntilMs > System.currentTimeMillis()) {
            val remaining = cfg.stallServerToClientUntilMs - System.currentTimeMillis()
            if (remaining > 0L) {
                Thread.sleep(remaining.coerceAtMost(STALL_POLL_MS))
            }
            cfg = configRef.get()
        }
        if (cfg.linkDown) {
            onClosePair()
        }
    }

    private fun applyLatencyAndJitter(cfg: ProxyFaultConfig) {
        val jitter = if (cfg.jitterMs > 0L) random.nextLong(0L, cfg.jitterMs + 1L) else 0L
        val delay = cfg.baseDelayMs + jitter
        if (delay > 0L) {
            Thread.sleep(delay)
        }
    }

    private fun throttleBandwidth(
        bytesCount: Int,
        capBytesPerSec: Long,
        currentTokens: Double,
        lastRefillNs: Long
    ): Pair<Double, Long> {
        if (capBytesPerSec <= 0L) return currentTokens to System.nanoTime()
        val nowNs = System.nanoTime()
        val elapsedSec = ((nowNs - lastRefillNs).coerceAtLeast(0L)) / NANOS_PER_SEC
        var tokens = (currentTokens + elapsedSec * capBytesPerSec)
            .coerceAtMost(capBytesPerSec.toDouble())
        var resultPair: Pair<Double, Long>? = null
        while (resultPair == null) {
            if (tokens >= bytesCount) {
                resultPair = (tokens - bytesCount) to System.nanoTime()
            } else {
                val sleepMs = (((bytesCount - tokens) / capBytesPerSec) * MILLIS_PER_SEC)
                    .toLong()
                    .coerceAtLeast(1L)
                Thread.sleep(sleepMs)
                val afterNs = System.nanoTime()
                val addedSec = ((afterNs - nowNs).coerceAtLeast(0L)) / NANOS_PER_SEC
                tokens = (tokens + addedSec * capBytesPerSec)
                    .coerceAtMost(capBytesPerSec.toDouble())
            }
        }
        return resultPair
    }

    private companion object {
        const val CHUNK_SIZE = 8192
        const val STALL_POLL_MS = 10L
        const val DEFAULT_SEED = 20_261_207L
        const val NANOS_PER_SEC = 1_000_000_000.0
        const val MILLIS_PER_SEC = 1_000.0
    }
}

/**
 * Protocol-aware AEAD record interceptor used by integration and security tests to:
 * - Optionally rewrite `SERVER_HELLO.version` during the handshake.
 * - Capture raw encrypted `Phase.SESSION` records (`16B header + ciphertext + 16B tag`).
 * - Replay a captured record or swap two consecutive encrypted records on the wire.
 */
class AeadRecordFaultForwarder(private val mutateServerHelloVersionTo: Int? = null) :
    ProxyStreamForwarder {
    val capturedRecords = CopyOnWriteArrayList<ByteArray>()

    @Volatile
    private var replayNext = false

    @Volatile
    private var reorderNextPair = false

    private val replayDone = AtomicBoolean(false)
    private val reorderDone = AtomicBoolean(false)

    fun triggerReplayCapturedRecord() {
        replayDone.set(false)
        replayNext = true
    }

    fun triggerReorderNextPair() {
        reorderDone.set(false)
        reorderNextPair = true
    }

    override fun forward(
        source: InputStream,
        dest: OutputStream,
        configRef: AtomicReference<ProxyFaultConfig>,
        isServerToClient: Boolean,
        onBytes: (Int) -> Unit,
        onClosePair: () -> Unit
    ) {
        val handshakeCount = 2
        for (index in 0 until handshakeCount) {
            val msg = readHandshakeMessage(source, isServerToClient) ?: return
            if (isServerToClient && index == 0 && mutateServerHelloVersionTo != null) {
                rewriteServerHelloVersion(msg, mutateServerHelloVersionTo)
            }
            dest.write(msg)
            dest.flush()
            onBytes(msg.size)
        }
        forwardSessionRecords(source, dest, onBytes)
    }

    private fun forwardSessionRecords(
        source: InputStream,
        dest: OutputStream,
        onBytes: (Int) -> Unit
    ) {
        var record = readAeadRecord(source)
        while (record != null) {
            capturedRecords.add(record)
            record = writeAndMaybeAdvance(source, dest, record, onBytes)
        }
    }

    private fun writeAndMaybeAdvance(
        source: InputStream,
        dest: OutputStream,
        record: ByteArray,
        onBytes: (Int) -> Unit
    ): ByteArray? {
        if (reorderNextPair && !reorderDone.get()) {
            val second = readAeadRecord(source)
            if (second != null) {
                capturedRecords.add(second)
                reorderNextPair = false
                reorderDone.set(true)
                dest.write(second)
                dest.write(record)
                dest.flush()
                onBytes(second.size + record.size)
                return readAeadRecord(source)
            }
        }
        dest.write(record)
        if (replayNext && !replayDone.get() && capturedRecords.isNotEmpty()) {
            val toReplay = capturedRecords.first()
            replayNext = false
            replayDone.set(true)
            dest.write(toReplay)
            onBytes(record.size + toReplay.size)
        } else {
            onBytes(record.size)
        }
        dest.flush()
        return readAeadRecord(source)
    }

    private fun readHandshakeMessage(source: InputStream, isServerToClient: Boolean): ByteArray? {
        val headerSize = if (isServerToClient) {
            ProtocolV2.FRAME_HEADER_SIZE
        } else {
            ProtocolV2.CONTROL_PACKET_SIZE
        }
        val header = readExactOrNull(source, headerSize)
        var result: ByteArray? = null
        if (header != null) {
            val payloadLenOffset = if (isServerToClient) FRAME_LEN_OFFSET else CONTROL_LEN_OFFSET
            val payloadLen = readBigEndianInt(header, payloadLenOffset)
            if (payloadLen < 0 || payloadLen > ProtocolV2.MAX_CONTROL_PAYLOAD) {
                throw IOException("Unexpected handshake payload length $payloadLen")
            }
            val payload = if (payloadLen > 0) readExactOrNull(source, payloadLen) else ByteArray(0)
            if (payload != null) {
                result = header + payload
            }
        }
        return result
    }

    private fun readAeadRecord(source: InputStream): ByteArray? {
        val header = readExactOrNull(source, ProtocolV2.AEAD_HEADER_SIZE)
        var result: ByteArray? = null
        if (header != null) {
            val plainLen = readBigEndianInt(header, AEAD_LEN_OFFSET)
            if (plainLen < 0 || plainLen > ProtocolV2.MAX_PAYLOAD) {
                throw IOException("Invalid AEAD record length $plainLen")
            }
            val bodyLen = plainLen + ProtocolV2.AEAD_TAG_SIZE
            val body = readExactOrNull(source, bodyLen)
            if (body != null) {
                result = header + body
            }
        }
        return result
    }

    private fun rewriteServerHelloVersion(frame: ByteArray, version: Int) {
        val versionOffset = ProtocolV2.FRAME_HEADER_SIZE
        if (frame.size >= versionOffset + 2) {
            frame[versionOffset] = ((version ushr 8) and BYTE_MASK).toByte()
            frame[versionOffset + 1] = (version and BYTE_MASK).toByte()
        }
    }

    private fun readExactOrNull(input: InputStream, len: Int): ByteArray? {
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n < 0) {
                return if (off == 0) null else throw IOException("Truncated stream")
            }
            off += n
        }
        return buf
    }

    private fun readBigEndianInt(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and BYTE_MASK) shl SHIFT_24) or
            ((buf[offset + 1].toInt() and BYTE_MASK) shl SHIFT_16) or
            ((buf[offset + 2].toInt() and BYTE_MASK) shl SHIFT_8) or
            (buf[offset + 3].toInt() and BYTE_MASK)

    private companion object {
        const val FRAME_LEN_OFFSET = 4
        const val CONTROL_LEN_OFFSET = 4
        const val AEAD_LEN_OFFSET = 12
        const val BYTE_MASK = 0xFF
        const val SHIFT_24 = 24
        const val SHIFT_16 = 16
        const val SHIFT_8 = 8
    }
}
