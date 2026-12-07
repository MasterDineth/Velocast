package com.mastersoft.velocast.host.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.ui.screens.AdvancedScreen
import com.mastersoft.velocast.host.ui.screens.FirstRunScreen
import com.mastersoft.velocast.host.ui.screens.HostPrivacyAndLicencesScreen
import com.mastersoft.velocast.host.ui.screens.PairingHelperScreen
import com.mastersoft.velocast.host.ui.screens.PrepareChecklistScreen
import com.mastersoft.velocast.host.ui.screens.StatusHomeScreen
import com.mastersoft.velocast.host.ui.viewmodel.AdvancedViewModel
import com.mastersoft.velocast.host.ui.viewmodel.FirstRunViewModel
import com.mastersoft.velocast.host.ui.viewmodel.PairingHelperViewModel
import com.mastersoft.velocast.host.ui.viewmodel.PrepareChecklistViewModel
import com.mastersoft.velocast.host.ui.viewmodel.StatusHomeViewModel

/** Top-level Compose Navigation graph and adaptive WindowSizeClass shell for `:app-host`. */
@Composable
fun HostNavHost(
    windowSizeClass: WindowSizeClass,
    dependencies: HostAppDependencies,
    startDestination: Any,
    modifier: Modifier = Modifier,
    pendingTarget: HostLaunchTarget? = null,
    onTargetConsumed: () -> Unit = {},
    navController: NavHostController = rememberNavController()
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val isTopLevel = destination.isHostTopLevelDestination()

    LaunchedEffect(pendingTarget) {
        if (pendingTarget != null) {
            navController.navigate(resolveHostRoute(pendingTarget)) {
                launchSingleTop = true
            }
            onTargetConsumed()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (isTopLevel && windowSizeClass.widthSizeClass == WindowWidthSizeClass.Compact) {
                HostBottomBar(destination) { tab ->
                    navigateHostTopLevel(navController, tab.route)
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isTopLevel && windowSizeClass.widthSizeClass != WindowWidthSizeClass.Compact) {
                HostNavigationRail(destination) { tab ->
                    navigateHostTopLevel(navController, tab.route)
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                HostNavGraph(
                    navController = navController,
                    startDestination = startDestination,
                    dependencies = dependencies
                )
            }
        }
    }
}

@Composable
private fun HostNavGraph(
    navController: NavHostController,
    startDestination: Any,
    dependencies: HostAppDependencies
) {
    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        addFirstRunDestination(navController, dependencies)
        addPrepareDestination(navController, dependencies)
        addPairingDestination(navController, dependencies)
        addStatusDestination(navController, dependencies)
        addAdvancedDestination(navController, dependencies)
        addPrivacyAndLicencesDestination(navController, dependencies)
    }
}

private fun NavGraphBuilder.addFirstRunDestination(
    navController: NavHostController,
    dependencies: HostAppDependencies
) {
    composable<FirstRunRoute> {
        val vm: FirstRunViewModel = viewModel(
            factory = hostVmFactory { FirstRunViewModel(dependencies.prefsGateway) }
        )
        FirstRunScreen(
            viewModel = vm,
            onNavigateToPrepare = {
                navController.navigate(PrepareRoute()) {
                    popUpTo<FirstRunRoute> { inclusive = true }
                    launchSingleTop = true
                }
            }
        )
    }
}

private fun NavGraphBuilder.addPrepareDestination(
    navController: NavHostController,
    dependencies: HostAppDependencies
) {
    composable<PrepareRoute> { entry ->
        val route = entry.toRoute<PrepareRoute>()
        val vm: PrepareChecklistViewModel = viewModel(
            key = "prepare_${route.focusItemId.orEmpty()}",
            factory = hostVmFactory {
                PrepareChecklistViewModel(
                    statusGateway = dependencies.statusGateway,
                    focusItemStorageKey = route.focusItemId
                )
            }
        )
        PrepareChecklistScreen(
            viewModel = vm,
            onLaunchSettings = dependencies.launchIntent,
            onNavigateToPairingHelper = {
                navController.navigate(PairingHelperRoute) { launchSingleTop = true }
            },
            onNavigateToAdvanced = { navigateHostTopLevel(navController, AdvancedRoute) },
            onNavigateToStatus = { navigateHostTopLevel(navController, StatusRoute) }
        )
    }
}

private fun NavGraphBuilder.addPairingDestination(
    navController: NavHostController,
    dependencies: HostAppDependencies
) {
    composable<PairingHelperRoute> {
        val vm: PairingHelperViewModel = viewModel(
            factory = hostVmFactory {
                PairingHelperViewModel(
                    pairingGateway = dependencies.pairingGateway,
                    statusGateway = dependencies.statusGateway,
                    prefsGateway = dependencies.prefsGateway
                )
            }
        )
        PairingHelperScreen(
            viewModel = vm,
            onLaunchSettings = dependencies.launchIntent,
            onBack = { navController.popBackStack() },
            onPairingCompleted = { navController.popBackStack() }
        )
    }
}

private fun NavGraphBuilder.addStatusDestination(
    navController: NavHostController,
    dependencies: HostAppDependencies
) {
    composable<StatusRoute> {
        val vm: StatusHomeViewModel = viewModel(
            factory = hostVmFactory { StatusHomeViewModel(dependencies.statusGateway) }
        )
        val clipLabel = stringResource(R.string.status_label_address)
        StatusHomeScreen(
            viewModel = vm,
            onCopyAddress = { address -> dependencies.copyText(clipLabel, address) },
            onLaunchSettings = dependencies.launchIntent,
            onNavigateToPrepare = { focusId ->
                navController.navigate(PrepareRoute(focusItemId = focusId)) {
                    launchSingleTop = true
                }
            },
            onNavigateToAdvanced = { navigateHostTopLevel(navController, AdvancedRoute) }
        )
    }
}

private fun NavGraphBuilder.addAdvancedDestination(
    navController: NavHostController,
    dependencies: HostAppDependencies
) {
    composable<AdvancedRoute> {
        val vm: AdvancedViewModel = viewModel(
            factory = hostVmFactory {
                AdvancedViewModel(
                    statusGateway = dependencies.statusGateway,
                    launcherGateway = dependencies.launcherGateway,
                    trustGateway = dependencies.trustGateway,
                    prefsGateway = dependencies.prefsGateway
                )
            }
        )
        val clipLabel = stringResource(R.string.advanced_diagnostics_clip_label)
        AdvancedScreen(
            viewModel = vm,
            onOpenUrl = dependencies.openUrl,
            onLaunchIntent = dependencies.launchIntent,
            onCopyDiagnostics = { text -> dependencies.copyText(clipLabel, text) },
            onShareDiagnostics = dependencies.shareText,
            onResetCompleted = {
                navController.navigate(FirstRunRoute) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            },
            appVersion = dependencies.appVersion,
            onOpenPrivacyAndLicences = {
                navController.navigate(HostPrivacyAndLicencesRoute) {
                    launchSingleTop = true
                }
            }
        )
    }
}

private fun NavGraphBuilder.addPrivacyAndLicencesDestination(
    navController: NavHostController,
    dependencies: HostAppDependencies
) {
    composable<HostPrivacyAndLicencesRoute> {
        HostPrivacyAndLicencesScreen(
            appVersion = dependencies.appVersion,
            onBack = { navController.popBackStack() }
        )
    }
}
