@file:Suppress("MagicNumber", "TooManyFunctions")

package com.mastersoft.velocast.launcher.adb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.PublicKey
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdbSyncServiceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val closeables = ArrayList<Closeable>()

    @After
    fun tearDown() {
        for (c in closeables.asReversed()) {
            runCatching { c.close() }
        }
        closeables.clear()
    }

    @Test
    fun `parses STAT, LIST, and FAIL responses while redacting user paths`() {
        val statBuf = ByteArrayOutputStream().apply {
            write(encodeStatPacket(AdbSyncEntry.S_IFREG or 0x1A4, 12_345, 1_700_000_000))
        }
        val entry = AdbSyncWireCodec.readStatEntry(
            DataInputStream(ByteArrayInputStream(statBuf.toByteArray())),
            "/sdcard/DCIM/Camera/IMG_001.jpg"
        )
        requireNotNull(entry)
        assertTrue(entry.isRegularFile)
        assertEquals(12_345L, entry.sizeBytes)
        assertEquals(1_700_000_000L, entry.modifiedEpochSeconds)

        val missingStat = ByteArrayOutputStream().apply { write(encodeStatPacket(0, 0, 0)) }
        assertNull(
            AdbSyncWireCodec.readStatEntry(
                DataInputStream(ByteArrayInputStream(missingStat.toByteArray())),
                "/sdcard/missing.jpg"
            )
        )

        val listBuf = ByteArrayOutputStream().apply {
            write(encodeDentPacket(AdbSyncEntry.S_IFDIR or 0x1ED, 0, 100, "."))
            write(encodeDentPacket(AdbSyncEntry.S_IFDIR or 0x1ED, 0, 100, ".."))
            write(encodeDentPacket(AdbSyncEntry.S_IFREG or 0x1A4, 420, 200, "photo.jpg"))
            write(encodeDentPacket(AdbSyncEntry.S_IFDIR or 0x1ED, 0, 300, "Camera"))
            write(encodeDentDonePacket())
        }
        val listed = AdbSyncWireCodec.readListEntries(
            DataInputStream(ByteArrayInputStream(listBuf.toByteArray())),
            "/sdcard/DCIM/"
        )
        assertEquals(2, listed.size)
        assertEquals("/sdcard/DCIM/photo.jpg", listed[0].remotePath)
        assertTrue(listed[0].isRegularFile)
        assertEquals("/sdcard/DCIM/Camera", listed[1].remotePath)
        assertTrue(listed[1].isDirectory)

        val failBuf = ByteArrayOutputStream().apply {
            val msg = "Permission denied for /sdcard/DCIM/Camera/secret_photo.jpg".toByteArray()
            write(
                ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    .put("FAIL".toByteArray(Charsets.US_ASCII))
                    .putInt(msg.size)
                    .array()
            )
            write(msg)
        }
        try {
            AdbSyncWireCodec.readStatEntry(
                DataInputStream(ByteArrayInputStream(failBuf.toByteArray())),
                "/sdcard/DCIM/Camera/secret_photo.jpg"
            )
            fail("Expected AdbClientException on FAIL")
        } catch (e: AdbClientException) {
            val detail = e.failure.detail.orEmpty()
            assertFalse("Secret filename leaked: $detail", detail.contains("secret_photo.jpg"))
            assertTrue(detail.contains("Permission denied"))
        }
    }

    @Test
    fun `lists recursively and pulls with progress and sha256 verification over Wireless ADB`() =
        runBlocking {
            val fs = FakeRemoteFilesystem()
            val photoBytes = ByteArray(180_000) { idx -> ((idx * 19 + 7) and 0xFF).toByte() }
            val docBytes = "Rescue PDF payload".toByteArray(Charsets.UTF_8)
            fs.putFile("/sdcard/DCIM/Camera/IMG_2026.jpg", photoBytes, mtime = 1_700_000_123L)
            fs.putFile("/sdcard/DCIM/.thumbnails/thumb.jpg", byteArrayOf(1, 2, 3), mtime = 100L)
            fs.putFile("/sdcard/Documents/tax.pdf", docBytes, mtime = 1_700_000_200L)

            val authorized = Collections.synchronizedSet(LinkedHashSet<PublicKey>())
            val server = FakeSyncTlsAdbdServer(authorized, fs).also {
                it.start()
                closeables += it
            }
            val client = createWifiClient(authorized).also { closeables += it }

            client.connect("127.0.0.1", server.port)

            val dcimEntries = client.sync.listRecursive(listOf("/sdcard/DCIM", "/sdcard/Missing"))
            assertEquals(
                listOf("/sdcard/DCIM/Camera/IMG_2026.jpg"),
                dcimEntries.map {
                    it.remotePath
                }
            )

            val progressEvents = ArrayList<Pair<Long, Long>>()
            val pulledOut = ByteArrayOutputStream()
            val result = client.sync.pull(
                remotePath = "/sdcard/DCIM/Camera/IMG_2026.jpg",
                output = pulledOut,
                onProgress = { done, total -> progressEvents += done to total }
            )
            assertArrayEquals(photoBytes, pulledOut.toByteArray())
            assertEquals(photoBytes.size.toLong(), result.bytesTransferred)
            assertEquals(AdbSyncVerificationStatus.VERIFIED, result.verificationStatus)
            assertEquals(sha256Hex(photoBytes), result.localSha256Hex)
            assertTrue(progressEvents.isNotEmpty())
            assertEquals(
                photoBytes.size.toLong() to photoBytes.size.toLong(),
                progressEvents.last()
            )

            val smallBytes = client.sync.pullBytes("/sdcard/Documents/tax.pdf", maxBytes = 1024)
            assertArrayEquals(docBytes, smallBytes)
        }

    @Test
    fun `resumes partial pull on reconnect via tail and recv fallback`() = runBlocking {
        val fs = FakeRemoteFilesystem()
        val payload = ByteArray(200_000) { idx -> ((idx * 41 + 3) and 0xFF).toByte() }
        val remotePath = "/sdcard/DCIM/Camera/VID_001.mp4"
        fs.putFile(remotePath, payload, mtime = 1_700_001_000L)

        val authorized = Collections.synchronizedSet(LinkedHashSet<PublicKey>())
        val server = FakeSyncTlsAdbdServer(authorized, fs).also {
            it.start()
            closeables += it
        }
        val client = createWifiClient(authorized).also { closeables += it }

        server.dropRecvAfterBytes = 70_000
        client.connect("127.0.0.1", server.port)

        val partFile = tempFolder.newFile("VID_001.mp4.part")
        val sink = FileBackedSyncOutputSink(partFile)
        try {
            client.sync.pull(remotePath = remotePath, sink = sink)
            fail("Expected IOException on mid-stream drop")
        } catch (_: AdbClientException) {
            assertTrue(partFile.length() in 1L until payload.size.toLong())
        }

        server.dropRecvAfterBytes = null
        client.connect("127.0.0.1", server.port)
        val resumedViaTail = client.sync.pull(
            remotePath = remotePath,
            sink = sink,
            expectedSizeBytes = payload.size.toLong(),
            expectedModifiedEpochSeconds = 1_700_001_000L
        )
        assertTrue(resumedViaTail.resumedFromByte > 0L)
        assertEquals(AdbSyncVerificationStatus.VERIFIED, resumedViaTail.verificationStatus)
        assertArrayEquals(payload, partFile.readBytes())

        val part2 = tempFolder.newFile("VID_002.mp4.part")
        part2.writeBytes(payload.copyOfRange(0, 50_000))
        server.failTailCommand = true
        val resumedViaRecv = client.sync.pull(
            remotePath = remotePath,
            sink = FileBackedSyncOutputSink(part2),
            expectedSizeBytes = payload.size.toLong(),
            expectedModifiedEpochSeconds = 1_700_001_000L
        )
        assertEquals(50_000L, resumedViaRecv.resumedFromByte)
        assertEquals(AdbSyncVerificationStatus.VERIFIED, resumedViaRecv.verificationStatus)
        assertArrayEquals(payload, part2.readBytes())
    }

    @Test
    fun `restarts stale partial when mtime changed and rejects sha256 mismatch`() = runBlocking {
        val fs = FakeRemoteFilesystem()
        val payload = ByteArray(100_000) { idx -> ((idx * 29 + 1) and 0xFF).toByte() }
        val remotePath = "/sdcard/DCIM/Camera/VID_002.mp4"
        fs.putFile(remotePath, payload, mtime = 1_700_001_000L)

        val authorized = Collections.synchronizedSet(LinkedHashSet<PublicKey>())
        val server = FakeSyncTlsAdbdServer(authorized, fs).also {
            it.start()
            closeables += it
        }
        val client = createWifiClient(authorized).also { closeables += it }
        client.connect("127.0.0.1", server.port)

        val partFile = tempFolder.newFile("VID_002.mp4.part")
        partFile.writeBytes(ByteArray(10_000) { 0x55 })
        val staleResult = client.sync.pull(
            remotePath = remotePath,
            sink = FileBackedSyncOutputSink(partFile),
            expectedSizeBytes = payload.size.toLong(),
            expectedModifiedEpochSeconds = 999L
        )
        assertEquals(0L, staleResult.resumedFromByte)
        assertArrayEquals(payload, partFile.readBytes())

        server.corruptSha256Response = true
        try {
            client.sync.pull(remotePath = remotePath, output = ByteArrayOutputStream())
            fail("Expected SHA-256 mismatch failure")
        } catch (e: AdbClientException) {
            assertFalse(e.failure.detail.orEmpty().contains("VID_002.mp4"))
            assertTrue(e.failure.detail.orEmpty().contains("SHA-256"))
        }
    }

    @Test
    fun `pulls files with progress and sha256 verification over USB OTG transport`() = runBlocking {
        val fs = FakeRemoteFilesystem()
        val mediaBytes = ByteArray(96_000) { idx -> ((idx * 13 + 5) and 0xFF).toByte() }
        val remotePath = "/sdcard/Android/media/com.whatsapp/WhatsApp/Media/IMG-1.jpg"
        fs.putFile(remotePath, mediaBytes, mtime = 1_700_002_000L)

        val trustedKeys = Collections.synchronizedSet(LinkedHashSet<PublicKey>())
        val usbBackend = FakeSyncUsbHostBackend(trustedKeys, fs).also { closeables += it }
        val client = createUsbClient(usbBackend).also { closeables += it }
        val identity = client.ensureKeyIdentity()
        trustedKeys.add(identity.publicKey)

        val connected = client.usb.connect()
        assertEquals(AdbTransportKind.USB, connected.transportKind)

        val entries = client.sync.list("/sdcard/Android/media/com.whatsapp/WhatsApp/Media")
        assertEquals(listOf("IMG-1.jpg"), entries.map { it.name })

        val out = ByteArrayOutputStream()
        val result = client.sync.pull(remotePath, out)
        assertArrayEquals(mediaBytes, out.toByteArray())
        assertEquals(AdbSyncVerificationStatus.VERIFIED, result.verificationStatus)
    }

    @Test
    fun `parses du -sk output and measures directory sizes with listRecursive fallback`() =
        runBlocking {
            assertEquals(
                6_758_400L,
                AdbDirectoryUsageCalculator.parseDuSkKilobytes(
                    "6758400\t/sdcard/DCIM\n",
                    "/sdcard/DCIM"
                )
            )
            assertEquals(
                42L,
                AdbDirectoryUsageCalculator.parseDuSkKilobytes(
                    "du: /sdcard/My Folder/sub: Permission denied\n42   /sdcard/My Folder\n",
                    "/sdcard/My Folder"
                )
            )
            assertNull(
                AdbDirectoryUsageCalculator.parseDuSkKilobytes(
                    "du: inaccessible or not found\n",
                    "/sdcard/Missing"
                )
            )

            val fs = FakeRemoteFilesystem()
            fs.putFile("/sdcard/My Folder/a.jpg", ByteArray(2_048), mtime = 100L)
            fs.putFile("/sdcard/My Folder/Sub/b.jpg", ByteArray(3_072), mtime = 200L)
            fs.putFile("/sdcard/EmptyDir/.keep", ByteArray(0), mtime = 50L)

            val authorized = Collections.synchronizedSet(LinkedHashSet<PublicKey>())
            val server = FakeSyncTlsAdbdServer(authorized, fs).also {
                it.start()
                closeables += it
            }
            val client = createWifiClient(authorized).also { closeables += it }
            client.connect("127.0.0.1", server.port)

            val duUsage = client.sync.measureDirectory("/sdcard/My Folder")
            assertEquals(5L * 1_024L, duUsage.sizeBytes)
            assertEquals(2, duUsage.itemCount)

            server.failDuCommand = true
            val fallbackUsage = client.sync.measureDirectory("/sdcard/My Folder")
            assertEquals(5_120L, fallbackUsage.sizeBytes)
            assertEquals(2, fallbackUsage.itemCount)
        }

    @Test
    fun `cancelling pull immediately closes blocking RECV and tail streams`() = runBlocking {
        verifyImmediateStreamCloseOnCancel(useTail = false)
        verifyImmediateStreamCloseOnCancel(useTail = true)
    }

    private suspend fun verifyImmediateStreamCloseOnCancel(useTail: Boolean) = coroutineScope {
        val totalBytes = 10_000L
        val resumeBytes = if (useTail) 2_000L else 0L
        val statPacket =
            encodeStatPacket(AdbSyncEntry.S_IFREG or 0x1A4, totalBytes.toInt(), 1_700_000_000)
        val firstChunkDelivered = CountDownLatch(1)
        val activeStreamClosed = AtomicBoolean(false)
        val statServed = AtomicBoolean(false)
        val blockingStream = BlockingChunkThenHangAdbStream(
            service = if (useTail) "shell,v2,raw:tail" else "sync:",
            initialBytes = buildInitialChunkPacket(useTail, ByteArray(128) { 0x42 }),
            onAfterInitialRead = { firstChunkDelivered.countDown() },
            onClose = { activeStreamClosed.set(true) }
        )
        val partFile = tempFolder.newFile("cancel_${if (useTail) "tail" else "recv"}.part")
        if (useTail) partFile.writeBytes(ByteArray(resumeBytes.toInt()) { 0x11 })

        var thrown: Throwable? = null
        val job = launch(Dispatchers.IO) {
            try {
                AdbSyncPullExecutor.pull(
                    openSyncStream = {
                        if (statServed.compareAndSet(false, true)) {
                            StaticReadAdbStream(statPacket)
                        } else {
                            blockingStream
                        }
                    },
                    openShellV2Stream = { blockingStream },
                    runShell = { AdbShellResult("", "", 1) },
                    remotePath = "/sdcard/DCIM/Camera/huge.mp4",
                    sink = FileBackedSyncOutputSink(partFile),
                    expectedSizeBytes = totalBytes,
                    expectedModifiedEpochSeconds = 1_700_000_000L,
                    verifySha256 = false,
                    onProgress = { _, _ -> }
                )
            } catch (t: Throwable) {
                thrown = t
            }
        }
        assertTrue(firstChunkDelivered.await(3, TimeUnit.SECONDS))
        withTimeout(3_000L) {
            job.cancel()
            job.join()
        }
        assertTrue("Expected stream to be closed on cancellation", activeStreamClosed.get())
        assertTrue("Expected CancellationException, got $thrown", thrown is CancellationException)
    }

    private fun buildInitialChunkPacket(useTail: Boolean, payload: ByteArray): ByteArray =
        if (useTail) {
            ByteBuffer.allocate(5 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
                .put(1.toByte()).putInt(payload.size).put(payload).array()
        } else {
            ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
                .put(
                    "DATA".toByteArray(Charsets.US_ASCII)
                ).putInt(payload.size).put(payload).array()
        }

    private fun createWifiClient(authorized: MutableSet<PublicKey>): InHouseAdbClient {
        val keyStore = InMemoryAdbKeyStore()
        val identity = keyStore.getOrCreateIdentity()
        authorized.add(identity.publicKey)
        val discovery = AdbMdnsDiscovery(FakeSyncNsdBackend())
        return InHouseAdbClient(
            keyStore = keyStore,
            discovery = discovery,
            config = AdbClientConfig(
                connectTimeoutMs = 2_000,
                handshakeReadTimeoutMs = 3_000,
                streamIoTimeoutMs = 5_000
            )
        )
    }

    private fun createUsbClient(usbBackend: UsbHostBackend): InHouseAdbClient = InHouseAdbClient(
        keyStore = InMemoryAdbKeyStore(),
        discovery = AdbMdnsDiscovery(FakeSyncNsdBackend()),
        config = AdbClientConfig(
            connectTimeoutMs = 2_000,
            handshakeReadTimeoutMs = 3_000,
            streamIoTimeoutMs = 5_000,
            usbPermissionTimeoutMs = 2_000,
            usbAuthPromptTimeoutMs = 2_000
        ),
        usbBackend = usbBackend
    )
}

private class FileBackedSyncOutputSink(private val file: File) : AdbSyncOutputSink {
    override val existingBytes: Long
        get() = if (file.isFile) file.length() else 0L

    override fun openOutputStream(offset: Long): OutputStream = FileOutputStream(file, offset > 0L)

    override fun openExistingPrefixStream(): InputStream? =
        if (file.isFile && file.length() > 0L) FileInputStream(file) else null
}

private class FakeRemoteFilesystem {
    data class RemoteNode(val mode: Int, val bytes: ByteArray, val mtime: Long)

    private val nodes = ConcurrentHashMap<String, RemoteNode>()

    fun putFile(path: String, bytes: ByteArray, mtime: Long) {
        val normalized = path.trimEnd('/')
        nodes[normalized] = RemoteNode(AdbSyncEntry.S_IFREG or 0x1A4, bytes, mtime)
        var parent = normalized.substringBeforeLast('/', "")
        while (parent.isNotEmpty()) {
            nodes.putIfAbsent(
                parent,
                RemoteNode(AdbSyncEntry.S_IFDIR or 0x1ED, ByteArray(0), mtime)
            )
            parent = parent.substringBeforeLast('/', "")
        }
    }

    fun stat(path: String): RemoteNode? = nodes[path.trimEnd('/').ifEmpty { "/" }]

    fun list(dirPath: String): List<Pair<String, RemoteNode>> {
        val prefix = dirPath.trimEnd('/')
        return nodes.entries.mapNotNull { (path, node) ->
            if (path.startsWith("$prefix/")) {
                val remainder = path.removePrefix("$prefix/")
                if ('/' !in remainder && remainder.isNotEmpty()) {
                    remainder to node
                } else {
                    null
                }
            } else {
                null
            }
        }.sortedBy { it.first }
    }

    fun totalBytesUnder(dirPath: String): Long {
        val prefix = dirPath.trimEnd('/')
        return nodes.entries.sumOf { (path, node) ->
            if ((path == prefix || path.startsWith("$prefix/")) &&
                (node.mode and AdbSyncEntry.S_IFMT) == AdbSyncEntry.S_IFREG
            ) {
                node.bytes.size.toLong()
            } else {
                0L
            }
        }
    }
}

private class FakeSyncTlsAdbdServer(
    private val authorizedClientKeys: MutableSet<PublicKey>,
    private val fs: FakeRemoteFilesystem
) : Closeable {
    private val serverIdentity = AdbCertificateGenerator.generate("fake-adbd-sync")
    private val serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val executor = Executors.newCachedThreadPool()

    @Volatile
    var dropRecvAfterBytes: Int? = null

    @Volatile
    var failTailCommand: Boolean = false

    @Volatile
    var failDuCommand: Boolean = false

    @Volatile
    var corruptSha256Response: Boolean = false

    val port: Int get() = serverSocket.localPort

    fun start() {
        executor.execute {
            while (!serverSocket.isClosed) {
                val sock = try {
                    serverSocket.accept()
                } catch (_: IOException) {
                    break
                }
                executor.execute { handleClient(sock) }
            }
        }
    }

    private fun handleClient(sock: Socket) {
        sock.use { rawSock ->
            val rawIn = DataInputStream(rawSock.getInputStream())
            val rawOut = DataOutputStream(rawSock.getOutputStream())
            val cnxn = readRawPacket(rawIn)
            if (cnxn.command == AdbPacket.A_CNXN) {
                writeRawPacket(rawOut, AdbPacket(AdbPacket.A_STLS, AdbPacket.A_STLS_VERSION, 0))
                val stlsReply = readRawPacket(rawIn)
                val tlsSocket = if (stlsReply.command == AdbPacket.A_STLS) {
                    upgradeTls(rawSock)
                } else {
                    null
                }
                tlsSocket?.use { ssl ->
                    val tlsIn = DataInputStream(ssl.inputStream)
                    val tlsOut = DataOutputStream(ssl.outputStream)
                    val banner = (
                        "device::ro.product.name=sweet;ro.product.model=M2101K6G;" +
                            "features=shell_v2,cmd\u0000"
                        ).toByteArray(Charsets.UTF_8)
                    writeRawPacket(
                        tlsOut,
                        AdbPacket(
                            AdbPacket.A_CNXN,
                            AdbPacket.A_VERSION_SKIP_CHECKSUM,
                            AdbPacket.DEFAULT_MAX_DATA,
                            banner
                        )
                    )
                    serveStreams(tlsIn, tlsOut)
                }
            }
        }
    }

    private fun upgradeTls(sock: Socket): SSLSocket? = try {
        val sslContext = AdbTlsSupport.createSslContext(serverIdentity) { chain ->
            !chain.isNullOrEmpty() && chain[0].publicKey in authorizedClientKeys
        }
        (sslContext.socketFactory.createSocket(sock, "127.0.0.1", sock.port, true) as SSLSocket)
            .apply {
                useClientMode = false
                needClientAuth = true
                enabledProtocols = arrayOf(AdbTlsSupport.TLS_PROTOCOL)
                startHandshake()
                soTimeout = 0
            }
    } catch (_: IOException) {
        null
    }

    private fun serveStreams(input: DataInputStream, output: DataOutputStream) {
        val syncStreams = ConcurrentHashMap<Int, SyncSessionHandler>()
        var nextRemoteId = 10
        while (true) {
            val pkt = try {
                readRawPacket(input)
            } catch (_: IOException) {
                break
            }
            when (pkt.command) {
                AdbPacket.A_OPEN -> {
                    val remoteId = ++nextRemoteId
                    val clientLocalId = pkt.arg0
                    val service = String(
                        pkt.payload,
                        0,
                        (pkt.payload.size - 1).coerceAtLeast(0),
                        Charsets.UTF_8
                    )
                    writeRawPacket(output, AdbPacket(AdbPacket.A_OKAY, remoteId, clientLocalId))
                    when {
                        service == "sync:" -> {
                            syncStreams[remoteId] = SyncSessionHandler(
                                fs = fs,
                                dropRecvAfterBytes = { dropRecvAfterBytes },
                                onDropConnection = { output.close() }
                            )
                        }

                        service.startsWith("shell,v2,raw:") -> {
                            handleShellV2(
                                cmd = service.removePrefix("shell,v2,raw:"),
                                remoteId = remoteId,
                                clientLocalId = clientLocalId,
                                output = output
                            )
                        }
                    }
                }

                AdbPacket.A_WRTE -> {
                    writeRawPacket(output, AdbPacket(AdbPacket.A_OKAY, pkt.arg1, pkt.arg0))
                    syncStreams[pkt.arg1]?.onBytes(pkt.payload) { reply ->
                        writeRawPacket(
                            output,
                            AdbPacket(AdbPacket.A_WRTE, pkt.arg1, pkt.arg0, reply)
                        )
                    }
                }

                AdbPacket.A_CLSE -> syncStreams.remove(pkt.arg1)
            }
        }
    }

    private fun handleShellV2(
        cmd: String,
        remoteId: Int,
        clientLocalId: Int,
        output: DataOutputStream
    ) {
        val (stdout, exitCode) = executeFakeShell(
            fs,
            cmd,
            failTailCommand,
            failDuCommand,
            corruptSha256Response
        )
        if (stdout.isNotEmpty()) {
            val pkt = ByteBuffer.allocate(5 + stdout.size).order(ByteOrder.LITTLE_ENDIAN)
                .put(1.toByte())
                .putInt(stdout.size)
                .put(stdout)
                .array()
            writeRawPacket(output, AdbPacket(AdbPacket.A_WRTE, remoteId, clientLocalId, pkt))
        }
        val exitPkt = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
            .put(3.toByte())
            .putInt(1)
            .put(exitCode.toByte())
            .array()
        writeRawPacket(output, AdbPacket(AdbPacket.A_WRTE, remoteId, clientLocalId, exitPkt))
        writeRawPacket(output, AdbPacket(AdbPacket.A_CLSE, remoteId, clientLocalId))
    }

    override fun close() {
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }
}

private class SyncSessionHandler(
    private val fs: FakeRemoteFilesystem,
    private val dropRecvAfterBytes: () -> Int?,
    private val onDropConnection: () -> Unit
) {
    private val buffer = ByteArrayOutputStream()

    fun onBytes(chunk: ByteArray, sendReply: (ByteArray) -> Unit) {
        buffer.write(chunk)
        val all = buffer.toByteArray()
        var cursor = 0
        while (cursor + 8 <= all.size) {
            val id = String(all, cursor, 4, Charsets.US_ASCII)
            val len = ByteBuffer.wrap(all, cursor + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (cursor + 8 + len > all.size) break
            val path = String(all, cursor + 8, len, Charsets.UTF_8)
            cursor += 8 + len
            when (id) {
                "STAT" -> {
                    val node = fs.stat(path)
                    if (node == null) {
                        sendReply(encodeStatPacket(0, 0, 0))
                    } else {
                        sendReply(encodeStatPacket(node.mode, node.bytes.size, node.mtime.toInt()))
                    }
                }

                "LIST" -> {
                    val out = ByteArrayOutputStream()
                    for ((name, node) in fs.list(path)) {
                        out.write(
                            encodeDentPacket(node.mode, node.bytes.size, node.mtime.toInt(), name)
                        )
                    }
                    out.write(encodeDentDonePacket())
                    sendReply(out.toByteArray())
                }

                "RECV" -> {
                    val node = fs.stat(path)
                    if (node == null) {
                        val msg = "No such file".toByteArray()
                        val fail = ByteBuffer.allocate(8 + msg.size).order(ByteOrder.LITTLE_ENDIAN)
                            .put("FAIL".toByteArray(Charsets.US_ASCII))
                            .putInt(msg.size)
                            .put(msg)
                            .array()
                        sendReply(fail)
                    } else {
                        streamRecvChunks(node.bytes, sendReply)
                    }
                }

                "QUIT" -> Unit
            }
        }
        val remaining = all.copyOfRange(cursor, all.size)
        buffer.reset()
        buffer.write(remaining)
    }

    private fun streamRecvChunks(bytes: ByteArray, sendReply: (ByteArray) -> Unit) {
        val dropLimit = dropRecvAfterBytes()
        var offset = 0
        val chunkSize = 32_768
        while (offset < bytes.size) {
            val slice = minOf(chunkSize, bytes.size - offset)
            val pkt = ByteBuffer.allocate(8 + slice).order(ByteOrder.LITTLE_ENDIAN)
                .put("DATA".toByteArray(Charsets.US_ASCII))
                .putInt(slice)
                .put(bytes, offset, slice)
                .array()
            sendReply(pkt)
            offset += slice
            if (dropLimit != null && offset >= dropLimit) {
                onDropConnection()
                return
            }
        }
        val done = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .put("DONE".toByteArray(Charsets.US_ASCII))
            .putInt(0)
            .array()
        sendReply(done)
    }
}

private class FakeSyncUsbHostBackend(
    private val trustedKeys: MutableSet<PublicKey>,
    private val fs: FakeRemoteFilesystem
) : UsbHostBackend {
    private val device = AdbUsbDeviceDescriptor(
        deviceName = "/dev/bus/usb/001/002",
        deviceId = 2,
        vendorId = 0x18D1,
        productId = 0x4EE7,
        serialNumber = "USB-SYNC-1",
        productName = "Pixel 4a",
        hasUsbPermission = true
    )

    override fun listDevices(): List<AdbUsbDeviceDescriptor> = listOf(device)
    override fun hasPermission(deviceName: String): Boolean = true
    override fun requestPermission(deviceName: String) = Unit

    override fun openAdbConnection(deviceName: String): UsbBulkConnection =
        FakeSyncUsbBulkConnection(device, trustedKeys, fs)

    override fun observeEvents(listener: UsbHostEventListener): Closeable = Closeable {}
    override fun close() = Unit
}

private class FakeSyncUsbBulkConnection(
    override val descriptor: AdbUsbDeviceDescriptor,
    private val trustedKeys: Set<PublicKey>,
    private val fs: FakeRemoteFilesystem
) : UsbBulkConnection {
    private val closed = AtomicBoolean(false)
    private val inboundPackets = LinkedBlockingDeque<ByteArray>()
    private val outStream = ByteArrayOutputStream()
    private val syncStreams = ConcurrentHashMap<Int, SyncSessionHandler>()
    private var expectedPayloadLen = -1
    private var pendingHeader: AdbPacket.DecodedHeader? = null
    private var authenticated = false
    private val token = ByteArray(20) { idx -> (idx + 1).toByte() }
    private var nextRemoteId = 20

    override val isClosed: Boolean get() = closed.get()

    override fun bulkIn(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (closed.get()) throw EOFException("closed")
        val next = if (timeoutMs > 0) {
            inboundPackets.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                ?: throw java.net.SocketTimeoutException("timeout")
        } else {
            inboundPackets.take()
        }
        val toCopy = minOf(length, next.size)
        next.copyInto(buffer, offset, 0, toCopy)
        if (toCopy < next.size) {
            // Keep simplicity: tests read exact header (24) then payload sizes.
            inboundPackets.addFirst(next.copyOfRange(toCopy, next.size))
        }
        return toCopy
    }

    @Synchronized
    override fun bulkOut(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (closed.get()) throw EOFException("closed")
        if (length == 0) return 0
        outStream.write(buffer, offset, length)
        while (drainNextPacket()) {
            // Drain all coalesced packets.
        }
        return length
    }

    private fun drainNextPacket(): Boolean {
        val raw = outStream.toByteArray()
        val hdr = pendingHeader
        var drained = false
        if (hdr == null) {
            if (raw.size >= AdbPacket.HEADER_BYTES) {
                val decoded = AdbPacket.decodeHeader(raw.copyOfRange(0, AdbPacket.HEADER_BYTES))
                outStream.reset()
                outStream.write(raw.copyOfRange(AdbPacket.HEADER_BYTES, raw.size))
                if (decoded.payloadLength == 0) {
                    handlePacket(
                        AdbPacket(decoded.command, decoded.arg0, decoded.arg1, ByteArray(0))
                    )
                } else {
                    pendingHeader = decoded
                    expectedPayloadLen = decoded.payloadLength
                }
                drained = true
            }
        } else if (raw.size >= expectedPayloadLen) {
            val payload = raw.copyOfRange(0, expectedPayloadLen)
            outStream.reset()
            outStream.write(raw.copyOfRange(expectedPayloadLen, raw.size))
            pendingHeader = null
            expectedPayloadLen = -1
            handlePacket(AdbPacket(hdr.command, hdr.arg0, hdr.arg1, payload))
            drained = true
        }
        return drained
    }

    private fun handlePacket(pkt: AdbPacket) {
        when (pkt.command) {
            AdbPacket.A_CNXN -> sendPacket(
                AdbPacket(AdbPacket.A_AUTH, AdbPacket.ADB_AUTH_TOKEN, 0, token)
            )

            AdbPacket.A_AUTH -> {
                if (!authenticated && trustedKeys.isNotEmpty()) {
                    authenticated = true
                    val banner = "device::ro.product.model=Pixel4a;features=shell_v2\u0000"
                        .toByteArray(Charsets.UTF_8)
                    sendPacket(
                        AdbPacket(
                            AdbPacket.A_CNXN,
                            AdbPacket.A_VERSION_SKIP_CHECKSUM,
                            AdbPacket.DEFAULT_MAX_DATA,
                            banner
                        )
                    )
                }
            }

            AdbPacket.A_OPEN -> handleOpenStream(pkt)

            AdbPacket.A_WRTE -> {
                sendPacket(AdbPacket(AdbPacket.A_OKAY, pkt.arg1, pkt.arg0))
                syncStreams[pkt.arg1]?.onBytes(pkt.payload) { reply ->
                    sendPacket(AdbPacket(AdbPacket.A_WRTE, pkt.arg1, pkt.arg0, reply))
                }
            }

            AdbPacket.A_CLSE -> syncStreams.remove(pkt.arg1)
        }
    }

    private fun handleOpenStream(pkt: AdbPacket) {
        val remoteId = ++nextRemoteId
        val service = String(pkt.payload, 0, (pkt.payload.size - 1).coerceAtLeast(0))
        sendPacket(AdbPacket(AdbPacket.A_OKAY, remoteId, pkt.arg0))
        if (service == "sync:") {
            syncStreams[remoteId] = SyncSessionHandler(
                fs = fs,
                dropRecvAfterBytes = { null },
                onDropConnection = { close() }
            )
        } else if (service.startsWith("shell,v2,raw:")) {
            val (stdout, exitCode) = executeFakeShell(
                fs,
                service.removePrefix("shell,v2,raw:"),
                failTail = false,
                failDu = false,
                corruptSha = false
            )
            if (stdout.isNotEmpty()) {
                val outPkt = ByteBuffer.allocate(5 + stdout.size)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .put(1.toByte())
                    .putInt(stdout.size)
                    .put(stdout)
                    .array()
                sendPacket(AdbPacket(AdbPacket.A_WRTE, remoteId, pkt.arg0, outPkt))
            }
            val exitPkt = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
                .put(3.toByte()).putInt(1).put(exitCode.toByte()).array()
            sendPacket(AdbPacket(AdbPacket.A_WRTE, remoteId, pkt.arg0, exitPkt))
            sendPacket(AdbPacket(AdbPacket.A_CLSE, remoteId, pkt.arg0))
        }
    }

    private fun sendPacket(packet: AdbPacket) {
        inboundPackets.offer(packet.encodeHeader(skipChecksum = true))
        if (packet.payload.isNotEmpty()) {
            inboundPackets.offer(packet.payload)
        }
    }

    override fun close() {
        closed.set(true)
    }
}

private fun executeFakeShell(
    fs: FakeRemoteFilesystem,
    cmd: String,
    failTail: Boolean,
    failDu: Boolean,
    corruptSha: Boolean
): Pair<ByteArray, Int> = when {
    cmd.startsWith("du -sk ") && !failDu -> {
        val path = unquoteShellArg(cmd.removePrefix("du -sk ").trim())
        val node = fs.stat(path)
        if (node == null) {
            ByteArray(0) to 1
        } else {
            val kib = (fs.totalBytesUnder(path) + 1_023L) / 1_024L
            "$kib\t$path\n".toByteArray(Charsets.UTF_8) to 0
        }
    }

    cmd.startsWith("sha256sum ") -> {
        val path = unquoteShellArg(cmd.removePrefix("sha256sum ").trim())
        val node = fs.stat(path)
        if (node == null) {
            ByteArray(0) to 1
        } else {
            val hash = if (corruptSha) "0".repeat(64) else sha256Hex(node.bytes)
            "$hash  $path\n".toByteArray(Charsets.UTF_8) to 0
        }
    }

    cmd.startsWith("tail -c +") && !failTail -> {
        val rest = cmd.removePrefix("tail -c +")
        val spaceIdx = rest.indexOf(' ')
        val oneBasedStart = rest.substring(0, spaceIdx).toInt()
        val path = unquoteShellArg(rest.substring(spaceIdx + 1).trim())
        val node = fs.stat(path)
        if (node == null) {
            ByteArray(0) to 1
        } else {
            val zeroBased = (oneBasedStart - 1).coerceIn(0, node.bytes.size)
            node.bytes.copyOfRange(zeroBased, node.bytes.size) to 0
        }
    }

    else -> ByteArray(0) to 1
}

private fun unquoteShellArg(quoted: String): String {
    val trimmed = quoted.trim()
    return if (trimmed.startsWith("'") && trimmed.endsWith("'") && trimmed.length >= 2) {
        trimmed.substring(1, trimmed.length - 1).replace("'\"'\"'", "'")
    } else {
        trimmed
    }
}

private fun encodeStatPacket(mode: Int, size: Int, mtime: Int): ByteArray =
    ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        .put("STAT".toByteArray(Charsets.US_ASCII))
        .putInt(mode)
        .putInt(size)
        .putInt(mtime)
        .array()

private fun encodeDentPacket(mode: Int, size: Int, mtime: Int, name: String): ByteArray {
    val nameBytes = name.toByteArray(Charsets.UTF_8)
    return ByteBuffer.allocate(20 + nameBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        .put("DENT".toByteArray(Charsets.US_ASCII))
        .putInt(mode)
        .putInt(size)
        .putInt(mtime)
        .putInt(nameBytes.size)
        .put(nameBytes)
        .array()
}

private fun encodeDentDonePacket(): ByteArray =
    ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        .put("DONE".toByteArray(Charsets.US_ASCII))
        .putInt(0)
        .putInt(0)
        .putInt(0)
        .putInt(0)
        .array()

private fun sha256Hex(bytes: ByteArray): String =
    AdbSyncWireCodec.toLowerHex(MessageDigest.getInstance("SHA-256").digest(bytes))

private fun readRawPacket(input: DataInputStream): AdbPacket {
    val hdrBytes = ByteArray(AdbPacket.HEADER_BYTES)
    input.readFully(hdrBytes)
    val hdr = AdbPacket.decodeHeader(hdrBytes)
    val payload = ByteArray(hdr.payloadLength).also {
        if (hdr.payloadLength > 0) input.readFully(it)
    }
    return AdbPacket(hdr.command, hdr.arg0, hdr.arg1, payload)
}

private fun writeRawPacket(output: DataOutputStream, packet: AdbPacket) {
    synchronized(output) {
        output.write(packet.encodeHeader(skipChecksum = true))
        if (packet.payload.isNotEmpty()) output.write(packet.payload)
        output.flush()
    }
}

private class StaticReadAdbStream(bytes: ByteArray) : AdbByteStream {
    override val service: String = "sync:"
    override val inputStream: InputStream = ByteArrayInputStream(bytes)
    override val outputStream: OutputStream = ByteArrayOutputStream()
    override val isClosed: Boolean = false
    override fun close() = Unit
}

private class BlockingChunkThenHangAdbStream(
    override val service: String,
    initialBytes: ByteArray,
    private val onAfterInitialRead: () -> Unit,
    private val onClose: () -> Unit
) : AdbByteStream {
    private val closedFlag = AtomicBoolean(false)
    private val closeGate = CountDownLatch(1)
    private var cursor = 0
    private var notified = false

    override val isClosed: Boolean get() = closedFlag.get()
    override val outputStream: OutputStream = ByteArrayOutputStream()
    override val inputStream: InputStream = object : InputStream() {
        override fun read(): Int {
            val single = ByteArray(1)
            val n = read(single, 0, 1)
            return if (n <= 0) -1 else (single[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (cursor < initialBytes.size) {
                val n = minOf(len, initialBytes.size - cursor)
                initialBytes.copyInto(b, off, cursor, cursor + n)
                cursor += n
                return n
            }
            if (!notified) {
                notified = true
                onAfterInitialRead()
            }
            closeGate.await()
            return -1
        }
    }

    override fun close() {
        if (closedFlag.compareAndSet(false, true)) {
            onClose()
            closeGate.countDown()
        }
    }
}

private class FakeSyncNsdBackend : NsdBackend {
    override fun startDiscovery(
        serviceType: AdbServiceType,
        listener: NsdDiscoveryListener
    ): Closeable = Closeable {}
}
