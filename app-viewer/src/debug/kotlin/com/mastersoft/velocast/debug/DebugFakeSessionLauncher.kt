package com.mastersoft.velocast.debug

import com.mastersoft.velocast.VeloCastViewerApplication
import com.mastersoft.velocast.client.ControlCommand
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.ServerEndpoint
import com.mastersoft.velocast.client.SessionEngineFactory
import com.mastersoft.velocast.client.SessionEngineHandle
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.DisplayGeometry
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.protocol.VideoSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Debug-only fake session launcher used by instrumentation smoke tests (`S13B`) to exercise
 * Devices -> Connecting -> Mirror Viewer end-to-end without a second physical phone.
 */
object DebugFakeSessionLauncher {
    const val FAKE_DEVICE_ID = "debug-fake-pixel"
    const val FAKE_DEVICE_NAME = "Fake Rescue Pixel"

    fun install(app: VeloCastViewerApplication, stepDelayMs: Long = DEFAULT_STEP_DELAY_MS): Device {
        val device = Device(
            id = FAKE_DEVICE_ID,
            displayName = FAKE_DEVICE_NAME,
            model = "Pixel 6 (Fake)",
            lastAddress = "127.0.0.1:${ProtocolV2.DEFAULT_PORT}",
            method = LaunchMethod.ADB_WIFI,
            lastSeen = System.currentTimeMillis(),
            preparedItems = setOf("stay_on_while_plugged_in", "adb_auth_timeout_disabled")
        )
        app.deviceStore.upsert(device)
        app.engineFactoryOverride = SessionEngineFactory { _, _ ->
            FakeDebugSessionEngineHandle(scope = app.appScope, stepDelayMs = stepDelayMs)
        }
        return device
    }

    fun reset(app: VeloCastViewerApplication) {
        app.engineFactoryOverride = null
        app.deviceStore.delete(FAKE_DEVICE_ID)
    }

    private const val DEFAULT_STEP_DELAY_MS = 20L
}

private class FakeDebugSessionEngineHandle(
    private val scope: CoroutineScope,
    private val stepDelayMs: Long
) : SessionEngineHandle {
    private val secret = SessionSecrets.generate()
    private val authenticator = HkdfAuthenticator(secret)
    private val endpoint = ServerEndpoint(
        host = "127.0.0.1",
        port = ProtocolV2.DEFAULT_PORT,
        authenticator = authenticator
    )
    private val streamingState = SessionState.Streaming(
        endpoint = endpoint,
        negotiatedVersion = ProtocolV2.VERSION,
        negotiatedFeatures = Features.SECURE_CHANNEL or Features.TEXT_INPUT or Features.CLIPBOARD,
        videoSize = VideoSize(
            streamWidth = STREAM_WIDTH,
            streamHeight = STREAM_HEIGHT,
            display = DisplayGeometry(STREAM_WIDTH, STREAM_HEIGHT, 0)
        ),
        isDisplayPowerOn = true,
        isScreenOff = false,
        isScreenLocked = false,
        bitrateBps = BITRATE_BPS,
        fps = TARGET_FPS,
        rttMs = SAMPLE_RTT_MS
    )

    private val mutableState = MutableStateFlow<SessionState>(SessionState.Idle)
    override val state: StateFlow<SessionState> = mutableState.asStateFlow()
    override val isSessionEncrypted: Boolean = true

    override fun connect() {
        scope.launch {
            mutableState.value = SessionState.Discovering(DebugFakeSessionLauncher.FAKE_DEVICE_ID)
            delay(stepDelayMs)
            mutableState.value = SessionState.Handshaking(endpoint, attempt = 1)
            delay(stepDelayMs)
            mutableState.value =
                SessionState.StartingServer(DebugFakeSessionLauncher.FAKE_DEVICE_ID)
            delay(stepDelayMs)
            mutableState.value = streamingState
        }
    }

    override suspend fun pause() {
        mutableState.value = SessionState.Paused(
            endpoint = endpoint,
            negotiatedVersion = ProtocolV2.VERSION,
            negotiatedFeatures = Features.SECURE_CHANNEL,
            videoSize = streamingState.videoSize
        )
    }

    override suspend fun resume() {
        mutableState.value = streamingState
    }

    override fun retryNow() = connect()

    override suspend fun sendControl(command: ControlCommand) {
        if (command is ControlCommand.Action) {
            val current = mutableState.value as? SessionState.Streaming ?: return
            when (command.action) {
                DeviceAction.DISPLAY_POWER_OFF ->
                    mutableState.value = current.copy(isDisplayPowerOn = false, isScreenOff = true)

                DeviceAction.DISPLAY_POWER_ON,
                DeviceAction.WAKE ->
                    mutableState.value = current.copy(isDisplayPowerOn = true, isScreenOff = false)

                else -> Unit
            }
        }
    }

    override suspend fun disconnect() {
        mutableState.value = SessionState.Idle
    }

    override fun close() {
        secret.fill(0)
        authenticator.close()
    }

    private companion object {
        const val STREAM_WIDTH = 1080
        const val STREAM_HEIGHT = 1920
        const val BITRATE_BPS = 8_000_000
        const val TARGET_FPS = 60
        const val SAMPLE_RTT_MS = 14L
    }
}
