package com.mastersoft.velocast.launcher.adb

import com.mastersoft.velocast.protocol.SecretRedactor
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Metadata for a file or directory returned by ADB `sync:` (`STAT` or `LIST`).
 */
data class AdbSyncEntry(
    val name: String,
    val remotePath: String,
    val mode: Int,
    val sizeBytes: Long,
    val modifiedEpochSeconds: Long
) {
    val isDirectory: Boolean get() = (mode and S_IFMT) == S_IFDIR
    val isRegularFile: Boolean get() = (mode and S_IFMT) == S_IFREG
    val isSymlink: Boolean get() = (mode and S_IFMT) == S_IFLNK

    companion object {
        const val S_IFMT = 0xF000
        const val S_IFDIR = 0x4000
        const val S_IFREG = 0x8000
        const val S_IFLNK = 0xA000
    }
}

/**
 * Outcome of SHA-256 verification on a pulled file.
 */
enum class AdbSyncVerificationStatus {
    VERIFIED,
    SKIPPED,
    UNAVAILABLE
}

/**
 * Summary returned after completing or resuming an ADB `sync:` file pull.
 */
data class AdbSyncPullResult(
    val remotePath: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val resumedFromByte: Long,
    val localSha256Hex: String,
    val remoteSha256Hex: String?,
    val verificationStatus: AdbSyncVerificationStatus
)

/**
 * Destination sink supporting atomic partial-file resume on reconnect.
 */
interface AdbSyncOutputSink {
    /** Bytes already persisted in the partial target before this pull (`0` for a fresh pull). */
    val existingBytes: Long

    /**
     * Opens an [OutputStream] ready to write starting at [offset] (`0` must truncate/replace any
     * stale partial bytes; `offset > 0` must append starting at [offset]).
     */
    fun openOutputStream(offset: Long): OutputStream

    /**
     * Opens an [InputStream] over the existing `[0, existingBytes)` prefix so full-file SHA-256
     * verification can still run after resuming across reconnects. Returns `null` if unavailable.
     */
    fun openExistingPrefixStream(): InputStream? = null
}

/**
 * Real directory size and item count returned by [AdbSyncClient.measureDirectory] (`S18A`).
 */
data class AdbDirectoryUsage(val sizeBytes: Long, val itemCount: Int?)

/**
 * ADB `sync:` (`LIST`, `STAT`, `RECV`) client facet exposed via [AdbClient.sync] (`S18A`).
 */
interface AdbSyncClient {
    suspend fun stat(remotePath: String): AdbSyncEntry?

    suspend fun list(remoteDirPath: String): List<AdbSyncEntry>

    suspend fun listRecursive(
        rootDirs: List<String>,
        maxDepth: Int = DEFAULT_MAX_DEPTH,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
        skipHiddenDirs: Boolean = true
    ): List<AdbSyncEntry>

    suspend fun pull(
        remotePath: String,
        sink: AdbSyncOutputSink,
        expectedSizeBytes: Long? = null,
        expectedModifiedEpochSeconds: Long? = null,
        verifySha256: Boolean = true,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): AdbSyncPullResult

    suspend fun pull(
        remotePath: String,
        output: OutputStream,
        resumeFromByte: Long = 0L,
        expectedSizeBytes: Long? = null,
        expectedModifiedEpochSeconds: Long? = null,
        verifySha256: Boolean = true,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): AdbSyncPullResult = pull(
        remotePath = remotePath,
        sink = SingleStreamSyncOutputSink(output, resumeFromByte),
        expectedSizeBytes = expectedSizeBytes,
        expectedModifiedEpochSeconds = expectedModifiedEpochSeconds,
        verifySha256 = verifySha256,
        onProgress = onProgress
    )

    suspend fun pullBytes(remotePath: String, maxBytes: Int): ByteArray

    suspend fun sha256(remotePath: String): String?

    suspend fun measureDirectory(remoteDirPath: String): AdbDirectoryUsage

    companion object {
        const val DEFAULT_MAX_DEPTH = 4
        const val DEFAULT_MAX_ENTRIES = 5_000
    }
}

private class SingleStreamSyncOutputSink(
    private val output: OutputStream,
    override val existingBytes: Long
) : AdbSyncOutputSink {
    override fun openOutputStream(offset: Long): OutputStream = output
}

internal class StreamBackedAdbSyncClient(
    private val client: AdbClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : AdbSyncClient {
    override suspend fun stat(remotePath: String): AdbSyncEntry? = withContext(ioDispatcher) {
        val features = client.connectedDevice?.features.orEmpty()
        AdbSyncOperations.stat(
            openSyncStream = { client.openStream(SYNC_SERVICE) },
            remotePath = remotePath,
            features = features
        )
    }

    override suspend fun list(remoteDirPath: String): List<AdbSyncEntry> =
        withContext(ioDispatcher) {
            AdbSyncOperations.list(
                openSyncStream = { client.openStream(SYNC_SERVICE) },
                remoteDirPath = remoteDirPath
            )
        }

    override suspend fun listRecursive(
        rootDirs: List<String>,
        maxDepth: Int,
        maxEntries: Int,
        skipHiddenDirs: Boolean
    ): List<AdbSyncEntry> = withContext(ioDispatcher) {
        AdbSyncOperations.listRecursive(
            openSyncStream = { client.openStream(SYNC_SERVICE) },
            rootDirs = rootDirs,
            maxDepth = maxDepth,
            maxEntries = maxEntries,
            skipHiddenDirs = skipHiddenDirs
        )
    }

    override suspend fun pull(
        remotePath: String,
        sink: AdbSyncOutputSink,
        expectedSizeBytes: Long?,
        expectedModifiedEpochSeconds: Long?,
        verifySha256: Boolean,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult = withContext(ioDispatcher) {
        AdbSyncPullExecutor.pull(
            openSyncStream = { client.openStream(SYNC_SERVICE) },
            openShellV2Stream = { cmd ->
                if (FEATURE_SHELL_V2 in client.connectedDevice?.features.orEmpty()) {
                    client.openStream("shell,v2,raw:$cmd")
                } else {
                    null
                }
            },
            runShell = { cmd -> client.shell(cmd) },
            remotePath = remotePath,
            sink = sink,
            expectedSizeBytes = expectedSizeBytes,
            expectedModifiedEpochSeconds = expectedModifiedEpochSeconds,
            verifySha256 = verifySha256,
            onProgress = onProgress
        )
    }

    override suspend fun pullBytes(remotePath: String, maxBytes: Int): ByteArray =
        withContext(ioDispatcher) {
            AdbSyncOperations.pullBytes(
                openSyncStream = { client.openStream(SYNC_SERVICE) },
                remotePath = remotePath,
                maxBytes = maxBytes
            )
        }

    override suspend fun sha256(remotePath: String): String? = withContext(ioDispatcher) {
        AdbSyncOperations.remoteSha256(
            runShell = { cmd -> client.shell(cmd) },
            remotePath = remotePath
        )
    }

    override suspend fun measureDirectory(remoteDirPath: String): AdbDirectoryUsage =
        withContext(ioDispatcher) {
            AdbDirectoryUsageCalculator.measureDirectory(
                openSyncStream = { client.openStream(SYNC_SERVICE) },
                runShell = { cmd -> client.shell(cmd) },
                remoteDirPath = remoteDirPath
            )
        }

    private companion object {
        const val SYNC_SERVICE = "sync:"
        const val FEATURE_SHELL_V2 = "shell_v2"
    }
}

internal class SessionBackedAdbSyncClient(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val errorMapper: AdbErrorMapper = AdbErrorMapper(),
    private val executeOnSession: suspend ((AdbConnectionSession) -> Any?) -> Any?
) : AdbSyncClient {
    override suspend fun stat(remotePath: String): AdbSyncEntry? = withContext(ioDispatcher) {
        try {
            AdbSyncOperations.stat(
                openSyncStream = {
                    executeOnSession { session ->
                        session.openStream(SYNC_SERVICE)
                    } as AdbByteStream
                },
                remotePath = remotePath
            )
        } catch (e: AdbClientException) {
            throw e
        } catch (e: IOException) {
            throw AdbClientException(errorMapper.map(e, AdbOperationStage.STREAM), e)
        }
    }

    override suspend fun list(remoteDirPath: String): List<AdbSyncEntry> =
        withContext(ioDispatcher) {
            try {
                AdbSyncOperations.list(
                    openSyncStream = {
                        executeOnSession { session ->
                            session.openStream(SYNC_SERVICE)
                        } as AdbByteStream
                    },
                    remoteDirPath = remoteDirPath
                )
            } catch (e: AdbClientException) {
                throw e
            } catch (e: IOException) {
                throw AdbClientException(errorMapper.map(e, AdbOperationStage.STREAM), e)
            }
        }

    override suspend fun listRecursive(
        rootDirs: List<String>,
        maxDepth: Int,
        maxEntries: Int,
        skipHiddenDirs: Boolean
    ): List<AdbSyncEntry> = withContext(ioDispatcher) {
        try {
            AdbSyncOperations.listRecursive(
                openSyncStream = {
                    executeOnSession { session ->
                        session.openStream(SYNC_SERVICE)
                    } as AdbByteStream
                },
                rootDirs = rootDirs,
                maxDepth = maxDepth,
                maxEntries = maxEntries,
                skipHiddenDirs = skipHiddenDirs
            )
        } catch (e: AdbClientException) {
            throw e
        } catch (e: IOException) {
            throw AdbClientException(errorMapper.map(e, AdbOperationStage.STREAM), e)
        }
    }

    override suspend fun pull(
        remotePath: String,
        sink: AdbSyncOutputSink,
        expectedSizeBytes: Long?,
        expectedModifiedEpochSeconds: Long?,
        verifySha256: Boolean,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult = withContext(ioDispatcher) {
        try {
            AdbSyncPullExecutor.pull(
                openSyncStream = {
                    executeOnSession { session ->
                        session.openStream(SYNC_SERVICE)
                    } as AdbByteStream
                },
                openShellV2Stream = { cmd ->
                    executeOnSession { session ->
                        if (FEATURE_SHELL_V2 in session.connectedDevice.features) {
                            session.openStream("shell,v2,raw:$cmd")
                        } else {
                            null
                        }
                    } as AdbByteStream?
                },
                runShell = { cmd ->
                    executeOnSession { session ->
                        AdbServices.executeShell(session, cmd)
                    } as AdbShellResult
                },
                remotePath = remotePath,
                sink = sink,
                expectedSizeBytes = expectedSizeBytes,
                expectedModifiedEpochSeconds = expectedModifiedEpochSeconds,
                verifySha256 = verifySha256,
                onProgress = onProgress
            )
        } catch (e: AdbClientException) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw AdbClientException(errorMapper.map(e, AdbOperationStage.STREAM), e)
        } catch (e: IllegalArgumentException) {
            throw AdbClientException(errorMapper.map(e, AdbOperationStage.STREAM), e)
        }
    }

    override suspend fun pullBytes(remotePath: String, maxBytes: Int): ByteArray =
        withContext(ioDispatcher) {
            try {
                AdbSyncOperations.pullBytes(
                    openSyncStream = {
                        executeOnSession { session ->
                            session.openStream(SYNC_SERVICE)
                        } as AdbByteStream
                    },
                    remotePath = remotePath,
                    maxBytes = maxBytes
                )
            } catch (e: AdbClientException) {
                throw e
            } catch (e: IOException) {
                throw AdbClientException(errorMapper.map(e, AdbOperationStage.STREAM), e)
            }
        }

    override suspend fun sha256(remotePath: String): String? = withContext(ioDispatcher) {
        AdbSyncOperations.remoteSha256(
            runShell = { cmd ->
                executeOnSession { session ->
                    AdbServices.executeShell(session, cmd)
                } as AdbShellResult
            },
            remotePath = remotePath
        )
    }

    override suspend fun measureDirectory(remoteDirPath: String): AdbDirectoryUsage =
        withContext(ioDispatcher) {
            try {
                AdbDirectoryUsageCalculator.measureDirectory(
                    openSyncStream = {
                        executeOnSession { session ->
                            session.openStream(SYNC_SERVICE)
                        } as AdbByteStream
                    },
                    runShell = { cmd ->
                        executeOnSession { session ->
                            AdbServices.executeShell(session, cmd)
                        } as AdbShellResult
                    },
                    remoteDirPath = remoteDirPath
                )
            } catch (e: AdbClientException) {
                throw e
            } catch (e: IOException) {
                throw AdbClientException(errorMapper.map(e, AdbOperationStage.STREAM), e)
            }
        }

    private companion object {
        const val SYNC_SERVICE = "sync:"
        const val FEATURE_SHELL_V2 = "shell_v2"
    }
}

internal object AdbSyncWireCodec {
    const val SYNC_HEADER_BYTES = 8
    const val SYNC_ID_BYTES = 4
    const val SYNC_STAT_TAIL_BYTES = 12
    const val SYNC_DENT_TAIL_BYTES = 16
    const val SYNC_CHUNK_BYTES = 64 * 1024
    const val MAX_SYNC_DATA_BYTES = 256 * 1024
    const val MAX_DENT_NAME_BYTES = 4 * 1024
    const val MAX_FAIL_BYTES = 4 * 1024
    const val UINT32_MASK = 0xFFFF_FFFFL

    const val ID_STAT = "STAT"
    const val ID_LIST = "LIST"
    const val ID_DENT = "DENT"
    const val ID_RECV = "RECV"
    const val ID_DATA = "DATA"
    const val ID_DONE = "DONE"
    const val ID_FAIL = "FAIL"
    const val ID_QUIT = "QUIT"

    fun validateRemotePath(path: String) {
        require(path.isNotBlank()) { "Remote path must not be blank" }
        require(path.startsWith('/')) { "Remote path must be absolute" }
        require('\u0000' !in path) { "Remote path must not contain NUL" }
    }

    fun writeRequest(output: OutputStream, id: String, path: String) {
        val pathBytes = path.toByteArray(Charsets.UTF_8)
        val header = ByteBuffer.allocate(SYNC_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            .put(id.toByteArray(Charsets.US_ASCII), 0, SYNC_ID_BYTES)
            .putInt(pathBytes.size)
            .array()
        output.write(header)
        output.write(pathBytes)
        output.flush()
    }

    fun writeQuit(output: OutputStream) {
        val header = ByteBuffer.allocate(SYNC_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            .put(ID_QUIT.toByteArray(Charsets.US_ASCII), 0, SYNC_ID_BYTES)
            .putInt(0)
            .array()
        output.write(header)
        output.flush()
    }

    fun readId(input: DataInputStream): String {
        val bytes = ByteArray(SYNC_ID_BYTES)
        input.readFully(bytes)
        return String(bytes, Charsets.US_ASCII)
    }

    fun readLittleInt(input: DataInputStream): Int {
        val bytes = ByteArray(Int.SIZE_BYTES)
        input.readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
    }

    fun readFailReason(input: DataInputStream, opName: String): Nothing {
        val len = readLittleInt(input).coerceIn(0, MAX_FAIL_BYTES)
        val bytes = ByteArray(len).also { if (len > 0) input.readFully(it) }
        val sanitized = SecretRedactor.redact(String(bytes, Charsets.UTF_8)).trim()
        val msg = if (sanitized.isEmpty()) {
            "ADB sync $opName failed"
        } else {
            "ADB sync $opName failed: $sanitized"
        }
        throw AdbClientException(AdbFailure.TransportError(msg))
    }

    fun readStatEntry(input: DataInputStream, remotePath: String): AdbSyncEntry? {
        val id = readId(input)
        return when (id) {
            ID_STAT -> {
                val tail = ByteArray(SYNC_STAT_TAIL_BYTES)
                input.readFully(tail)
                val buf = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
                val mode = buf.int
                val size = buf.int.toLong() and UINT32_MASK
                val mtime = buf.int.toLong() and UINT32_MASK
                if (mode == 0 && size == 0L && mtime == 0L) {
                    null
                } else {
                    AdbSyncEntry(
                        name = remotePath.substringAfterLast('/'),
                        remotePath = remotePath,
                        mode = mode,
                        sizeBytes = size,
                        modifiedEpochSeconds = mtime
                    )
                }
            }

            ID_FAIL -> readFailReason(input, ID_STAT)

            else -> throw IOException("Unexpected ADB sync STAT response '$id'")
        }
    }

    fun readListEntries(input: DataInputStream, dirPath: String): List<AdbSyncEntry> {
        val normalizedDir = dirPath.trimEnd('/')
        val entries = ArrayList<AdbSyncEntry>()
        val tail = ByteArray(SYNC_DENT_TAIL_BYTES)
        var done = false
        while (!done) {
            when (val id = readId(input)) {
                ID_DENT -> {
                    input.readFully(tail)
                    val buf = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
                    val mode = buf.int
                    val size = buf.int.toLong() and UINT32_MASK
                    val mtime = buf.int.toLong() and UINT32_MASK
                    val nameLen = buf.int
                    if (nameLen < 0 || nameLen > MAX_DENT_NAME_BYTES) {
                        throw IOException("Invalid ADB DENT name length: $nameLen")
                    }
                    val nameBytes = ByteArray(nameLen).also {
                        if (nameLen > 0) input.readFully(it)
                    }
                    val name = String(nameBytes, Charsets.UTF_8)
                    if (name.isNotEmpty() && name != "." && name != "..") {
                        val childPath = if (normalizedDir.isEmpty()) {
                            "/$name"
                        } else {
                            "$normalizedDir/$name"
                        }
                        entries += AdbSyncEntry(
                            name = name,
                            remotePath = childPath,
                            mode = mode,
                            sizeBytes = size,
                            modifiedEpochSeconds = mtime
                        )
                    }
                }

                ID_DONE -> {
                    input.readFully(tail)
                    done = true
                }

                ID_FAIL -> readFailReason(input, ID_LIST)

                else -> throw IOException("Unexpected ADB sync LIST response '$id'")
            }
        }
        return entries
    }

    fun shellQuote(path: String): String = "'" + path.replace("'", "'\"'\"'") + "'"

    fun toLowerHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val value = bytes[i].toInt() and BYTE_MASK
            chars[i * 2] = HEX_CHARS[value ushr HIGH_NIBBLE_SHIFT]
            chars[i * 2 + 1] = HEX_CHARS[value and LOW_NIBBLE_MASK]
        }
        return String(chars)
    }

    private const val BYTE_MASK = 0xFF
    private const val HIGH_NIBBLE_SHIFT = 4
    private const val LOW_NIBBLE_MASK = 0x0F
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
}

internal object AdbSyncOperations {
    private const val SHA256_HEX_LEN = 64
    private val HEX64_REGEX = Regex("^[0-9a-fA-F]{64}\\b")

    suspend fun stat(
        openSyncStream: suspend () -> AdbByteStream,
        remotePath: String,
        @Suppress("UNUSED_PARAMETER") features: Set<String> = emptySet()
    ): AdbSyncEntry? {
        AdbSyncWireCodec.validateRemotePath(remotePath)
        return openSyncStream().use { stream ->
            AdbSyncWireCodec.writeRequest(stream.outputStream, AdbSyncWireCodec.ID_STAT, remotePath)
            val entry = AdbSyncWireCodec.readStatEntry(
                DataInputStream(stream.inputStream),
                remotePath
            )
            runCatching { AdbSyncWireCodec.writeQuit(stream.outputStream) }
            entry
        }
    }

    suspend fun list(
        openSyncStream: suspend () -> AdbByteStream,
        remoteDirPath: String
    ): List<AdbSyncEntry> {
        AdbSyncWireCodec.validateRemotePath(remoteDirPath)
        return openSyncStream().use { stream ->
            val input = DataInputStream(stream.inputStream)
            val entries = listOnOpenStream(stream.outputStream, input, remoteDirPath)
            runCatching { AdbSyncWireCodec.writeQuit(stream.outputStream) }
            entries
        }
    }

    suspend fun listRecursive(
        openSyncStream: suspend () -> AdbByteStream,
        rootDirs: List<String>,
        maxDepth: Int,
        maxEntries: Int,
        skipHiddenDirs: Boolean
    ): List<AdbSyncEntry> {
        rootDirs.forEach(AdbSyncWireCodec::validateRemotePath)
        val collected = ArrayList<AdbSyncEntry>()
        val queue = ArrayDeque<Pair<String, Int>>()
        val visitedDirs = enqueueRoots(rootDirs, queue)
        if (queue.isEmpty()) return emptyList()

        openSyncStream().use { stream ->
            val input = DataInputStream(stream.inputStream)
            val out = stream.outputStream
            while (queue.isNotEmpty() && collected.size < maxEntries) {
                val (dir, depth) = queue.removeFirst()
                visitDirectory(
                    out = out,
                    input = input,
                    dir = dir,
                    depth = depth,
                    maxDepth = maxDepth,
                    maxEntries = maxEntries,
                    skipHiddenDirs = skipHiddenDirs,
                    visitedDirs = visitedDirs,
                    queue = queue,
                    collected = collected
                )
            }
            runCatching { AdbSyncWireCodec.writeQuit(out) }
        }
        return collected
    }

    private fun enqueueRoots(
        rootDirs: List<String>,
        queue: ArrayDeque<Pair<String, Int>>
    ): MutableSet<String> {
        val visited = HashSet<String>()
        for (root in rootDirs) {
            val normalized = root.trimEnd('/').ifEmpty { "/" }
            if (visited.add(normalized)) {
                queue.addLast(normalized to 0)
            }
        }
        return visited
    }

    private fun visitDirectory(
        out: OutputStream,
        input: DataInputStream,
        dir: String,
        depth: Int,
        maxDepth: Int,
        maxEntries: Int,
        skipHiddenDirs: Boolean,
        visitedDirs: MutableSet<String>,
        queue: ArrayDeque<Pair<String, Int>>,
        collected: MutableList<AdbSyncEntry>
    ) {
        AdbSyncWireCodec.writeRequest(out, AdbSyncWireCodec.ID_STAT, dir)
        val statEntry = AdbSyncWireCodec.readStatEntry(input, dir)
        val canTraverse = statEntry != null && (statEntry.isDirectory || statEntry.isSymlink)
        if (!canTraverse) return
        val children = listOnOpenStream(out, input, dir)
        for (child in children) {
            if (collected.size >= maxEntries) break
            when {
                child.isDirectory && !(skipHiddenDirs && child.name.startsWith('.')) &&
                    depth < maxDepth && visitedDirs.add(child.remotePath) ->
                    queue.addLast(child.remotePath to depth + 1)

                child.isRegularFile -> collected += child
            }
        }
    }

    suspend fun pullBytes(
        openSyncStream: suspend () -> AdbByteStream,
        remotePath: String,
        maxBytes: Int
    ): ByteArray {
        require(maxBytes > 0) { "maxBytes must be positive" }
        AdbSyncWireCodec.validateRemotePath(remotePath)
        return openSyncStream().use { stream ->
            val input = DataInputStream(stream.inputStream)
            val out = stream.outputStream
            AdbSyncWireCodec.writeRequest(out, AdbSyncWireCodec.ID_STAT, remotePath)
            val entry = AdbSyncWireCodec.readStatEntry(input, remotePath)
                ?: throw AdbClientException(
                    AdbFailure.TransportError("ADB sync STAT: remote file not found")
                )
            if (entry.sizeBytes > maxBytes.toLong()) {
                runCatching { AdbSyncWireCodec.writeQuit(out) }
                throw IOException("Remote file exceeds pullBytes limit ($maxBytes bytes)")
            }
            val buffer = ByteArrayOutputStream(entry.sizeBytes.toInt().coerceAtLeast(0))
            receiveViaRecv(
                out = out,
                input = input,
                remotePath = remotePath,
                maxBytesAllowed = maxBytes.toLong(),
                skipFirstBytes = 0L,
                sinkOut = buffer,
                digest = null,
                onChunkWritten = {}
            )
            runCatching { AdbSyncWireCodec.writeQuit(out) }
            buffer.toByteArray()
        }
    }

    suspend fun remoteSha256(
        runShell: suspend (String) -> AdbShellResult,
        remotePath: String
    ): String? {
        AdbSyncWireCodec.validateRemotePath(remotePath)
        val result = runShell("sha256sum ${AdbSyncWireCodec.shellQuote(remotePath)}")
        val match = if (result.exitCode == 0) HEX64_REGEX.find(result.stdout.trim()) else null
        return match?.value?.take(SHA256_HEX_LEN)?.lowercase(Locale.ROOT)
    }

    suspend fun receiveViaRecv(
        out: OutputStream,
        input: DataInputStream,
        remotePath: String,
        maxBytesAllowed: Long?,
        skipFirstBytes: Long,
        sinkOut: OutputStream,
        digest: MessageDigest?,
        onChunkWritten: (Long) -> Unit
    ): Long {
        AdbSyncWireCodec.writeRequest(out, AdbSyncWireCodec.ID_RECV, remotePath)
        val ctx = currentCoroutineContext()
        var totalSeen = 0L
        var skippedRemaining = skipFirstBytes
        val scratch = ByteArray(AdbSyncWireCodec.SYNC_CHUNK_BYTES)
        var done = false
        while (!done) {
            ctx.ensureActive()
            when (val id = AdbSyncWireCodec.readId(input)) {
                AdbSyncWireCodec.ID_DATA -> {
                    val len = readValidatedDataLength(input, totalSeen, maxBytesAllowed)
                    totalSeen += len.toLong()
                    val written = copyRecvChunk(
                        input = input,
                        chunkLen = len,
                        scratch = scratch,
                        skipRemaining = skippedRemaining,
                        sinkOut = sinkOut,
                        digest = digest,
                        ensureActive = { ctx.ensureActive() }
                    )
                    skippedRemaining = (skippedRemaining - len.toLong()).coerceAtLeast(0L)
                    if (written > 0L) onChunkWritten(written)
                }

                AdbSyncWireCodec.ID_DONE -> {
                    AdbSyncWireCodec.readLittleInt(input)
                    done = true
                }

                AdbSyncWireCodec.ID_FAIL -> AdbSyncWireCodec.readFailReason(
                    input,
                    AdbSyncWireCodec.ID_RECV
                )

                else -> throw IOException("Unexpected ADB sync RECV packet '$id'")
            }
        }
        sinkOut.flush()
        return totalSeen
    }

    private fun readValidatedDataLength(
        input: DataInputStream,
        totalSeen: Long,
        maxBytesAllowed: Long?
    ): Int {
        val len = AdbSyncWireCodec.readLittleInt(input)
        if (len < 0 || len > AdbSyncWireCodec.MAX_SYNC_DATA_BYTES) {
            throw IOException("Invalid ADB DATA chunk length: $len")
        }
        if (maxBytesAllowed != null && totalSeen + len.toLong() > maxBytesAllowed) {
            throw IOException("ADB sync RECV exceeded maxBytesAllowed ($maxBytesAllowed)")
        }
        return len
    }

    private fun copyRecvChunk(
        input: DataInputStream,
        chunkLen: Int,
        scratch: ByteArray,
        skipRemaining: Long,
        sinkOut: OutputStream,
        digest: MessageDigest?,
        ensureActive: () -> Unit
    ): Long {
        var remaining = chunkLen
        var skipLeft = skipRemaining
        var written = 0L
        while (remaining > 0) {
            ensureActive()
            val toRead = minOf(remaining, scratch.size)
            input.readFully(scratch, 0, toRead)
            digest?.update(scratch, 0, toRead)
            if (skipLeft >= toRead.toLong()) {
                skipLeft -= toRead.toLong()
            } else {
                val writeOffset = skipLeft.toInt()
                val writeLen = toRead - writeOffset
                sinkOut.write(scratch, writeOffset, writeLen)
                written += writeLen.toLong()
                skipLeft = 0L
            }
            remaining -= toRead
        }
        return written
    }

    private fun listOnOpenStream(
        out: OutputStream,
        input: DataInputStream,
        dirPath: String
    ): List<AdbSyncEntry> {
        AdbSyncWireCodec.writeRequest(out, AdbSyncWireCodec.ID_LIST, dirPath)
        return AdbSyncWireCodec.readListEntries(input, dirPath)
    }
}

internal object AdbSyncPullExecutor {
    private const val SHELL_V2_HEADER_BYTES = 5
    private const val SHELL_V2_STDOUT = 1
    private const val SHELL_V2_STDERR = 2
    private const val SHELL_V2_EXIT = 3
    private const val MAX_SHELL_V2_PACKET_BYTES = 4 * 1024 * 1024
    private const val BYTE_MASK = 0xFF

    suspend fun pull(
        openSyncStream: suspend () -> AdbByteStream,
        openShellV2Stream: suspend (String) -> AdbByteStream?,
        runShell: suspend (String) -> AdbShellResult,
        remotePath: String,
        sink: AdbSyncOutputSink,
        expectedSizeBytes: Long?,
        expectedModifiedEpochSeconds: Long?,
        verifySha256: Boolean,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult {
        AdbSyncWireCodec.validateRemotePath(remotePath)
        currentCoroutineContext().ensureActive()

        val remoteStat = statRegularFile(openSyncStream, remotePath)
        val effectiveResume = computeEffectiveResumeOffset(
            sink.existingBytes,
            remoteStat,
            expectedSizeBytes,
            expectedModifiedEpochSeconds
        )
        val digest = MessageDigest.getInstance("SHA-256")
        val hasPrefixHash = seedPrefixDigest(sink, effectiveResume, digest)
        val totalBytes = remoteStat.sizeBytes
        onProgress(effectiveResume, totalBytes)

        var hasFullDigest = effectiveResume == 0L || hasPrefixHash
        if (effectiveResume < totalBytes) {
            hasFullDigest = transferRemainingBytes(
                openSyncStream = openSyncStream,
                openShellV2Stream = openShellV2Stream,
                remotePath = remotePath,
                sink = sink,
                effectiveResume = effectiveResume,
                totalBytes = totalBytes,
                digest = digest,
                initialPrefixHashed = hasPrefixHash,
                onProgress = onProgress
            )
        }

        val localSha = if (hasFullDigest) {
            AdbSyncWireCodec.toLowerHex(digest.digest())
        } else {
            ""
        }
        val (remoteSha, verificationStatus) = verifyPullDigest(
            canVerify = verifySha256 && hasFullDigest && localSha.isNotEmpty(),
            verifyRequested = verifySha256,
            remotePath = remotePath,
            localSha = localSha,
            runShell = runShell
        )
        return AdbSyncPullResult(
            remotePath = remotePath,
            bytesTransferred = totalBytes,
            totalBytes = totalBytes,
            resumedFromByte = effectiveResume,
            localSha256Hex = localSha,
            remoteSha256Hex = remoteSha,
            verificationStatus = verificationStatus
        )
    }

    private suspend fun statRegularFile(
        openSyncStream: suspend () -> AdbByteStream,
        remotePath: String
    ): AdbSyncEntry {
        currentCoroutineContext().ensureActive()
        val remoteStat = openSyncStream().useCancellable { stream ->
            AdbSyncWireCodec.writeRequest(stream.outputStream, AdbSyncWireCodec.ID_STAT, remotePath)
            val entry = AdbSyncWireCodec.readStatEntry(
                DataInputStream(stream.inputStream),
                remotePath
            )
            runCatching { AdbSyncWireCodec.writeQuit(stream.outputStream) }
            entry
        } ?: throw AdbClientException(
            AdbFailure.TransportError("ADB sync STAT: remote file not found")
        )
        if (!remoteStat.isRegularFile) {
            throw AdbClientException(
                AdbFailure.TransportError("ADB sync STAT: remote target is not a regular file")
            )
        }
        return remoteStat
    }

    private fun computeEffectiveResumeOffset(
        existingBytes: Long,
        remoteStat: AdbSyncEntry,
        expectedSizeBytes: Long?,
        expectedModifiedEpochSeconds: Long?
    ): Long {
        val sizeMismatch = expectedSizeBytes != null && remoteStat.sizeBytes != expectedSizeBytes
        val mtimeMismatch = expectedModifiedEpochSeconds != null &&
            remoteStat.modifiedEpochSeconds != expectedModifiedEpochSeconds
        val outOfBounds = existingBytes < 0L || existingBytes > remoteStat.sizeBytes
        return if (sizeMismatch || mtimeMismatch || outOfBounds) 0L else existingBytes
    }

    private fun seedPrefixDigest(
        sink: AdbSyncOutputSink,
        effectiveResume: Long,
        digest: MessageDigest
    ): Boolean {
        val prefixStream = if (effectiveResume > 0L) sink.openExistingPrefixStream() else null
        var seeded = false
        if (prefixStream != null) {
            var remaining = effectiveResume
            val buf = ByteArray(AdbSyncWireCodec.SYNC_CHUNK_BYTES)
            prefixStream.use { input ->
                var truncated = false
                while (remaining > 0L && !truncated) {
                    val read = input.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
                    if (read < 0) {
                        truncated = true
                    } else {
                        digest.update(buf, 0, read)
                        remaining -= read.toLong()
                    }
                }
                seeded = !truncated && remaining == 0L
            }
        }
        return seeded
    }

    private suspend fun transferRemainingBytes(
        openSyncStream: suspend () -> AdbByteStream,
        openShellV2Stream: suspend (String) -> AdbByteStream?,
        remotePath: String,
        sink: AdbSyncOutputSink,
        effectiveResume: Long,
        totalBytes: Long,
        digest: MessageDigest,
        initialPrefixHashed: Boolean,
        onProgress: (Long, Long) -> Unit
    ): Boolean {
        val expectedRemaining = totalBytes - effectiveResume
        var transferred = effectiveResume
        var prefixHashed = initialPrefixHashed
        sink.openOutputStream(effectiveResume).use { output ->
            var completedViaTail = false
            if (effectiveResume > 0L) {
                val tailCmd =
                    "tail -c +${effectiveResume + 1} ${AdbSyncWireCodec.shellQuote(remotePath)}"
                val tailStream = openShellV2Stream(tailCmd)
                if (tailStream != null) {
                    val tailCount = tryReadTailV2(
                        stream = tailStream,
                        output = output,
                        digest = digest,
                        expectedRemaining = expectedRemaining,
                        onChunkWritten = { delta ->
                            transferred += delta
                            onProgress(transferred, totalBytes)
                        }
                    )
                    completedViaTail = tailCount == expectedRemaining
                }
            }
            if (!completedViaTail) {
                currentCoroutineContext().ensureActive()
                digest.reset()
                prefixHashed = true
                openSyncStream().useCancellable { syncStream ->
                    val syncIn = DataInputStream(syncStream.inputStream)
                    AdbSyncOperations.receiveViaRecv(
                        out = syncStream.outputStream,
                        input = syncIn,
                        remotePath = remotePath,
                        maxBytesAllowed = totalBytes,
                        skipFirstBytes = effectiveResume,
                        sinkOut = output,
                        digest = digest,
                        onChunkWritten = { delta ->
                            transferred += delta
                            onProgress(transferred, totalBytes)
                        }
                    )
                    runCatching { AdbSyncWireCodec.writeQuit(syncStream.outputStream) }
                }
            }
            output.flush()
        }
        currentCoroutineContext().ensureActive()
        if (transferred != totalBytes) {
            throw IOException("Incomplete ADB sync transfer ($transferred / $totalBytes bytes)")
        }
        return prefixHashed || effectiveResume == 0L
    }

    private suspend fun tryReadTailV2(
        stream: AdbByteStream,
        output: OutputStream,
        digest: MessageDigest,
        expectedRemaining: Long,
        onChunkWritten: (Long) -> Unit
    ): Long? = stream.useCancellable { s ->
        val input = DataInputStream(s.inputStream)
        val header = ByteArray(SHELL_V2_HEADER_BYTES)
        var written = 0L
        var exitCode = -1
        var hasStderr = false
        var finished = false
        while (!finished && tryReadHeaderOrEof(input, header)) {
            currentCoroutineContext().ensureActive()
            val (packetId, payload) = readTailPacket(input, header)
            when (packetId) {
                SHELL_V2_STDOUT -> {
                    output.write(payload)
                    digest.update(payload)
                    written += payload.size.toLong()
                    onChunkWritten(payload.size.toLong())
                }

                SHELL_V2_STDERR -> if (payload.isNotEmpty()) hasStderr = true

                SHELL_V2_EXIT -> {
                    exitCode = if (payload.isNotEmpty()) payload[0].toInt() and BYTE_MASK else 0
                    finished = true
                }
            }
        }
        currentCoroutineContext().ensureActive()
        evaluateTailResult(written, exitCode, hasStderr, expectedRemaining)
    }

    private suspend fun <T> AdbByteStream.useCancellable(block: suspend (AdbByteStream) -> T): T =
        coroutineScope {
            val stream = this@useCancellable
            var shouldCloseOnCancel = true
            val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    if (shouldCloseOnCancel) {
                        runCatching { stream.close() }
                    }
                }
            }
            try {
                stream.use { s ->
                    try {
                        block(s)
                    } catch (e: IOException) {
                        currentCoroutineContext().ensureActive()
                        throw e
                    }
                }
            } finally {
                shouldCloseOnCancel = false
                watcher.cancel()
            }
        }

    private fun evaluateTailResult(
        written: Long,
        exitCode: Int,
        hasStderr: Boolean,
        expectedRemaining: Long
    ): Long? = when {
        written == 0L && (exitCode != 0 || hasStderr || expectedRemaining > 0L) -> null
        exitCode == 0 && written == expectedRemaining -> written
        else -> throw IOException("Truncated tail resume ($written / $expectedRemaining bytes)")
    }

    private fun readTailPacket(input: DataInputStream, header: ByteArray): Pair<Int, ByteArray> {
        val packetId = header[0].toInt() and BYTE_MASK
        val length = ByteBuffer.wrap(header, 1, Int.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .int
        if (length < 0 || length > MAX_SHELL_V2_PACKET_BYTES) {
            throw IOException("Invalid shell_v2 packet length: $length")
        }
        val payload = ByteArray(length)
        if (length > 0) input.readFully(payload)
        return packetId to payload
    }

    private fun tryReadHeaderOrEof(input: DataInputStream, target: ByteArray): Boolean {
        val first = input.read()
        if (first < 0) return false
        target[0] = first.toByte()
        try {
            input.readFully(target, 1, target.size - 1)
        } catch (e: EOFException) {
            throw IOException("Truncated shell_v2 header", e)
        }
        return true
    }

    private suspend fun verifyPullDigest(
        canVerify: Boolean,
        verifyRequested: Boolean,
        remotePath: String,
        localSha: String,
        runShell: suspend (String) -> AdbShellResult
    ): Pair<String?, AdbSyncVerificationStatus> = when {
        !verifyRequested -> null to AdbSyncVerificationStatus.SKIPPED

        !canVerify -> null to AdbSyncVerificationStatus.UNAVAILABLE

        else -> {
            val remoteSha = try {
                AdbSyncOperations.remoteSha256(runShell = runShell, remotePath = remotePath)
            } catch (_: IOException) {
                null
            }
            when {
                remoteSha == null -> null to AdbSyncVerificationStatus.UNAVAILABLE

                !remoteSha.equals(localSha, ignoreCase = true) ->
                    throw AdbClientException(
                        AdbFailure.TransportError("ADB sync SHA-256 verification mismatch")
                    )

                else -> remoteSha to AdbSyncVerificationStatus.VERIFIED
            }
        }
    }
}

internal object AdbDirectoryUsageCalculator {
    private const val KIB_BYTES = 1_024L
    private val DU_LINE_REGEX = Regex("^(\\d+)\\s*(.*)$")

    suspend fun measureDirectory(
        openSyncStream: suspend () -> AdbByteStream,
        runShell: suspend (String) -> AdbShellResult,
        remoteDirPath: String
    ): AdbDirectoryUsage {
        AdbSyncWireCodec.validateRemotePath(remoteDirPath)
        val normalized = remoteDirPath.trimEnd('/').ifEmpty { "/" }
        val duKib = tryQueryDuKilobytes(runShell, normalized)
        return if (duKib != null) {
            val bytes = if (duKib >
                Long.MAX_VALUE / KIB_BYTES
            ) {
                Long.MAX_VALUE
            } else {
                duKib * KIB_BYTES
            }
            val immediateCount = runCatching {
                AdbSyncOperations.list(openSyncStream, normalized).size
            }.getOrNull()
            AdbDirectoryUsage(sizeBytes = bytes, itemCount = immediateCount)
        } else {
            val entries = AdbSyncOperations.listRecursive(
                openSyncStream = openSyncStream,
                rootDirs = listOf(normalized),
                maxDepth = AdbSyncClient.DEFAULT_MAX_DEPTH,
                maxEntries = AdbSyncClient.DEFAULT_MAX_ENTRIES,
                skipHiddenDirs = true
            )
            AdbDirectoryUsage(
                sizeBytes = entries.sumOf { it.sizeBytes },
                itemCount = entries.size
            )
        }
    }

    private suspend fun tryQueryDuKilobytes(
        runShell: suspend (String) -> AdbShellResult,
        normalizedPath: String
    ): Long? {
        val result = runCatching {
            runShell("du -sk ${AdbSyncWireCodec.shellQuote(normalizedPath)}")
        }.getOrNull()
        return result?.let { parseDuSkKilobytes(it.stdout, normalizedPath) }
    }

    fun parseDuSkKilobytes(stdout: String, targetPath: String): Long? {
        val normalizedTarget = targetPath.trimEnd('/').ifEmpty { "/" }
        var fallbackKib: Long? = null
        var exactKib: Long? = null
        for (rawLine in stdout.lineSequence()) {
            val match = DU_LINE_REGEX.matchEntire(rawLine.trim())
            val kib = match?.groupValues?.getOrNull(1)?.toLongOrNull()
            if (match != null && kib != null) {
                val pathPart = match.groupValues[2].trim()
                val linePath = pathPart.trimEnd('/').ifEmpty { "/" }
                if (pathPart.isNotBlank() && linePath == normalizedTarget) {
                    exactKib = kib
                } else {
                    fallbackKib = kib
                }
            }
        }
        return exactKib ?: fallbackKib
    }
}
