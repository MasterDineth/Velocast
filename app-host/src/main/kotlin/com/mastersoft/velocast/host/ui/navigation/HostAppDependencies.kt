package com.mastersoft.velocast.host.ui.navigation

import android.content.Intent
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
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
    val appVersion: String = "2.1.0"
)

internal inline fun <reified VM : ViewModel> hostVmFactory(
    crossinline create: () -> VM
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}

internal fun NavDestination?.isHostTopLevelDestination(): Boolean {
    if (this == null) return false
    return hasRoute<StatusRoute>() || hasRoute<PrepareRoute>() || hasRoute<AdvancedRoute>()
}

internal fun resolveHostRoute(target: HostLaunchTarget): Any = when (target.screen) {
    HostNavigationContract.TARGET_FIRST_RUN -> FirstRunRoute
    HostNavigationContract.TARGET_PREPARE -> PrepareRoute(focusItemId = target.focusItemId)
    HostNavigationContract.TARGET_PAIRING -> PairingHelperRoute
    HostNavigationContract.TARGET_ADVANCED -> AdvancedRoute
    else -> StatusRoute
}

internal fun navigateHostTopLevel(navController: NavHostController, route: Any) {
    navController.navigate(route) {
        popUpTo(navController.graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
internal fun HostBottomBar(
    currentDestination: NavDestination?,
    onSelectTab: (HostTopLevelTab) -> Unit
) {
    NavigationBar {
        HostTopLevelTab.entries.forEach { tab ->
            val selected = isTabSelected(currentDestination, tab)
            NavigationBarItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = {
                    Icon(
                        painter = painterResource(tab.iconRes),
                        contentDescription = null
                    )
                },
                label = { Text(text = stringResource(tab.labelRes)) }
            )
        }
    }
}

@Composable
internal fun HostNavigationRail(
    currentDestination: NavDestination?,
    modifier: Modifier = Modifier,
    onSelectTab: (HostTopLevelTab) -> Unit
) {
    NavigationRail(modifier = modifier) {
        HostTopLevelTab.entries.forEach { tab ->
            val selected = isTabSelected(currentDestination, tab)
            NavigationRailItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = {
                    Icon(
                        painter = painterResource(tab.iconRes),
                        contentDescription = null
                    )
                },
                label = { Text(text = stringResource(tab.labelRes)) }
            )
        }
    }
}

private fun isTabSelected(destination: NavDestination?, tab: HostTopLevelTab): Boolean =
    when (tab) {
        HostTopLevelTab.Status -> destination?.hasRoute<StatusRoute>() == true
        HostTopLevelTab.Prepare -> destination?.hasRoute<PrepareRoute>() == true
        HostTopLevelTab.Advanced -> destination?.hasRoute<AdvancedRoute>() == true
    }
