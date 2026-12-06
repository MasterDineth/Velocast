package com.mastersoft.velocast.server

import com.mastersoft.velocast.protocol.ControlPacket
import com.mastersoft.velocast.protocol.ControlReader
import com.mastersoft.velocast.protocol.ControlWriter
import com.mastersoft.velocast.protocol.DeviceInfo
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.FrameHeader
import com.mastersoft.velocast.protocol.FrameReader
import com.mastersoft.velocast.protocol.FrameWriter
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.KeyCodes
import com.mastersoft.velocast.protocol.LaunchMode
import com.mastersoft.velocast.protocol.MessageType
import com.mastersoft.velocast.protocol.Phase
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.server.platform.ClipboardBackend
import com.mastersoft.velocast.server.platform.DeviceStateController
import com.mastersoft.velocast.server.platform.KeepAwakeController
import com.mastersoft.velocast.server.platform.KeyguardBackend
import com.mastersoft.velocast.server.platform.SavedDeviceState
import com.mastersoft.velocast.server.platform.ServerCapabilities
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class FakeServerClock(initialMillis: Long = 1_000L) : ServerClock {
    private val monoMs = AtomicLong(initialMillis)
    private val uptimeMs = AtomicLong(initialMillis)
    private val wallMs = AtomicLong(1_700_000_000_000L + initialMillis)

    fun advanceBy(millis: Long) {
        monoMs.addAndGet(millis)
        uptimeMs.addAndGet(millis)
        wallMs.addAndGet(millis)
    }

    override fun monotonicMillis(): Long = monoMs.get()
    override fun monotonicMicros(): Long = monoMs.get() * 1_000L
    override fun uptimeMillis(): Long = uptimeMs.get()
    override fun wallTimeMillis(): Long = wallMs.get()
}

class FakeHandshakeTimer : HandshakeTimer {
    data class Entry(
        val delayMs: Long,
        val onTimeout: () -> Unit,
        @Volatile var cancelled: Boolean = false,
        @Volatile var fired: Boolean = false
    )

    val entries = CopyOnWriteArrayList<Entry>()

    override fun schedule(delayMs: Long, onTimeout: () -> Unit): AutoCloseable {
        val entry = Entry(delayMs, onTimeout)
        entries.add(entry)
        return AutoCloseable { entry.cancelled = true }
    }

    fun fireLatest() {
        val target = entries.lastOrNull { !it.cancelled && !it.fired } ?: return
        target.fired = true
        target.onTimeout()
    }

    fun fireAllActive() {
        for (entry in entries) {
            if (!entry.cancelled && !entry.fired) {
                entry.fired = true
                entry.onTimeout()
            }
        }
    }
}

class InMemoryPipeStream : AutoCloseable {
    private val lock = ReentrantLock()
    private val notEmpty = lock.newCondition()
    private val buffer = ArrayDeque<Byte>()

    @Volatile
    var closed = false
        private set

    @Volatile
    var readTimeoutMs: Int = 0

    @Volatile
    var totalBytesRead: Long = 0L
        private set

    val input: InputStream = object : InputStream() {
        override fun read(): Int {
            val single = ByteArray(1)
            val n = read(single, 0, 1)
            return if (n <= 0) -1 else single[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            var bytesRead = 0
            if (len > 0) {
                lock.withLock {
                    val deadlineNs = if (readTimeoutMs > 0) {
                        System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(readTimeoutMs.toLong())
                    } else {
                        0L
                    }
                    while (buffer.isEmpty() && !closed) {
                        if (readTimeoutMs > 0) {
                            val remainingNs = deadlineNs - System.nanoTime()
                            if (remainingNs <= 0L) {
                                throw SocketTimeoutException("Pipe read timed out")
                            }
                            notEmpty.awaitNanos(remainingNs)
                        } else {
                            notEmpty.await()
                        }
                    }
                    if (buffer.isEmpty() && closed) {
                        bytesRead = -1
                    } else {
                        val count = minOf(len, buffer.size)
                        for (i in 0 until count) {
                            b[off + i] = buffer.removeFirst()
                        }
                        totalBytesRead += count
                        bytesRead = count
                    }
                }
            }
            return bytesRead
        }
    }

    val output: OutputStream = object : OutputStream() {
        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            lock.withLock {
                if (closed) throw IOException("Pipe closed")
                for (i in 0 until len) {
                    buffer.addLast(b[off + i])
                }
                notEmpty.signalAll()
            }
        }
    }

    override fun close() {
        lock.withLock {
            closed = true
            notEmpty.signalAll()
        }
    }
}

class FakePeerSocket(
    override val remoteAddress: InetAddress = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 2))
) : PeerSocket {
    private val clientToServer = InMemoryPipeStream()
    private val serverToClient = InMemoryPipeStream()

    @Volatile
    private var closedFlag = false

    val clientOut: OutputStream get() = clientToServer.output
    val clientIn: InputStream get() = serverToClient.input
    val serverBytesRead: Long get() = clientToServer.totalBytesRead

    override val inputStream: InputStream get() = clientToServer.input
    override val outputStream: OutputStream get() = serverToClient.output
    override val isClosed: Boolean get() = closedFlag

    override fun setSoTimeout(timeoutMs: Int) {
        clientToServer.readTimeoutMs = timeoutMs
    }

    fun closeClientOutput() {
        clientToServer.close()
    }

    override fun close() {
        closedFlag = true
        clientToServer.close()
        serverToClient.close()
    }
}

class FakeServerAcceptor(override val localPort: Int = 27183) : ServerAcceptor {
    private val lock = ReentrantLock()
    private val hasSocket = lock.newCondition()
    private val pending = ArrayDeque<PeerSocket>()

    @Volatile
    private var closedFlag = false

    override val isClosed: Boolean get() = closedFlag

    fun enqueue(socket: PeerSocket) {
        lock.withLock {
            pending.addLast(socket)
            hasSocket.signalAll()
        }
    }

    override fun accept(): PeerSocket {
        lock.withLock {
            while (pending.isEmpty() && !closedFlag) {
                hasSocket.await()
            }
            if (closedFlag) throw IOException("Acceptor closed")
            return pending.removeFirst()
        }
    }

    override fun close() {
        lock.withLock {
            closedFlag = true
            hasSocket.signalAll()
        }
    }
}

class FakeInjectorSink : InjectorSink {
    data class TouchCall(
        val downTimeMs: Long,
        val eventTimeMs: Long,
        val action: Int,
        val pointerCount: Int,
        val idsSnapshot: IntArray,
        val xSnapshot: FloatArray,
        val ySnapshot: FloatArray,
        val idsArrayRef: IntArray,
        val xArrayRef: FloatArray,
        val yArrayRef: FloatArray
    )

    data class KeyCall(
        val downTimeMs: Long,
        val eventTimeMs: Long,
        val action: Int,
        val keyCode: Int,
        val metaState: Int = 0
    )

    val touchCalls = CopyOnWriteArrayList<TouchCall>()
    val keyCalls = CopyOnWriteArrayList<KeyCall>()
    val actions = CopyOnWriteArrayList<String>()

    @Volatile
    var denyWakeKey: Boolean = false

    @Volatile
    var onKeyUp: ((Int) -> Unit)? = null

    override fun injectTouch(
        downTimeMs: Long,
        eventTimeMs: Long,
        action: Int,
        pointerCount: Int,
        pointerIds: IntArray,
        xCoords: FloatArray,
        yCoords: FloatArray
    ) {
        touchCalls.add(
            TouchCall(
                downTimeMs = downTimeMs,
                eventTimeMs = eventTimeMs,
                action = action,
                pointerCount = pointerCount,
                idsSnapshot = pointerIds.copyOf(pointerCount),
                xSnapshot = xCoords.copyOf(pointerCount),
                ySnapshot = yCoords.copyOf(pointerCount),
                idsArrayRef = pointerIds,
                xArrayRef = xCoords,
                yArrayRef = yCoords
            )
        )
    }

    override fun injectKey(downTimeMs: Long, eventTimeMs: Long, action: Int, keyCode: Int) {
        injectKey(downTimeMs, eventTimeMs, action, keyCode, metaState = 0)
    }

    override fun injectKey(
        downTimeMs: Long,
        eventTimeMs: Long,
        action: Int,
        keyCode: Int,
        metaState: Int
    ) {
        if (denyWakeKey && keyCode == KeyCodes.WAKEUP) {
            throw InjectionDeniedException("Wake key injection denied")
        }
        keyCalls.add(KeyCall(downTimeMs, eventTimeMs, action, keyCode, metaState))
        if (action == android.view.KeyEvent.ACTION_UP) {
            onKeyUp?.invoke(keyCode)
        }
    }

    override fun expandNotificationShade() {
        actions.add("EXPAND_SHADE")
    }

    override fun collapseNotificationShade() {
        actions.add("COLLAPSE_SHADE")
    }

    override fun toggleScreenRotation() {
        actions.add("ROTATE")
    }
}

class FakeMediaPipeline(
    private val concurrentCounter: AtomicInteger,
    private val maxConcurrentCounter: AtomicInteger
) : MediaPipeline {
    val startCount = AtomicInteger(0)
    val pauseCount = AtomicInteger(0)
    val resumeCount = AtomicInteger(0)
    val keyframeReqCount = AtomicInteger(0)
    val reconfigures = CopyOnWriteArrayList<Triple<Int, Int, Float>>()
    private val closedFlag = AtomicBoolean(false)

    @Volatile
    var onBeforeClose: (() -> Unit)? = null

    val closed: Boolean
        get() = closedFlag.get()

    override fun start() {
        startCount.incrementAndGet()
        val now = concurrentCounter.incrementAndGet()
        while (true) {
            val prev = maxConcurrentCounter.get()
            if (now <= prev || maxConcurrentCounter.compareAndSet(prev, now)) break
        }
    }

    override fun pause() {
        pauseCount.incrementAndGet()
    }

    override fun resume() {
        resumeCount.incrementAndGet()
    }

    override fun requestKeyframe() {
        keyframeReqCount.incrementAndGet()
    }

    override fun reconfigure(bitrateBps: Int, fps: Int, scale: Float) {
        reconfigures.add(Triple(bitrateBps, fps, scale))
    }

    override fun close() {
        if (closedFlag.compareAndSet(false, true)) {
            onBeforeClose?.invoke()
            if (startCount.get() > 0) {
                concurrentCounter.decrementAndGet()
            }
        }
    }
}

class FakeSessionEnvironment(
    private val clock: ServerClock,
    private val logger: Logger,
    override val capabilities: Int = 0
) : SessionEnvironment {
    val deviceInfoQueries = AtomicInteger(0)
    val injectorCreations = AtomicInteger(0)
    val pipelineCreations = AtomicInteger(0)
    val concurrentPipelines = AtomicInteger(0)
    val maxConcurrentPipelines = AtomicInteger(0)

    val sink = FakeInjectorSink()
    val createdPipelines = CopyOnWriteArrayList<FakeMediaPipeline>()
    val createdInjectors = CopyOnWriteArrayList<InputInjector>()
    val createdControllers = CopyOnWriteArrayList<FakeDeviceStateController>()
    val createdKeepAwakes = CopyOnWriteArrayList<FakeKeepAwakeController>()
    val createdKeyguards = CopyOnWriteArrayList<FakeKeyguardBackend>()
    val createdClipboards = CopyOnWriteArrayList<FakeClipboardBackend>()
    val createdGuardians = CopyOnWriteArrayList<FakeCleanUpGuardian>()
    val wakePollSleeps = CopyOnWriteArrayList<Long>()
    var initialDisplayPowerOn: Boolean = true
    var initialScreenInteractive: Boolean = true
    var wakeKeyWakesScreen: Boolean = true
    var initialKeyguardLocked: Boolean = false
    var stayOnFallbackBaseline: Int? = null
    var displayPowerSupported: Boolean = false
    var rotationWatcherSupported: Boolean = false
    var clipboardSupported: Boolean = true
    var simulatedRotationCallback: (() -> Unit)? = null

    init {
        sink.onKeyUp = { keyCode ->
            if (keyCode == KeyCodes.WAKEUP && wakeKeyWakesScreen) {
                createdControllers.lastOrNull()?.screenInteractive = true
            }
        }
    }

    val sampleDeviceInfo = DeviceInfo(
        sdkInt = 35,
        launchMode = LaunchMode.SHELL,
        display = DisplayGeometry(1080, 2400, 0),
        manufacturer = "Acme",
        model = "RescuePhone"
    )

    override fun queryDeviceInfo(): DeviceInfo {
        deviceInfoQueries.incrementAndGet()
        return sampleDeviceInfo
    }

    override fun createInjector(display: DisplayGeometry): InputInjector {
        injectorCreations.incrementAndGet()
        return InputInjector(display.width, display.height, sink, clock, logger).also {
            createdInjectors.add(it)
        }
    }

    override fun createMediaPipeline(
        display: DisplayGeometry,
        sink: SessionFrameSink,
        negotiatedFeatures: Int,
        onGeometryChanged: (DisplayGeometry) -> Unit
    ): MediaPipeline {
        pipelineCreations.incrementAndGet()
        return FakeMediaPipeline(concurrentPipelines, maxConcurrentPipelines).also {
            createdPipelines.add(it)
        }
    }

    override fun createStateController(): DeviceStateController = FakeDeviceStateController(
        initialState = SavedDeviceState(
            accelerometerRotation = 1,
            userRotation = 0,
            displayPowerOn = initialDisplayPowerOn
        ),
        displayPowerSupported = displayPowerSupported,
        initialInteractive = initialScreenInteractive
    ).also { createdControllers.add(it) }

    override fun createKeepAwakeController(): KeepAwakeController = FakeKeepAwakeController(
        fallbackStayOnBaseline = stayOnFallbackBaseline
    ).also { createdKeepAwakes.add(it) }

    override fun createKeyguardBackend(): KeyguardBackend = FakeKeyguardBackend(
        initialLocked = initialKeyguardLocked
    ).also { createdKeyguards.add(it) }

    override fun sleepWakePoll(millis: Long) {
        wakePollSleeps.add(millis)
        (clock as? FakeServerClock)?.advanceBy(millis)
    }

    override fun createClipboardBackend(): ClipboardBackend =
        FakeClipboardBackend(clipboardSupported).also { createdClipboards.add(it) }

    override fun startCleanUpGuardian(
        state: SavedDeviceState,
        restoreDisplayPower: Boolean
    ): CleanUpGuardian = FakeCleanUpGuardian(state, restoreDisplayPower).also {
        createdGuardians.add(it)
    }

    override fun registerRotationWatcher(onRotationChanged: () -> Unit): Closeable? {
        if (!rotationWatcherSupported) return null
        simulatedRotationCallback = onRotationChanged
        return Closeable { simulatedRotationCallback = null }
    }

    override fun probeCapabilities(
        injector: InputInjector,
        hasRotationWatcher: Boolean
    ): ServerCapabilities = ServerCapabilities(
        inputInjection = injector.hasInputInjection,
        rotationWatcher = hasRotationWatcher,
        displayPowerControl = displayPowerSupported,
        notificationShade = injector.hasNotificationShade,
        wake = injector.hasWakeKeyInjection,
        clipboard = clipboardSupported
    )
}

class FakeClipboardBackend(override val isSupported: Boolean = true) : ClipboardBackend {
    var currentText: String? = null
    val writtenTexts = CopyOnWriteArrayList<String>()
    var allowSet: Boolean = true
    var supportsListener: Boolean = true
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    var listenerRegisteredCount: Int = 0
        private set
    var listenerClosedCount: Int = 0
        private set

    override fun getText(): String? = if (isSupported) currentText else null

    override fun setText(text: String): Boolean {
        if (!isSupported || !allowSet) return false
        currentText = text
        writtenTexts.add(text)
        return true
    }

    override fun addPrimaryClipChangedListener(onChanged: () -> Unit): Closeable? {
        if (!isSupported || !supportsListener) return null
        listenerRegisteredCount += 1
        listeners.add(onChanged)
        return Closeable {
            if (listeners.remove(onChanged)) {
                listenerClosedCount += 1
            }
        }
    }

    fun simulateHostClipboardChange(newText: String) {
        currentText = newText
        for (listener in listeners) {
            listener()
        }
    }
}

class FakeDeviceStateController(
    val initialState: SavedDeviceState,
    override val displayPowerSupported: Boolean,
    initialInteractive: Boolean = true
) : DeviceStateController {
    val restoredStates = CopyOnWriteArrayList<SavedDeviceState>()
    val powerChanges = CopyOnWriteArrayList<Boolean>()
    var allowSetPower: Boolean = true

    @Volatile
    private var wokenDuringSession: Boolean = false

    @Volatile
    private var backingInteractive: Boolean = initialInteractive

    var screenInteractive: Boolean
        get() = backingInteractive
        set(value) {
            if (!backingInteractive && value) {
                wokenDuringSession = true
            }
            backingInteractive = value
        }

    @Volatile
    var currentPanelPowerOn: Boolean = initialState.displayPowerOn

    override fun isScreenInteractive(): Boolean = screenInteractive

    override fun captureState(): SavedDeviceState = initialState.copy(
        displayPowerOn = initialState.displayPowerOn || wokenDuringSession
    )

    override fun restoreState(state: SavedDeviceState) {
        restoredStates.add(state)
        currentPanelPowerOn = state.displayPowerOn || screenInteractive
    }

    override fun setDisplayPowerOn(on: Boolean): Boolean {
        if (!displayPowerSupported || !allowSetPower) return false
        currentPanelPowerOn = on
        powerChanges.add(on)
        return true
    }
}

class FakeKeepAwakeController(override val fallbackStayOnBaseline: Int? = null) :
    KeepAwakeController {
    val acquireCount = AtomicInteger(0)
    val releaseCount = AtomicInteger(0)
    val closeCount = AtomicInteger(0)
    var allowAcquire: Boolean = true

    @Volatile
    override var isActive: Boolean = false
        private set

    override fun acquire(): Boolean {
        if (!allowAcquire) return false
        acquireCount.incrementAndGet()
        isActive = true
        return true
    }

    override fun release() {
        if (isActive) {
            releaseCount.incrementAndGet()
            isActive = false
        }
    }

    override fun close() {
        closeCount.incrementAndGet()
        super.close()
    }
}

class FakeKeyguardBackend(initialLocked: Boolean = false) : KeyguardBackend {
    override var isSupported: Boolean = true

    @Volatile
    var locked: Boolean = initialLocked

    override fun isKeyguardLocked(): Boolean = locked
}

class FakeCleanUpGuardian(val recordedState: SavedDeviceState, val restoreDisplayPower: Boolean) :
    CleanUpGuardian {
    val disarmed = AtomicBoolean(false)
    val closed = AtomicBoolean(false)

    override fun disarm() {
        disarmed.set(true)
    }

    override fun close() {
        closed.set(true)
    }
}

internal object TestClientDriver {
    val DEFAULT_SECRET: ByteArray = ByteArray(32) { (it + 1).toByte() }
    val CLIENT_NONCE: ByteArray = ByteArray(16) { (0xA0 + it).toByte() }

    fun authenticate(
        socket: FakePeerSocket,
        secret: ByteArray = DEFAULT_SECRET,
        features: Int = Features.SECURE_CHANNEL
    ): Pair<ControlWriter, FrameReader> {
        val cw = ControlWriter(socket.clientOut)
        val fr = FrameReader(socket.clientIn)
        val client = com.mastersoft.velocast.protocol.ClientHandshake(
            HkdfAuthenticator(secret),
            features or Features.SECURE_CHANNEL,
            CLIENT_NONCE
        )
        cw.writePayload(client.hello())
        socket.clientOut.flush()

        val h = FrameHeader()
        check(fr.readHeader(h)) { "Expected SERVER_HELLO" }
        fr.readPayload(h)
        check(h.type == MessageType.SERVER_HELLO) { "Expected SERVER_HELLO, got ${h.type}" }

        cw.writePayload(client.onServerHello(fr.payload, 0, h.length))
        socket.clientOut.flush()

        check(fr.readHeader(h)) { "Expected server AUTH_PROOF" }
        fr.readPayload(h)
        check(h.type == MessageType.AUTH_PROOF) { "Expected AUTH_PROOF, got ${h.type}" }
        client.onServerProof(fr.payload, 0, h.length)

        val keys = checkNotNull(client.deriveSessionKeys()) { "Expected derived session keys" }
        try {
            cw.cipher = keys.newClientOutboundCipher()
            fr.cipher = keys.newClientInboundCipher()
        } finally {
            keys.close()
        }
        cw.phase = Phase.SESSION
        fr.phase = Phase.SESSION

        check(fr.readHeader(h)) { "Expected DEVICE_INFO" }
        fr.readPayload(h)
        check(h.type == MessageType.DEVICE_INFO) { "Expected DEVICE_INFO, got ${h.type}" }

        drainInitialStatuses(fr, h)
        return Pair(cw, fr)
    }

    fun drainInitialStatuses(fr: FrameReader, h: FrameHeader = FrameHeader()) {
        check(fr.readHeader(h)) { "Expected capability STATUS" }
        fr.readPayload(h)
        check(h.type == MessageType.STATUS) { "Expected STATUS, got ${h.type}" }
        val initialStatus = Status.decode(fr.payload, 0, h.length)
        check(initialStatus.kind == StatusKind.DISPLAY_POWER) {
            "Expected initial DISPLAY_POWER status, got ${initialStatus.kind}"
        }
        val detail = initialStatus.detail
        if (detail.contains("input_injection=0")) drainDegraded(fr, h)
        if (detail.contains("rotation_watcher=0")) drainDegraded(fr, h)
        if (detail.contains("display_power=0")) drainDegraded(fr, h)
        if (detail.contains("notification_shade=0")) drainDegraded(fr, h)
        if (detail.contains("wake=0")) drainDegraded(fr, h)
        if (detail.contains("clipboard=0")) drainDegraded(fr, h)
    }

    private fun drainDegraded(fr: FrameReader, h: FrameHeader) {
        check(fr.readHeader(h)) { "Expected DEGRADED STATUS" }
        fr.readPayload(h)
        check(h.type == MessageType.STATUS) { "Expected STATUS, got ${h.type}" }
        val st = Status.decode(fr.payload, 0, h.length)
        check(st.kind == StatusKind.DEGRADED) { "Expected DEGRADED, got ${st.kind}" }
    }

    fun expectFatalError(fr: FrameReader): ErrorCode {
        val h = FrameHeader()
        check(fr.readHeader(h)) { "Expected ERROR frame" }
        fr.readPayload(h)
        check(h.type == MessageType.ERROR) { "Expected ERROR, got ${h.type}" }
        val err = com.mastersoft.velocast.protocol.ErrorMessage.decode(fr.payload, 0, h.length)
        check(err.fatal) { "Expected fatal ERROR" }
        return err.code
    }

    fun ip(lastOctet: Int): InetAddress =
        InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, lastOctet.toByte()))
}
