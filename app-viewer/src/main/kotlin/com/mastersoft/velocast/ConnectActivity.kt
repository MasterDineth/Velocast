package com.mastersoft.velocast

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.core.content.ContextCompat
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.launcher.adb.AdbClient
import com.mastersoft.velocast.launcher.adb.AdbClientFactory
import com.mastersoft.velocast.launcher.adb.LocalNetworkPermissionGate
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.ui.navigation.DevicesRoute
import com.mastersoft.velocast.ui.navigation.OnboardingRoute
import com.mastersoft.velocast.ui.navigation.ViewerAppDependencies
import com.mastersoft.velocast.ui.navigation.ViewerNavHost
import com.mastersoft.velocast.ui.viewmodel.AdbViewerPairingGateway
import com.mastersoft.velocast.ui.viewmodel.AdbViewerPrepareGateway
import com.mastersoft.velocast.ui.viewmodel.CoordinatorViewerSessionGateway
import com.mastersoft.velocast.ui.viewmodel.PreferencesOnboardingGateway
import kotlinx.coroutines.launch

/**
 * Main Compose entry Activity for `:app-viewer` (`S13A`), hosting the type-safe navigation graph,
 * adaptive `WindowSizeClass` layout, edge-to-edge insets, and intent/shortcut routing (`S11B`).
 */
class ConnectActivity : AppCompatActivity() {
    private val adbClient: AdbClient by lazy { AdbClientFactory.create(applicationContext) }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result is optional; onboarding continues regardless. */ }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        requestLocalNetworkPermissionIfNeeded()

        val app = applicationContext as VeloCastViewerApplication
        val dependencies = buildDependencies(app)
        val startDestination = if (app.prefs.onboardingCompleted) DevicesRoute else OnboardingRoute

        handleLaunchIntent(intent)

        setContent {
            val windowSizeClass = calculateWindowSizeClass(this)
            VeloCastTheme {
                ViewerNavHost(
                    windowSizeClass = windowSizeClass,
                    dependencies = dependencies,
                    startDestination = startDestination
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    override fun onDestroy() {
        adbClient.close()
        super.onDestroy()
    }

    private fun buildDependencies(app: VeloCastViewerApplication): ViewerAppDependencies {
        val onboardingGateway = PreferencesOnboardingGateway(
            prefs = app.prefs,
            notificationRequester = ::requestNotificationsIfPermitted
        )
        val sessionGateway = CoordinatorViewerSessionGateway(
            coordinator = app.coordinator,
            prefs = app.prefs,
            diagnosticsCopier = { copyDiagnosticsToClipboard(app) }
        )
        val pairingGateway = AdbViewerPairingGateway(
            adbClient = adbClient,
            deviceStore = app.deviceStore
        )
        val prepareGateway = AdbViewerPrepareGateway(
            adbClient = adbClient,
            deviceStore = app.deviceStore
        )
        return ViewerAppDependencies(
            deviceStore = app.deviceStore,
            onboardingGateway = onboardingGateway,
            sessionGateway = sessionGateway,
            pairingGateway = pairingGateway,
            prepareGateway = prepareGateway,
            diagnosticEntriesProvider = { readDiagnosticEntries(app) },
            onOpenMirrorSurface = { deviceId -> launchMirrorActivity(app, deviceId) },
            onShareDiagnostics = { entries -> shareDiagnostics(entries) }
        )
    }

    private fun requestNotificationsIfPermitted() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun readDiagnosticEntries(app: VeloCastViewerApplication): List<DiagnosticLogEntry> {
        val entries = app.activeMediaSession?.metrics?.diagnosticsLog?.snapshot()
            ?: return emptyList()
        return entries.mapIndexed { index, entry ->
            DiagnosticLogEntry(
                id = "diag_$index",
                timestamp = entry.timestampMs.toString(),
                level = if ("ERROR" in entry.category || "FAILED" in entry.message) {
                    LogLevel.Error
                } else {
                    LogLevel.Info
                },
                message = "[${entry.category}] ${entry.message}"
            )
        }
    }

    private fun copyDiagnosticsToClipboard(app: VeloCastViewerApplication): String {
        val text = app.activeMediaSession?.metrics?.diagnosticsLog?.snapshot()
            .orEmpty()
            .joinToString("\n") { "${it.timestampMs} [${it.category}] ${it.message}" }
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("VeloCast diagnostics", text))
        return text
    }

    private fun shareDiagnostics(entries: List<DiagnosticLogEntry>) {
        val body = entries.joinToString("\n") { it.message }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, body)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.diagnostics_title)))
    }

    private fun launchMirrorActivity(app: VeloCastViewerApplication, deviceId: String) {
        val device: Device? = app.deviceStore.get(deviceId)
        val host = device?.lastAddress?.substringBefore(':')
            ?.takeIf(String::isNotBlank)
            ?: app.prefs.hostIp
        val port = device?.lastAddress?.substringAfter(':', "")?.toIntOrNull()
            ?: ProtocolV2.DEFAULT_PORT
        if (host.isBlank() && device?.method != LaunchMethod.ADB_USB) return
        val intent = Intent(this, MirrorActivity::class.java).apply {
            putExtra(MirrorActivity.EXTRA_HOST, host.ifBlank { "127.0.0.1" })
            putExtra(MirrorActivity.EXTRA_PORT, port)
            putExtra(MirrorActivity.EXTRA_SCALE, app.prefs.resolutionScalePercent / PERCENT_SCALE)
        }
        startActivity(intent)
    }

    private fun handleLaunchIntent(launchIntent: Intent?) {
        val app = applicationContext as? VeloCastViewerApplication ?: return
        val command = ViewerLaunchRouter.parse(
            action = launchIntent?.action,
            deviceIdExtra = launchIntent?.getStringExtra(ViewerLaunchActions.EXTRA_DEVICE_ID),
            sourceExtra = launchIntent?.getStringExtra(ViewerLaunchActions.EXTRA_LAUNCH_SOURCE),
            autoConnectOnMain = app.prefs.autoConnectEnabled && app.deviceStore.list().isNotEmpty()
        )
        when (command) {
            is ViewerLaunchCommand.AutoConnect ->
                app.coordinator.autoConnect(command.source, command.preferLastUsed)

            is ViewerLaunchCommand.ConnectDevice ->
                app.coordinator.connectDevice(command.deviceId, command.source)

            ViewerLaunchCommand.RetryNow -> app.coordinator.retryNow()

            ViewerLaunchCommand.Disconnect ->
                app.appScope.launch { app.coordinator.disconnect() }

            ViewerLaunchCommand.OpenHome -> Unit
        }
    }

    private fun requestLocalNetworkPermissionIfNeeded() {
        // FUN-13: Do not request ACCESS_LOCAL_NETWORK before targeting API 37.
        // Centralized in LocalNetworkPermissionGate for future API 37 runtime request wiring.
        LocalNetworkPermissionGate.status(this)
    }

    private companion object {
        const val PERCENT_SCALE = 100f
    }
}
