package com.mastersoft.velocast.ui.navigation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.mastersoft.velocast.R
import com.mastersoft.velocast.ui.screens.SettingsAppLegalScreen
import com.mastersoft.velocast.ui.screens.SettingsConnectionStreamScreen
import com.mastersoft.velocast.ui.screens.SettingsDataDiagnosticsScreen
import com.mastersoft.velocast.ui.screens.SettingsDevicesSecurityScreen
import com.mastersoft.velocast.ui.screens.SettingsHubNavigation
import com.mastersoft.velocast.ui.screens.SettingsRecordingOverlayScreen
import com.mastersoft.velocast.ui.screens.SettingsScreen
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel

internal fun resolveSettingsSubRouteTitle(destination: NavDestination, context: Context): String? =
    when {
        destination.hasRoute<SettingsConnectionStreamRoute>() ->
            context.getString(R.string.settings_cat_connection_stream)

        destination.hasRoute<SettingsRecordingOverlayRoute>() ->
            context.getString(R.string.settings_cat_recording_overlay)

        destination.hasRoute<SettingsDevicesSecurityRoute>() ->
            context.getString(R.string.settings_cat_devices_security)

        destination.hasRoute<SettingsDataDiagnosticsRoute>() ->
            context.getString(R.string.settings_cat_data_diagnostics)

        destination.hasRoute<SettingsAppLegalRoute>() ->
            context.getString(R.string.settings_cat_app_legal)

        else -> null
    }

internal fun NavGraphBuilder.settingsDestinations(
    navController: NavHostController,
    dependencies: ViewerAppDependencies
) {
    composable<SettingsRoute> { entry ->
        val vm = rememberSharedSettingsViewModel(navController, entry, dependencies)
        SettingsScreen(
            viewModel = vm,
            navigation = SettingsHubNavigation(
                onOpenConnectionStream = { navController.navigate(SettingsConnectionStreamRoute) },
                onOpenRecordingOverlay = { navController.navigate(SettingsRecordingOverlayRoute) },
                onOpenDevicesSecurity = { navController.navigate(SettingsDevicesSecurityRoute) },
                onOpenDataDiagnostics = { navController.navigate(SettingsDataDiagnosticsRoute) },
                onOpenAppLegal = { navController.navigate(SettingsAppLegalRoute) }
            )
        )
    }
    composable<SettingsConnectionStreamRoute> { entry ->
        val vm = rememberSharedSettingsViewModel(navController, entry, dependencies)
        SettingsConnectionStreamScreen(viewModel = vm)
    }
    composable<SettingsRecordingOverlayRoute> { entry ->
        val vm = rememberSharedSettingsViewModel(navController, entry, dependencies)
        SettingsRecordingOverlayScreen(viewModel = vm)
    }
    composable<SettingsDevicesSecurityRoute> { entry ->
        val vm = rememberSharedSettingsViewModel(navController, entry, dependencies)
        SettingsDevicesSecurityScreen(viewModel = vm)
    }
    composable<SettingsDataDiagnosticsRoute> { entry ->
        val vm = rememberSharedSettingsViewModel(navController, entry, dependencies)
        SettingsDataDiagnosticsScreen(
            viewModel = vm,
            onOpenDiagnostics = { navController.navigate(DiagnosticsRoute) }
        )
    }
    composable<SettingsAppLegalRoute> { entry ->
        val vm = rememberSharedSettingsViewModel(navController, entry, dependencies)
        SettingsAppLegalScreen(
            viewModel = vm,
            onReopenOnboarding = { navController.navigate(OnboardingRoute) },
            onOpenPrivacyAndLicences = { navController.navigate(PrivacyAndLicencesRoute) }
        )
    }
}

@Composable
private fun rememberSharedSettingsViewModel(
    navController: NavHostController,
    entry: NavBackStackEntry,
    dependencies: ViewerAppDependencies
): SettingsViewModel {
    val owner = remember(entry) {
        runCatching { navController.getBackStackEntry<SettingsRoute>() }.getOrElse { entry }
    }
    return viewModel(
        viewModelStoreOwner = owner,
        factory = settingsViewModelFactory(dependencies)
    )
}

private fun settingsViewModelFactory(
    dependencies: ViewerAppDependencies
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = SettingsViewModel(
        deviceStore = dependencies.deviceStore,
        settingsGateway = dependencies.settingsGateway,
        appVersion = dependencies.appVersion
    ) as T
}
