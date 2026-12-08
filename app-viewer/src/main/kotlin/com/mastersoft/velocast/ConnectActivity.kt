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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.launcher.adb.LocalNetworkPermissionGate
import com.mastersoft.velocast.ui.navigation.DevicesRoute
import com.mastersoft.velocast.ui.navigation.OnboardingRoute
import com.mastersoft.velocast.ui.navigation.ViewerAppDependencies
import com.mastersoft.velocast.ui.navigation.ViewerNavHost
import com.mastersoft.velocast.ui.viewmodel.AdbFileRecoveryGateway
import com.mastersoft.velocast.ui.viewmodel.AdbViewerPairingGateway
import com.mastersoft.velocast.ui.viewmodel.AdbViewerPrepareGateway
import com.mastersoft.velocast.ui.viewmodel.CoordinatorMirrorGateway
import com.mastersoft.velocast.ui.viewmodel.CoordinatorViewerSessionGateway
import com.mastersoft.velocast.ui.viewmodel.PreferencesOnboardingGateway
import com.mastersoft.velocast.ui.viewmodel.PreferencesViewerSettingsGateway
import com.mastersoft.velocast.ui.viewmodel.TrackerViewerDiagnosticsGateway
import kotlinx.coroutines.launch

/**
 * Main Compose entry Activity for `:app-viewer` (`S13A`, `S13B`), hosting the type-safe navigation
 * graph, adaptive `WindowSizeClass` layout, edge-to-edge insets, and intent/shortcut routing.
 */
class ConnectActivity : AppCompatActivity() {
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result is optional; onboarding continues regardless. */ }

    private var openFileRecoveryNonce by mutableIntStateOf(0)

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
                    startDestination = startDestination,
                    openFileRecoveryNonce = openFileRecoveryNonce
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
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
        val mirrorGateway = CoordinatorMirrorGateway(
            context = app,
            coordinator = app.coordinator,
            prefs = app.prefs,
            activeSessionProvider = { app.activeMediaSession },
            scope = app.appScope
        )
        val settingsGateway = PreferencesViewerSettingsGateway(
            prefs = app.prefs,
            coordinator = app.coordinator,
            sessionGateway = sessionGateway,
            activeSessionProvider = { app.activeMediaSession },
            unlockPinStore = app.unlockPinStore,
            diagnosticsTracker = app.diagnosticsTracker,
            scope = app.appScope,
            onMirrorPrefsChanged = { mirrorGateway.syncPreferencesFromPrefs() }
        )
        val diagnosticsGateway = TrackerViewerDiagnosticsGateway(
            context = app,
            prefs = app.prefs,
            tracker = app.diagnosticsTracker,
            onShareText = { reportText -> shareDiagnosticsText(reportText) }
        )
        return ViewerAppDependencies(
            deviceStore = app.deviceStore,
            onboardingGateway = onboardingGateway,
            sessionGateway = sessionGateway,
            pairingGateway = AdbViewerPairingGateway(app.adbClient, app.deviceStore),
            prepareGateway = AdbViewerPrepareGateway(app.adbClient, app.deviceStore),
            mirrorGateway = mirrorGateway,
            settingsGateway = settingsGateway,
            diagnosticsGateway = diagnosticsGateway,
            fileRecoveryGateway = AdbFileRecoveryGateway(
                context = app,
                deviceStore = app.deviceStore,
                prefs = app.prefs,
                adbClientProvider = app.activeFileRecoveryAdbClient
            ),
            recoveryTransferNotifier = AndroidRecoveryTransferNotifier(app),
            appVersion = resolveAppVersion()
        )
    }

    private fun resolveAppVersion(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull().orEmpty().ifBlank { DEFAULT_APP_VERSION }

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

    private fun copyDiagnosticsToClipboard(app: VeloCastViewerApplication): String {
        app.diagnosticsTracker.refreshSnapshot()
        val snapshot = app.diagnosticsTracker.snapshot.value
        val report = DiagnosticsExporter.formatReport(
            snapshot = snapshot,
            entries = snapshot.timeline,
            redactIpAddresses = app.prefs.redactDiagnosticsIp
        )
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(CLIP_DIAGNOSTICS_LABEL, report))
        return report
    }

    private fun shareDiagnosticsText(body: String) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, body)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.diagnostics_title)))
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

            ViewerLaunchCommand.OpenFileRecovery -> openFileRecoveryNonce += 1

            ViewerLaunchCommand.OpenHome -> Unit
        }
    }

    private fun requestLocalNetworkPermissionIfNeeded() {
        // FUN-13: Do not request ACCESS_LOCAL_NETWORK before targeting API 37.
        // Centralized in LocalNetworkPermissionGate for future API 37 runtime request wiring.
        LocalNetworkPermissionGate.status(this)
    }

    private companion object {
        const val CLIP_DIAGNOSTICS_LABEL = "VeloCast diagnostics"
        const val DEFAULT_APP_VERSION = "2.0.0"
    }
}
