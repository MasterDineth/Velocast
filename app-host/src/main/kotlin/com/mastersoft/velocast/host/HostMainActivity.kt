package com.mastersoft.velocast.host

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.host.keepalive.KeepAliveService
import com.mastersoft.velocast.host.status.HostAppServices
import com.mastersoft.velocast.host.status.HostReadiness
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.host.ui.navigation.FirstRunRoute
import com.mastersoft.velocast.host.ui.navigation.HostAppDependencies
import com.mastersoft.velocast.host.ui.navigation.HostLaunchTarget
import com.mastersoft.velocast.host.ui.navigation.HostNavHost
import com.mastersoft.velocast.host.ui.navigation.HostNavigationContract
import com.mastersoft.velocast.host.ui.navigation.PrepareRoute
import com.mastersoft.velocast.host.ui.navigation.StatusRoute
import com.mastersoft.velocast.host.ui.navigation.resolveHostRoute
import com.mastersoft.velocast.host.ui.viewmodel.AndroidHostLauncherGateway
import com.mastersoft.velocast.host.ui.viewmodel.AndroidHostPairingGateway
import com.mastersoft.velocast.host.ui.viewmodel.AndroidHostTrustAndDiagnosticsGateway
import com.mastersoft.velocast.host.ui.viewmodel.PreferencesHostPrefsGateway
import com.mastersoft.velocast.host.ui.viewmodel.RepositoryHostStatusGateway
import com.mastersoft.velocast.launcher.shizuku.ShizukuGuidance
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Main Compose entry Activity for `:app-host` (`S14`), hosting First run, Prepare checklist,
 * Pairing helper, Status home, and Advanced settings with notification deep links.
 */
class HostMainActivity : ComponentActivity() {

    private lateinit var statusRepository: HostStatusRepository
    private var pendingTarget by mutableStateOf<HostLaunchTarget?>(null)

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        val appContext = applicationContext
        statusRepository = HostAppServices.statusRepository(appContext)
        val shizukuLauncher = HostAppServices.shizukuLauncher(appContext)
        val rootLauncher = HostAppServices.rootLauncher(appContext)
        val prefs = HostPreferences(appContext)

        lifecycleScope.launch {
            shizukuLauncher.state.collectLatest { shizukuState ->
                statusRepository.updateShizukuState(
                    state = shizukuState,
                    isAdvertising = shizukuLauncher.isAdvertising.value
                )
            }
        }
        lifecycleScope.launch {
            rootLauncher.supervisorState.collectLatest { supervisorState ->
                statusRepository.updateRootSupervisorState(supervisorState)
            }
        }

        val initialTarget = HostNavigationContract.parseTarget(intent)
        val startDestination = when {
            initialTarget != null -> resolveHostRoute(initialTarget)
            !prefs.firstRunCompleted -> FirstRunRoute
            statusRepository.status.value.readiness == HostReadiness.READY -> StatusRoute
            else -> PrepareRoute()
        }
        val dependencies = buildDependencies(appContext, shizukuLauncher, prefs)

        setContent {
            val windowSizeClass = calculateWindowSizeClass(this)
            VeloCastTheme {
                HostNavHost(
                    windowSizeClass = windowSizeClass,
                    dependencies = dependencies,
                    startDestination = startDestination,
                    pendingTarget = pendingTarget,
                    onTargetConsumed = { pendingTarget = null }
                )
            }
        }
    }

    private fun buildDependencies(
        appContext: Context,
        shizukuLauncher: com.mastersoft.velocast.launcher.shizuku.ShizukuLauncher,
        prefs: HostPreferences
    ): HostAppDependencies = HostAppDependencies(
        prefsGateway = PreferencesHostPrefsGateway(prefs),
        statusGateway = RepositoryHostStatusGateway(appContext, statusRepository),
        pairingGateway = AndroidHostPairingGateway(appContext),
        launcherGateway = AndroidHostLauncherGateway(
            context = appContext,
            repository = statusRepository,
            shizukuLauncher = shizukuLauncher
        ),
        trustGateway = AndroidHostTrustAndDiagnosticsGateway(
            context = appContext,
            repository = statusRepository,
            shizukuLauncher = shizukuLauncher,
            prefs = prefs
        ),
        launchIntent = ::launchExternalIntent,
        openUrl = { url -> launchExternalIntent(ShizukuGuidance.createViewUrlIntent(url)) },
        copyText = ::copyToClipboard,
        shareText = ::shareText,
        appVersion = resolveAppVersion(appContext)
    )

    private fun resolveAppVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty().ifBlank { DEFAULT_APP_VERSION }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingTarget = HostNavigationContract.parseTarget(intent)
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val refreshed = statusRepository.refresh()
            if (refreshed.isCharging || refreshed.serverState is ServerProcessState.Running) {
                try {
                    KeepAliveService.start(applicationContext)
                } catch (e: SecurityException) {
                    Log.w(TAG, "Unable to start KeepAliveService", e)
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "KeepAliveService start deferred", e)
                }
            }
        }
    }

    private fun launchExternalIntent(target: Intent): Boolean = try {
        startActivity(target)
        true
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "Unable to launch external intent", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "Permission denied launching external intent", e)
        false
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun shareText(text: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        launchExternalIntent(
            Intent.createChooser(sendIntent, getString(R.string.advanced_diagnostics_title))
        )
    }

    private companion object {
        const val TAG = "HostMainActivity"
        const val DEFAULT_APP_VERSION = "2.1.0"
    }
}
