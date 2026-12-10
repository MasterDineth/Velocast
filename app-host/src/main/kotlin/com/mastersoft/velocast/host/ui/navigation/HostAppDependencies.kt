package com.mastersoft.velocast.host.ui.navigation

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.mastersoft.velocast.host.ui.viewmodel.HostLauncherGateway
import com.mastersoft.velocast.host.ui.viewmodel.HostPairingGateway
import com.mastersoft.velocast.host.ui.viewmodel.HostPrefsGateway
import com.mastersoft.velocast.host.ui.viewmodel.HostStatusGateway
import com.mastersoft.velocast.host.ui.viewmodel.HostTrustAndDiagnosticsGateway

/** Dependency container injected into [HostNavHost] for production and Compose UI tests. */
data class HostAppDependencies(
    val prefsGateway: HostPrefsGateway,
    val statusGateway: HostStatusGateway,
    val pairingGateway: HostPairingGateway,
    val launcherGateway: HostLauncherGateway,
    val trustGateway: HostTrustAndDiagnosticsGateway,
    val launchIntent: (Intent) -> Boolean,
    val openUrl: (String) -> Boolean,
    val copyText: (String, String) -> Unit,
    val shareText: (String) -> Unit,
    val appVersion: String = "2.2.0"
)

internal inline fun <reified VM : ViewModel> hostVmFactory(
    crossinline create: () -> VM
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}

internal fun resolveHostRoute(target: HostLaunchTarget): Any = when (target.screen) {
    HostNavigationContract.TARGET_FIRST_RUN -> FirstRunRoute
    HostNavigationContract.TARGET_PREPARE -> PrepareRoute(focusItemId = target.focusItemId)
    HostNavigationContract.TARGET_PAIRING -> PairingHelperRoute
    HostNavigationContract.TARGET_ADVANCED -> AdvancedRoute
    else -> StatusRoute
}
