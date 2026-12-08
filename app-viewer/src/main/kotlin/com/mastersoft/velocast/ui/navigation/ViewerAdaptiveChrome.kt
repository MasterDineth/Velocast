package com.mastersoft.velocast.ui.navigation

import android.content.Context
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.mastersoft.velocast.FeatureFlags
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ViewerTopBar(title: String, canNavigateBack: Boolean, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(text = title) },
        navigationIcon = {
            if (canNavigateBack) {
                IconButton(onClick = onBack) {
                    Icon(
                        painter = painterResource(VeloCastIcons.ArrowBack),
                        contentDescription = stringResource(R.string.nav_back)
                    )
                }
            }
        }
    )
}

@Composable
internal fun ViewerBottomBar(
    destination: NavDestination?,
    fileRecoveryEnabled: Boolean = FeatureFlags.FILE_RECOVERY,
    onSelectTab: (TopLevelTab) -> Unit
) {
    NavigationBar {
        visibleTopLevelTabs(fileRecoveryEnabled).forEach { tab ->
            NavigationBarItem(
                selected = destination.matchesTab(tab),
                onClick = { onSelectTab(tab) },
                icon = {
                    Icon(painter = painterResource(tab.iconRes), contentDescription = null)
                },
                label = { Text(text = stringResource(tab.labelRes)) }
            )
        }
    }
}

@Composable
internal fun ViewerNavigationRail(
    destination: NavDestination?,
    fileRecoveryEnabled: Boolean = FeatureFlags.FILE_RECOVERY,
    onSelectTab: (TopLevelTab) -> Unit
) {
    NavigationRail {
        visibleTopLevelTabs(fileRecoveryEnabled).forEach { tab ->
            NavigationRailItem(
                selected = destination.matchesTab(tab),
                onClick = { onSelectTab(tab) },
                icon = {
                    Icon(painter = painterResource(tab.iconRes), contentDescription = null)
                },
                label = { Text(text = stringResource(tab.labelRes)) }
            )
        }
    }
}

internal fun visibleTopLevelTabs(fileRecoveryEnabled: Boolean): List<TopLevelTab> =
    if (fileRecoveryEnabled) {
        TopLevelTab.entries
    } else {
        TopLevelTab.entries.filter { it != TopLevelTab.Rescue }
    }

internal fun NavDestination?.isTopLevelDestination(
    fileRecoveryEnabled: Boolean = FeatureFlags.FILE_RECOVERY
): Boolean = this != null && (
    hasRoute<DevicesRoute>() ||
        (fileRecoveryEnabled && hasRoute<FileRecoveryRoute>()) ||
        hasRoute<RescueGuideRoute>() ||
        hasRoute<SettingsRoute>()
    )

private fun NavDestination?.matchesTab(tab: TopLevelTab): Boolean = when (tab) {
    TopLevelTab.Devices -> this?.hasRoute<DevicesRoute>() == true
    TopLevelTab.Rescue -> this?.hasRoute<FileRecoveryRoute>() == true
    TopLevelTab.Guide -> this?.hasRoute<RescueGuideRoute>() == true
    TopLevelTab.Settings -> this?.hasRoute<SettingsRoute>() == true
}

internal fun navigateTopLevel(navController: NavHostController, tab: TopLevelTab) {
    navController.navigate(tab.route) {
        popUpTo(navController.graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

internal fun resolveTopBarTitle(destination: NavDestination?, context: Context): String = when {
    destination == null -> context.getString(R.string.devices_title)

    destination.hasRoute<DevicesRoute>() -> context.getString(R.string.devices_title)

    destination.hasRoute<AddDeviceRoute>() -> context.getString(R.string.add_device_title)

    destination.hasRoute<PrepareCheckRoute>() -> context.getString(R.string.prepare_title)

    destination.hasRoute<DeviceDetailsRoute>() -> context.getString(R.string.details_title)

    destination.hasRoute<FileRecoveryRoute>() -> context.getString(R.string.file_recovery_title)

    destination.hasRoute<RescueGuideRoute>() -> context.getString(R.string.rescue_guide_title)

    destination.hasRoute<SettingsRoute>() -> context.getString(R.string.settings_title)

    destination.hasRoute<DiagnosticsRoute>() -> context.getString(R.string.diagnostics_title)

    destination.hasRoute<PrivacyAndLicencesRoute>() ->
        context.getString(R.string.privacy_licences_title)

    else -> context.getString(R.string.app_name)
}
