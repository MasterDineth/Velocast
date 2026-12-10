package com.mastersoft.velocast.host.ui.navigation

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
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
import kotlinx.coroutines.launch

/** Top-level Compose Navigation graph and adaptive WindowSizeClass shell for `:app-host`. */
@Composable
fun HostNavHost(
    windowSizeClass: WindowSizeClass,
    dependencies: HostAppDependencies,
    startDestination: Any,
    modifier: Modifier = Modifier,
    pendingTarget: HostLaunchTarget? = null,
    onTargetConsumed: () -> Unit = {},
    navController: NavHostController = rememberNavController(),
    nowMs: () -> Long = SystemClock::elapsedRealtime,
    onExitApp: (() -> Unit)? = null
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val isTopLevel = destination.isHostTopLevelDestination()
    val hideTopBar = destination == null ||
        destination.hasRoute<FirstRunRoute>() ||
        destination.hasRoute<PairingHelperRoute>()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val exitHint = stringResource(R.string.host_back_again_to_exit)
    val context = LocalContext.current
    val haptics = rememberVeloCastHaptics()
    val rootBackGuard = remember(nowMs) { HostDoubleBackGuard(nowMs = nowMs) }

    val isAtRootTopLevel = isTopLevel && navController.previousBackStackEntry == null
    BackHandler(enabled = isAtRootTopLevel) {
        if (rootBackGuard.onBackPressed()) {
            onExitApp?.invoke() ?: context.findHostActivity()?.finish()
        } else {
            haptics.tick()
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message = exitHint, withDismissAction = true)
            }
        }
    }

    LaunchedEffect(pendingTarget) {
        if (pendingTarget != null) {
            navController.navigate(resolveHostRoute(pendingTarget)) {
                launchSingleTop = true
            }
            onTargetConsumed()
        }
    }

    HostAdaptiveScaffold(
        destination = destination,
        widthSizeClass = windowSizeClass.widthSizeClass,
        isTopLevel = isTopLevel,
        hideTopBar = hideTopBar,
        snackbarHostState = snackbarHostState,
        onNavigateBack = { navController.popBackStack() },
        onSelectTab = { tab -> navigateHostTopLevel(navController, tab.route) },
        modifier = modifier
    ) {
        HostNavGraph(
            navController = navController,
            startDestination = startDestination,
            dependencies = dependencies,
            snackbarHostState = snackbarHostState
        )
    }
}

@Composable
private fun HostNavGraph(
    navController: NavHostController,
    startDestination: Any,
    dependencies: HostAppDependencies,
    snackbarHostState: SnackbarHostState
) {
    val reduceMotion = VeloCastTheme.motion.reduceMotion
    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = { hostEnterTransition(reduceMotion) },
        exitTransition = { hostExitTransition(reduceMotion) },
        popEnterTransition = { hostPopEnterTransition(reduceMotion) },
        popExitTransition = { hostPopExitTransition(reduceMotion) }
    ) {
        addFirstRunDestination(navController, dependencies)
        addPrepareDestination(navController, dependencies, snackbarHostState)
        addPairingDestination(navController, dependencies, snackbarHostState)
        addStatusDestination(navController, dependencies, snackbarHostState)
        addAdvancedDestination(navController, dependencies, snackbarHostState)
        addPrivacyAndLicencesDestination(dependencies)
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
    dependencies: HostAppDependencies,
    snackbarHostState: SnackbarHostState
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
            onNavigateToStatus = { navigateHostTopLevel(navController, StatusRoute) },
            snackbarHostState = snackbarHostState
        )
    }
}

private fun NavGraphBuilder.addPairingDestination(
    navController: NavHostController,
    dependencies: HostAppDependencies,
    snackbarHostState: SnackbarHostState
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
            onPairingCompleted = { navController.popBackStack() },
            snackbarHostState = snackbarHostState
        )
    }
}

private fun NavGraphBuilder.addStatusDestination(
    navController: NavHostController,
    dependencies: HostAppDependencies,
    snackbarHostState: SnackbarHostState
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
            onNavigateToAdvanced = { navigateHostTopLevel(navController, AdvancedRoute) },
            snackbarHostState = snackbarHostState
        )
    }
}

private fun NavGraphBuilder.addAdvancedDestination(
    navController: NavHostController,
    dependencies: HostAppDependencies,
    snackbarHostState: SnackbarHostState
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
            },
            snackbarHostState = snackbarHostState
        )
    }
}

private fun NavGraphBuilder.addPrivacyAndLicencesDestination(dependencies: HostAppDependencies) {
    composable<HostPrivacyAndLicencesRoute> {
        HostPrivacyAndLicencesScreen(appVersion = dependencies.appVersion)
    }
}
