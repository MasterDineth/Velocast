package com.mastersoft.velocast.launcher.shizuku

import com.mastersoft.velocast.protocol.AuthMode
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.server.AndroidServerClock
import com.mastersoft.velocast.server.AndroidSessionEnvironment
import com.mastersoft.velocast.server.BitrateMode
import com.mastersoft.velocast.server.LogLevel
import com.mastersoft.velocast.server.Logger
import com.mastersoft.velocast.server.ServerAcceptor
import com.mastersoft.velocast.server.ServerArgs
import com.mastersoft.velocast.server.ServerClock
import com.mastersoft.velocast.server.ServerRunner
import com.mastersoft.velocast.server.SessionEnvironment
import com.mastersoft.velocast.server.TcpPeerSocket
import com.mastersoft.velocast.server.platform.VirtualDisplayBridge
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Context-free runtime backing [ServerUserService] inside Shizuku's privileged shell process.
 *
 * Receives `PAIRING_SECRET` strictly via Binder memory (zeroized immediately after
 * [HkdfAuthenticator] creation, never passed in argv) and uses no `Application` `Context`,
 * `registerReceiver`, or `ContentResolver`.
 */
class ServerUserServiceRuntime(
    private val clockFactory: () -> ServerClock = { AndroidServerClock() },
    private val environmentFactory: (ServerClock, Logger, BitrateMode) -> SessionEnvironment =
        { clock, logger, bitrateMode ->
            AndroidSessionEnvironment(
                clock = clock,
                logger = logger,
                bitrateMode = bitrateMode
            )
        },
    private val acceptorFactory: ((InetAddress, Int, Logger) -> ServerAcceptor)? = null,
    private val bypassHiddenApis: (Logger) -> Unit = { logger ->
        VirtualDisplayBridge.bypassHiddenApis(logger)
    },
    private val pidProvider: () -> Int = { Process.myPidCompat() },
    private val uidProvider: () -> Int = { Process.myUidCompat() },
    private val exitHandler: () -> Unit = { System.exit(0) },
    private val readyTimeoutMs: Long = DEFAULT_READY_TIMEOUT_MS
) {
    private val lifecycleLock = Any()
    private var activeServer: ActiveServer? = null

    fun startServer(
        bindAddress: String,
        port: Int,
        pairingSecret: ByteArray?,
        logLevelOrdinal: Int,
        bitrateModeOrdinal: Int,
        sendBufferBytes: Int
    ): Int {
        val secretCopy = pairingSecret?.copyOf()
        try {
            require(secretCopy != null && secretCopy.size == ProtocolV2.SECRET_SIZE) {
                "PAIRING_SECRET must be ${ProtocolV2.SECRET_SIZE} bytes"
            }
            val logLevel = LogLevel.entries.getOrElse(logLevelOrdinal) { LogLevel.INFO }
            val bitrateMode = BitrateMode.entries.getOrElse(bitrateModeOrdinal) {
                BitrateMode.DEFAULT
            }
            val parsedArgs = ServerArgs.parse(
                arrayOf(
                    "--bind",
                    bindAddress,
                    "--port",
                    port.toString(),
                    "--auth-mode",
                    "pairing",
                    "--log-level",
                    logLevel.name,
                    "--bitrate-mode",
                    bitrateMode.wireName,
                    "--send-buffer-bytes",
                    sendBufferBytes.toString()
                )
            )

            stopServer()

            val logger = Logger(minLevel = parsedArgs.logLevel)
            logger.redactor.registerSecret(secretCopy)
            val authenticator = HkdfAuthenticator(secretCopy, AuthMode.PAIRING_SECRET)
            return launchRunner(parsedArgs, authenticator, logger)
        } finally {
            pairingSecret?.fill(0)
            secretCopy?.fill(0)
        }
    }

    private fun launchRunner(
        args: ServerArgs,
        authenticator: HkdfAuthenticator,
        logger: Logger
    ): Int {
        bypassHiddenApis(logger)

        val clock = clockFactory()
        val environment = environmentFactory(clock, logger, args.bitrateMode)
        val readyLatch = CountDownLatch(1)
        val readyPort = AtomicReference<Int?>(null)
        val startupError = AtomicReference<Throwable?>(null)
        val resolvedAcceptorFactory = acceptorFactory ?: { addr, p, log ->
            TcpServerAcceptorFactory.create(addr, p, log, args.sendBufferBytes)
        }
        val stdoutCapture =
            PrintStream(ByteArrayOutputStream(), true, StandardCharsets.UTF_8.name())

        val runner = ServerRunner(
            args = args,
            authenticator = authenticator,
            environment = environment,
            clock = clock,
            logger = logger,
            stdout = stdoutCapture,
            acceptorFactory = resolvedAcceptorFactory,
            onReady = { boundPort ->
                readyPort.set(boundPort)
                readyLatch.countDown()
            }
        )

        val thread = createServerThread(runner, logger, readyLatch, startupError)
        synchronized(lifecycleLock) {
            activeServer = ActiveServer(
                runner = runner,
                authenticator = authenticator,
                logger = logger,
                thread = thread
            )
        }
        thread.start()

        val signalled = readyLatch.await(readyTimeoutMs, TimeUnit.MILLISECONDS)
        val failure = startupError.get()
        val boundPort = readyPort.get()
        if (!isStartupHealthy(signalled, failure, boundPort)) {
            stopServer()
            val message = failure?.message ?: "ServerUserService timed out waiting for READY"
            throw IllegalStateException(message, failure)
        }
        return checkNotNull(boundPort)
    }

    private fun createServerThread(
        runner: ServerRunner,
        logger: Logger,
        readyLatch: CountDownLatch,
        startupError: AtomicReference<Throwable?>
    ): Thread = Thread(
        {
            try {
                runner.run()
            } catch (e: IOException) {
                startupError.compareAndSet(null, e)
                logger.error(TAG, "Shizuku server runner I/O failure", e)
            } catch (e: IllegalStateException) {
                startupError.compareAndSet(null, e)
                logger.error(TAG, "Shizuku server runner illegal state", e)
            } catch (e: SecurityException) {
                startupError.compareAndSet(null, e)
                logger.error(TAG, "Shizuku server runner security failure", e)
            } finally {
                readyLatch.countDown()
            }
        },
        SERVER_THREAD_NAME
    ).apply {
        isDaemon = true
    }

    private fun isStartupHealthy(
        signalled: Boolean,
        failure: Throwable?,
        boundPort: Int?
    ): Boolean = signalled && failure == null && boundPort != null && boundPort > 0

    fun stopServer() {
        val current = synchronized(lifecycleLock) {
            activeServer.also { activeServer = null }
        } ?: return

        current.runner.close()
        try {
            current.thread.join(STOP_JOIN_TIMEOUT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        current.authenticator.close()
        current.logger.close()
    }

    fun isServerRunning(): Boolean = synchronized(lifecycleLock) {
        activeServer?.runner?.isRunning == true
    }

    fun queryStatusLine(): String = synchronized(lifecycleLock) {
        val runner = activeServer?.runner
        val port = runner?.boundPort
        if (runner == null || !runner.isRunning || port == null) {
            STATUS_STOPPED
        } else {
            val activeFlag = if (runner.hasActiveSession) 1 else 0
            "RUNNING port=$port method=$METHOD_SHIZUKU active=$activeFlag pid=${pidProvider()}"
        }
    }

    fun getPid(): Int = pidProvider()

    fun getUid(): Int = uidProvider()

    fun destroy() {
        stopServer()
        exitHandler()
    }

    private data class ActiveServer(
        val runner: ServerRunner,
        val authenticator: HkdfAuthenticator,
        val logger: Logger,
        val thread: Thread
    )

    private object TcpServerAcceptorFactory {
        fun create(
            address: InetAddress,
            port: Int,
            logger: Logger,
            sendBufferBytes: Int
        ): ServerAcceptor = com.mastersoft.velocast.server.TcpServerAcceptor(
            bindAddress = address,
            port = port,
            logger = logger,
            sendBufferBytes = sendBufferBytes
        )
    }

    private object Process {
        fun myPidCompat(): Int = android.system.Os.getpid()

        fun myUidCompat(): Int = android.system.Os.getuid()
    }

    companion object {
        private const val TAG = "ServerUserService"
        private const val SERVER_THREAD_NAME = "velocast-shizuku-server"
        private const val METHOD_SHIZUKU = "shizuku"
        private const val STATUS_STOPPED = "STOPPED"
        private const val DEFAULT_READY_TIMEOUT_MS = 10_000L
        private const val STOP_JOIN_TIMEOUT_MS = 2_000L
    }
}
