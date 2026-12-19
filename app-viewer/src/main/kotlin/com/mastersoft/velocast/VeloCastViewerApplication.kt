package com.mastersoft.velocast

import android.app.Application
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.mastersoft.velocast.client.AndroidVeloCastNsdBackend
import com.mastersoft.velocast.client.AndroidViewerClipboardBridge
import com.mastersoft.velocast.client.ClientMediaSession
import com.mastersoft.velocast.client.ClipboardSyncController
import com.mastersoft.velocast.client.ClipboardSyncPolicy
import com.mastersoft.velocast.client.ConnectionCoordinator
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.client.EncryptedFileDeviceStore
import com.mastersoft.velocast.client.FileUnlockPinStore
import com.mastersoft.velocast.client.HostDirectServerLauncher
import com.mastersoft.velocast.client.HostEndpointResolver
import com.mastersoft.velocast.client.LastUsedDeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.ReconnectConfig
import com.mastersoft.velocast.client.ServerLauncher
import com.mastersoft.velocast.client.SessionConfig
import com.mastersoft.velocast.client.SessionEngineFactory
import com.mastersoft.velocast.client.SessionEngineHandle
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.client.UnlockPinStore
import com.mastersoft.velocast.client.VeloCastMdnsDiscovery
import com.mastersoft.velocast.client.sendClipboard
import com.mastersoft.velocast.launcher.adb.AdbClient
import com.mastersoft.velocast.launcher.adb.AdbClientFactory
import com.mastersoft.velocast.launcher.adb.AdbLauncher
import com.mastersoft.velocast.launcher.adb.AdbLauncherConfig
import com.mastersoft.velocast.launcher.adb.AdbTransportKind
import com.mastersoft.velocast.launcher.adb.AssetServerJarSource
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal const val SESSION_THUMB_CACHE_DIR = "velocast_thumbs"

/**
 * Process-scoped viewer container keeping [ConnectionCoordinator] and the active
 * [ClientMediaSession] alive across Activity configuration changes (`S11B`).
 */
class VeloCastViewerApplication : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val prefs: MirrorPreferences by lazy { MirrorPreferences(this) }
    val deviceStore: DeviceStore by lazy { EncryptedFileDeviceStore(this) }
    val adbClient: AdbClient by lazy { AdbClientFactory.create(this) }
    val unlockPinStore: UnlockPinStore by lazy { FileUnlockPinStore(this) }
    private val wifiLowLatencyLock: ViewerWifiLowLatencyLock by lazy {
        ViewerWifiLowLatencyLock(this)
    }
    val lastUsedDeviceStore: LastUsedDeviceStore by lazy {
        PreferencesLastUsedDeviceStore(prefs)
    }

    @Volatile
    var activeMediaSession: ClientMediaSession? = null
        private set

    @Volatile
    private var activeLauncherAdbClient: AdbClient? = null

    @Volatile
    internal var engineFactoryOverride: SessionEngineFactory? = null

    val activeFileRecoveryAdbClient: () -> AdbClient = {
        activeLauncherAdbClient?.takeIf { it.connectedDevice != null } ?: adbClient
    }

    fun setFileRecoveryWifiActive(active: Boolean) {
        wifiLowLatencyLock.setFileRecoveryActive(active)
    }

    val diagnosticsTracker: ViewerDiagnosticsTracker by lazy {
        ViewerDiagnosticsTracker(
            scope = appScope,
            activeSessionProvider = { activeMediaSession }
        )
    }

    val coordinator: ConnectionCoordinator by lazy {
        ConnectionCoordinator(
            deviceStore = deviceStore,
            engineFactory = { device, reconnectConfig ->
                engineFactoryOverride?.create(device, reconnectConfig)
                    ?: createCoordinatorEngine(device, reconnectConfig)
            },
            scope = appScope,
            lastUsedDeviceStore = lastUsedDeviceStore
        )
    }

    override fun onCreate() {
        super.onCreate()
        appScope.launch(Dispatchers.IO) {
            runCatching { File(cacheDir, SESSION_THUMB_CACHE_DIR).deleteRecursively() }
        }
        diagnosticsTracker.observeCoordinator(coordinator.state)
        appScope.launch {
            coordinator.state.collect { state ->
                val isStreaming =
                    (state as? CoordinatorState.Active)?.sessionState is SessionState.Streaming
                wifiLowLatencyLock.setStreamingActive(isStreaming)
                ViewerSessionNotification.update(this@VeloCastViewerApplication, state)
            }
        }
        appScope.launch {
            deviceStore.devices.collect { devices ->
                ViewerShortcutHelper.publishDynamicShortcuts(
                    this@VeloCastViewerApplication,
                    devices
                )
            }
        }
    }

    private fun createCoordinatorEngine(
        device: Device,
        reconnectConfig: ReconnectConfig
    ): SessionEngineHandle {
        val launcher = createLauncherForDevice(device)
        var mediaSession: ClientMediaSession? = null
        val clipboardSync = ClipboardSyncController(
            clipboardBridge = AndroidViewerClipboardBridge(this),
            isEncryptedStreaming = { mediaSession?.sessionEngine?.isSessionEncrypted == true },
            sendClipboard = { msg ->
                mediaSession?.sessionEngine?.sendClipboard(msg.text, msg.paste)
            },
            initialPolicy = ClipboardSyncPolicy(
                viewerToHostOnPaste = true,
                hostToViewerEnabled = prefs.clipboardHostToViewerEnabled
            )
        )
        val created = ClientMediaSession(
            serverLauncher = launcher,
            scope = appScope,
            config = SessionConfig(
                reconnect = reconnectConfig,
                wantedFeatures = SessionConfig.defaultWantedFeatures(
                    codecPreference = prefs.streamCodecPreference.toClientCodecPreference(),
                    audioForwardingEnabled = FeatureFlags.isAudioForwardingEnabled(prefs)
                ),
                initialStreamConfig = prefs.resolveStreamConfig(),
                targetId = device.id
            ),
            unlockPinStore = unlockPinStore,
            clipboardSync = clipboardSync
        )
        mediaSession = created
        activeMediaSession = created
        return MediaSessionEngineHandle(
            mediaSession = created,
            onClosed = {
                if (activeMediaSession === created) {
                    activeMediaSession = null
                }
                activeLauncherAdbClient = null
                (launcher as? AdbLauncher)?.close()
            }
        )
    }

    private fun createLauncherForDevice(device: Device): ServerLauncher = when (device.method) {
        LaunchMethod.SHIZUKU, LaunchMethod.ROOT -> HostDirectServerLauncher(
            deviceId = device.id,
            deviceStore = deviceStore,
            resolver = HostEndpointResolver(
                VeloCastMdnsDiscovery(AndroidVeloCastNsdBackend(this))
            )
        )

        LaunchMethod.ADB_WIFI, LaunchMethod.ADB_USB -> {
            val (host, port) = parseHostPort(device.lastAddress)
            val adbClient = AdbClientFactory.create(this)
            host?.let { adbClient.recordKnownPairedHost(it) }
            activeLauncherAdbClient = adbClient
            AdbLauncher(
                adbClient = adbClient,
                jarSource = AssetServerJarSource(this),
                config = AdbLauncherConfig(
                    host = host,
                    port = port,
                    transportKind = if (device.method == LaunchMethod.ADB_USB) {
                        AdbTransportKind.USB
                    } else {
                        AdbTransportKind.WIFI
                    }
                ),
                onEndpointDiscovered = { resolvedHost, resolvedPort ->
                    val freshAddress = "$resolvedHost:$resolvedPort"
                    if (deviceStore.get(device.id)?.lastAddress != freshAddress) {
                        deviceStore.touchLastSeen(
                            id = device.id,
                            timestampMs = System.currentTimeMillis(),
                            lastAddress = freshAddress
                        )
                    }
                }
            )
        }
    }

    private fun parseHostPort(address: String?): Pair<String?, Int?> {
        val trimmed = address?.trim()?.takeIf { it.isNotEmpty() } ?: return null to null
        val colonIdx = trimmed.lastIndexOf(':')
        val parsed = if (colonIdx > 0 && colonIdx < trimmed.length - 1) {
            val port = trimmed.substring(colonIdx + 1).toIntOrNull()
            if (port != null) trimmed.substring(0, colonIdx) to port else trimmed to null
        } else {
            trimmed to null
        }
        return parsed
    }
}

private class PreferencesLastUsedDeviceStore(private val prefs: MirrorPreferences) :
    LastUsedDeviceStore {
    override fun getLastUsedDeviceId(): String? = prefs.lastUsedDeviceId

    override fun setLastUsedDeviceId(deviceId: String?) {
        prefs.lastUsedDeviceId = deviceId
    }
}

private class MediaSessionEngineHandle(
    private val mediaSession: ClientMediaSession,
    private val onClosed: () -> Unit
) : SessionEngineHandle {
    override val state: StateFlow<SessionState>
        get() = mediaSession.state

    override val isSessionEncrypted: Boolean
        get() = mediaSession.sessionEngine.isSessionEncrypted

    override fun connect() = mediaSession.connect()

    override suspend fun pause() = mediaSession.pause()

    override suspend fun resume() = mediaSession.resume()

    override fun retryNow() = mediaSession.retryNow()

    override suspend fun sendControl(command: com.mastersoft.velocast.client.ControlCommand) =
        mediaSession.sessionEngine.sendControl(command)

    override suspend fun disconnect() = mediaSession.disconnect()

    override fun close() {
        mediaSession.close()
        onClosed()
    }
}

internal object ViewerShortcutHelper {
    private const val MAX_DYNAMIC_SHORTCUTS = 3

    fun publishDynamicShortcuts(context: android.content.Context, devices: List<Device>) {
        val shortcuts = devices.take(MAX_DYNAMIC_SHORTCUTS).mapIndexed { index, device ->
            val intent = Intent(context, ConnectActivity::class.java).apply {
                action = ViewerLaunchActions.ACTION_CONNECT_DEVICE
                putExtra(ViewerLaunchActions.EXTRA_DEVICE_ID, device.id)
                putExtra(
                    ViewerLaunchActions.EXTRA_LAUNCH_SOURCE,
                    ViewerLaunchActions.SOURCE_APP_SHORTCUT
                )
            }
            ShortcutInfoCompat.Builder(context, "device_${device.id}")
                .setShortLabel(device.displayName)
                .setLongLabel(device.displayName)
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_qs_tile))
                .setRank(index)
                .setIntent(intent)
                .build()
        }
        ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
    }
}
