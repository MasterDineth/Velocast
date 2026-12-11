package com.mastersoft.velocast.server

import android.os.Build
import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.DeviceInfo
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.LaunchMode
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.server.platform.AndroidDeviceStateController
import com.mastersoft.velocast.server.platform.AndroidKeepAwakeController
import com.mastersoft.velocast.server.platform.AudioCaptureFactory
import com.mastersoft.velocast.server.platform.BinderInjectorSink
import com.mastersoft.velocast.server.platform.ClipboardBackend
import com.mastersoft.velocast.server.platform.DeviceStateController
import com.mastersoft.velocast.server.platform.FakeContext
import com.mastersoft.velocast.server.platform.KeepAwakeController
import com.mastersoft.velocast.server.platform.KeyguardBackend
import com.mastersoft.velocast.server.platform.PlatformContext
import com.mastersoft.velocast.server.platform.ReflectionClipboardBackend
import com.mastersoft.velocast.server.platform.ReflectionKeyguardBackend
import com.mastersoft.velocast.server.platform.RotationWatcherShim
import com.mastersoft.velocast.server.platform.SavedDeviceState
import com.mastersoft.velocast.server.platform.ServerCapabilities
import com.mastersoft.velocast.server.platform.ShellAudioCaptureFactory
import com.mastersoft.velocast.server.platform.VirtualDisplayBridge
import java.io.Closeable
import java.nio.file.Path

interface MediaPipeline : Closeable {
    fun start()
    fun pause()
    fun resume()
    fun requestKeyframe()
    fun reconfigure(bitrateBps: Int, fps: Int, scale: Float)
    fun notifyRotationChanged() = Unit
    fun onClientRttSample(rttMs: Long) = Unit
}

interface SessionEnvironment {
    val capabilities: Int
    fun queryDeviceInfo(): DeviceInfo
    fun createInjector(display: DisplayGeometry): InputInjector
    fun createMediaPipeline(
        display: DisplayGeometry,
        sink: SessionFrameSink,
        negotiatedFeatures: Int = 0,
        onGeometryChanged: (DisplayGeometry) -> Unit = {}
    ): MediaPipeline

    fun createStateController(): DeviceStateController? = null

    fun createKeepAwakeController(): KeepAwakeController? = null

    fun createKeyguardBackend(): KeyguardBackend? = null

    fun createClipboardBackend(): ClipboardBackend? = null

    val audioPipelineFactory: ((SessionFrameSink, Int) -> AudioPipelineHandle?)?
        get() = null

    fun sleepWakePoll(millis: Long) = Unit

    fun startCleanUpGuardian(
        state: SavedDeviceState,
        restoreDisplayPower: Boolean
    ): CleanUpGuardian? = null

    fun registerRotationWatcher(onRotationChanged: () -> Unit): Closeable? = null

    fun probeCapabilities(
        injector: InputInjector,
        hasRotationWatcher: Boolean
    ): ServerCapabilities = ServerCapabilities(
        inputInjection = injector.hasInputInjection,
        rotationWatcher = hasRotationWatcher,
        displayPowerControl = false,
        notificationShade = injector.hasNotificationShade,
        wake = injector.hasWakeKeyInjection,
        clipboard = true
    )
}

class AndroidSessionEnvironment(
    private val clock: ServerClock,
    private val logger: Logger,
    private val stateDir: Path? = null,
    private val bitrateMode: BitrateMode = BitrateMode.DEFAULT,
    private val platformContext: PlatformContext = FakeContext(),
    private val codecPreference: CodecPreference = CodecPreference.DEFAULT,
    private val adaptiveBitrate: Boolean = true,
    private val codecCatalog: EncoderCodecCatalog = AndroidEncoderCodecCatalog
) : SessionEnvironment {
    private val stateController = AndroidDeviceStateController(
        logger = logger,
        platformContext = platformContext
    )
    private val clipboardBackend = ReflectionClipboardBackend(
        platformContext = platformContext,
        logger = logger
    )
    private val audioCaptureFactory: AudioCaptureFactory = ShellAudioCaptureFactory(
        platformContext = platformContext,
        logger = logger
    )

    override val capabilities: Int
        get() {
            var mask =
                ServerCapabilities.FEATURE_ROTATION_EVENTS or
                    Features.TEXT_INPUT or
                    Features.SECURE_CHANNEL
            if (ServerCodecSelector.supportsHardwareHevc(codecCatalog, codecPreference)) {
                mask = mask or Features.HEVC
            }
            if (stateController.displayPowerSupported) {
                mask = mask or ServerCapabilities.FEATURE_DISPLAY_POWER
            }
            if (clipboardBackend.isSupported) {
                mask = mask or ServerCapabilities.FEATURE_CLIPBOARD
            }
            if (audioCaptureFactory.isSupported()) {
                mask = mask or Features.AUDIO_OPUS
            }
            return mask
        }

    override fun queryDeviceInfo(): DeviceInfo {
        val display = VirtualDisplayBridge(logger, platformContext).queryDefaultDisplayGeometry()
        val launchMode = if (platformContext.isRootUid) LaunchMode.ROOT else LaunchMode.SHELL
        return DeviceInfo(
            sdkInt = Build.VERSION.SDK_INT,
            launchMode = launchMode,
            display = display,
            manufacturer = truncateUtf8Text(
                Build.MANUFACTURER.orEmpty(),
                ProtocolV2.MAX_NAME_BYTES
            ),
            model = truncateUtf8Text(Build.MODEL.orEmpty(), ProtocolV2.MAX_NAME_BYTES)
        )
    }

    override fun createInjector(display: DisplayGeometry): InputInjector = InputInjector(
        displayWidth = display.width,
        displayHeight = display.height,
        sink = BinderInjectorSink(logger, platformContext),
        clock = clock,
        logger = logger
    )

    override fun createMediaPipeline(
        display: DisplayGeometry,
        sink: SessionFrameSink,
        negotiatedFeatures: Int,
        onGeometryChanged: (DisplayGeometry) -> Unit
    ): MediaPipeline {
        val selectedCodec = ServerCodecSelector.selectCodec(
            negotiatedFeatures = negotiatedFeatures,
            preference = codecPreference,
            catalog = codecCatalog
        )
        return ScreenEncoder(
            initialDisplay = display,
            frameSink = sink,
            clock = clock,
            logger = logger,
            options = StreamOptions(
                bitrateMode = bitrateMode,
                codec = selectedCodec.codec,
                preferredCodecName = selectedCodec.codecName,
                adaptiveBitrate = adaptiveBitrate
            ),
            captureBackend = VirtualDisplayCaptureBackend(logger, platformContext),
            onGeometryChanged = onGeometryChanged
        )
    }

    override fun createStateController(): DeviceStateController = stateController

    override fun createKeepAwakeController(): KeepAwakeController = AndroidKeepAwakeController(
        logger = logger,
        platformContext = platformContext
    )

    override fun createKeyguardBackend(): KeyguardBackend =
        ReflectionKeyguardBackend(logger = logger)

    override fun createClipboardBackend(): ClipboardBackend = clipboardBackend

    override val audioPipelineFactory: ((SessionFrameSink, Int) -> AudioPipelineHandle?)
        get() = { sink, negotiatedFeatures ->
            if ((negotiatedFeatures and Features.AUDIO_OPUS) == 0) {
                null
            } else {
                AudioForwardingPipeline(
                    captureFactory = audioCaptureFactory,
                    encoderFactory = { AndroidMediaCodecOpusEncoder(logger) },
                    frameSink = sink,
                    clock = clock,
                    logger = logger
                )
            }
        }

    override fun sleepWakePoll(millis: Long) {
        if (millis <= 0L) return
        try {
            Thread.sleep(millis)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            logger.debug(TAG, "Wake poll sleep interrupted", e)
        }
    }

    override fun startCleanUpGuardian(
        state: SavedDeviceState,
        restoreDisplayPower: Boolean
    ): CleanUpGuardian? = ProcessCleanUpGuardian.start(
        state = state,
        restoreDisplayPower = restoreDisplayPower,
        stateDir = stateDir,
        logger = logger
    )

    override fun registerRotationWatcher(onRotationChanged: () -> Unit): Closeable? =
        RotationWatcherShim.register(logger) { onRotationChanged() }

    override fun probeCapabilities(
        injector: InputInjector,
        hasRotationWatcher: Boolean
    ): ServerCapabilities = ServerCapabilities(
        inputInjection = injector.hasInputInjection,
        rotationWatcher = hasRotationWatcher,
        displayPowerControl = stateController.displayPowerSupported,
        notificationShade = injector.hasNotificationShade,
        wake = injector.hasWakeKeyInjection,
        clipboard = clipboardBackend.isSupported
    )

    private companion object {
        const val TAG = "AndroidSessionEnv"
    }
}

private fun truncateUtf8Text(text: String, maxBytes: Int): String {
    val sanitized = text.replace("\u0000", "")
    if (sanitized.toByteArray(Charsets.UTF_8).size <= maxBytes) return sanitized
    val sb = StringBuilder()
    var bytes = 0
    for (ch in sanitized) {
        val charBytes = ch.toString().toByteArray(Charsets.UTF_8).size
        if (bytes + charBytes > maxBytes) break
        sb.append(ch)
        bytes += charBytes
    }
    return sb.toString()
}
