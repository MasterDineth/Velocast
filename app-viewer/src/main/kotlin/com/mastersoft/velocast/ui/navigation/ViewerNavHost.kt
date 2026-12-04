package com.mastersoft.velocast.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.screens.AddDeviceScreen
import com.mastersoft.velocast.ui.screens.ConnectingScreen
import com.mastersoft.velocast.ui.screens.DeviceDetailsScreen
import com.mastersoft.velocast.ui.screens.DevicesScreen
import com.mastersoft.velocast.ui.screens.DiagnosticsScreen
import com.mastersoft.velocast.ui.screens.OnboardingScreen
import com.mastersoft.velocast.ui.screens.PrepareCheckScreen
import com.mastersoft.velocast.ui.screens.RescueGuideScreen
import com.mastersoft.velocast.ui.screens.SettingsScreen
import com.mastersoft.velocast.ui.screens.ViewerBridgeScreen
import com.mastersoft.velocast.ui.viewmodel.AddDeviceViewModel
import com.mastersoft.velocast.ui.viewmodel.DeviceDetailsViewModel
import com.mastersoft.velocast.ui.viewmodel.DevicesViewModel
import com.mastersoft.velocast.ui.viewmodel.OnboardingViewModel
import com.mastersoft.velocast.ui.viewmodel.PrepareCheckViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Top-level Compose Navigation graph and adaptive window-size shell for `:app-viewer`. */
@Composable
fun ViewerNavHost(
    windowSizeClass: WindowSizeClass,
    dependencies: ViewerAppDependencies,
    startDestination: Any = DevicesRoute,
    navController: NavHostController = rememberNavController(),
    modifier: Modifier = Modifier
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val isTopLevel = destination.isTopLevelDestination()
    val showTopBar = destination != null && !destination.hasRoute<OnboardingRoute>()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.diagnostics_copied_feedback)

    val notifyDiagnosticsCopied: () -> Unit = {
        dependencies.sessionGateway.copyDiagnostics()
        scope.launch { snackbarHostState.showSnackbar(copiedMessage) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            if (showTopBar) {
                ViewerTopBar(
                    title = resolveTopBarTitle(destination, context),
                    canNavigateBack = !isTopLevel,
                    onBack = { navController.popBackStack() }
                )
            }
        },
        bottomBar = {
            if (isTopLevel && windowSizeClass.widthSizeClass == WindowWidthSizeClass.Compact) {
                ViewerBottomBar(
                    destination = destination,
                    onSelectTab = { tab -> navigateTopLevel(navController, tab) }
                )
            }
        }
    ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (isTopLevel && windowSizeClass.widthSizeClass != WindowWidthSizeClass.Compact) {
                ViewerNavigationRail(
                    destination = destination,
                    onSelectTab = { tab -> navigateTopLevel(navController, tab) }
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                ViewerNavGraph(
                    navController = navController,
                    startDestination = startDestination,
                    widthSizeClass = windowSizeClass.widthSizeClass,
                    dependencies = dependencies,
                    onNotifyDiagnosticsCopied = notifyDiagnosticsCopied
                )
            }
        }
    }
}

@Composable
private fun ViewerNavGraph(
    navController: NavHostController,
    startDestination: Any,
    widthSizeClass: WindowWidthSizeClass,
    dependencies: ViewerAppDependencies,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    val coordinatorState by dependencies.sessionGateway.coordinatorState
        .collectAsStateWithLifecycle()
    val autoConnectEnabled by dependencies.sessionGateway.autoConnectEnabled
        .collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(coordinatorState) {
        val active = coordinatorState as? CoordinatorState.Active ?: return@LaunchedEffect
        val currentDestination = navController.currentBackStackEntry?.destination
        val onSessionOrOnboarding = currentDestination != null && (
            currentDestination.hasRoute<ConnectingRoute>() ||
                currentDestination.hasRoute<ViewerRoute>() ||
                currentDestination.hasRoute<OnboardingRoute>()
            )
        if (!onSessionOrOnboarding) {
            navController.navigate(ConnectingRoute(active.device.id)) {
                launchSingleTop = true
            }
        }
    }

    NavHost(navController = navController, startDestination = startDestination) {
        onboardingAndDevicesDestinations(
            navController = navController,
            widthSizeClass = widthSizeClass,
            dependencies = dependencies,
            onNotifyDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
        addDeviceDestination(navController, dependencies, onNotifyDiagnosticsCopied)
        prepareAndDetailsDestinations(navController, dependencies, onNotifyDiagnosticsCopied)
        connectingAndViewerDestinations(
            navController = navController,
            dependencies = dependencies,
            coordinatorState = coordinatorState,
            scope = scope,
            onNotifyDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
        utilityDestinations(
            navController = navController,
            dependencies = dependencies,
            autoConnectEnabled = autoConnectEnabled,
            onNotifyDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
    }
}

private fun NavGraphBuilder.onboardingAndDevicesDestinations(
    navController: NavHostController,
    widthSizeClass: WindowWidthSizeClass,
    dependencies: ViewerAppDependencies,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    composable<OnboardingRoute> {
        val vm: OnboardingViewModel = viewModel(
            factory = singleFactory { OnboardingViewModel(dependencies.onboardingGateway) }
        )
        OnboardingScreen(
            viewModel = vm,
            onFinished = {
                navController.navigate(DevicesRoute) {
                    popUpTo<OnboardingRoute> { inclusive = true }
                }
            }
        )
    }
    composable<DevicesRoute> {
        val vm: DevicesViewModel = viewModel(
            factory = singleFactory {
                DevicesViewModel(dependencies.deviceStore, dependencies.sessionGateway)
            }
        )
        DevicesScreen(
            viewModel = vm,
            widthSizeClass = widthSizeClass,
            onNavigateToAddDevice = { navController.navigate(AddDeviceRoute()) },
            onNavigateToUsbPairing = {
                navController.navigate(AddDeviceRoute(PairingOption.USB.name))
            },
            onNavigateToDeviceDetails = { navController.navigate(DeviceDetailsRoute(it)) },
            onNavigateToPrepareCheck = { navController.navigate(PrepareCheckRoute(it)) },
            onNavigateToConnecting = { navController.navigate(ConnectingRoute(it)) },
            onNavigateToRescueGuide = { navigateTopLevel(navController, TopLevelTab.Guide) },
            onNavigateToSettings = { navigateTopLevel(navController, TopLevelTab.Settings) },
            onShowDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
    }
}

private fun NavGraphBuilder.addDeviceDestination(
    navController: NavHostController,
    dependencies: ViewerAppDependencies,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    composable<AddDeviceRoute> { entry ->
        val route = entry.toRoute<AddDeviceRoute>()
        val initialOption = PairingOption.entries.firstOrNull { it.name == route.initialOption }
            ?: PairingOption.QR
        val vm: AddDeviceViewModel = viewModel(
            factory = singleFactory {
                AddDeviceViewModel(
                    pairingGateway = dependencies.pairingGateway,
                    initialOption = initialOption,
                    copyDiagnostics = { dependencies.sessionGateway.copyDiagnostics() }
                )
            }
        )
        AddDeviceScreen(
            viewModel = vm,
            onNavigateToPrepareCheck = { navController.navigate(PrepareCheckRoute(it)) },
            onNavigateToRescueGuide = { navController.navigate(RescueGuideRoute) },
            onShowDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
    }
}

private fun NavGraphBuilder.prepareAndDetailsDestinations(
    navController: NavHostController,
    dependencies: ViewerAppDependencies,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    composable<PrepareCheckRoute> { entry ->
        val route = entry.toRoute<PrepareCheckRoute>()
        val vm: PrepareCheckViewModel = viewModel(
            factory = singleFactory {
                PrepareCheckViewModel(
                    deviceId = route.deviceId,
                    deviceStore = dependencies.deviceStore,
                    prepareGateway = dependencies.prepareGateway,
                    copyDiagnostics = { dependencies.sessionGateway.copyDiagnostics() }
                )
            }
        )
        PrepareCheckScreen(
            viewModel = vm,
            onNavigateToDeviceDetails = { deviceId ->
                navController.navigate(DeviceDetailsRoute(deviceId)) {
                    popUpTo<DevicesRoute> { inclusive = false }
                }
            },
            onNavigateToRescueGuide = { navController.navigate(RescueGuideRoute) },
            onShowDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
    }
    composable<DeviceDetailsRoute> { entry ->
        val route = entry.toRoute<DeviceDetailsRoute>()
        val vm: DeviceDetailsViewModel = viewModel(
            factory = singleFactory {
                DeviceDetailsViewModel(
                    deviceId = route.deviceId,
                    deviceStore = dependencies.deviceStore,
                    sessionGateway = dependencies.sessionGateway
                )
            }
        )
        DeviceDetailsScreen(
            viewModel = vm,
            onNavigateBack = { navController.popBackStack() },
            onNavigateToConnecting = { navController.navigate(ConnectingRoute(it)) },
            onNavigateToPrepareCheck = { navController.navigate(PrepareCheckRoute(it)) },
            onNavigateToUnlockHelper = { navigateTopLevel(navController, TopLevelTab.Settings) },
            onNavigateToRescueGuide = { navController.navigate(RescueGuideRoute) },
            onNavigateToUsbPairing = {
                navController.navigate(AddDeviceRoute(PairingOption.USB.name))
            },
            onShowDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
    }
}

private fun NavGraphBuilder.connectingAndViewerDestinations(
    navController: NavHostController,
    dependencies: ViewerAppDependencies,
    coordinatorState: CoordinatorState,
    scope: CoroutineScope,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    composable<ConnectingRoute> { entry ->
        val route = entry.toRoute<ConnectingRoute>()
        val deviceName = dependencies.deviceStore.get(route.deviceId)?.displayName
            ?: stringResource(R.string.devices_unknown_model)
        ConnectingScreen(
            deviceName = deviceName,
            coordinatorState = coordinatorState,
            onStreamingReady = {
                navController.navigate(ViewerRoute(route.deviceId)) {
                    popUpTo<ConnectingRoute> { inclusive = true }
                }
            },
            onCancel = {
                scope.launch { dependencies.sessionGateway.disconnect() }
                navController.popBackStack()
            },
            onErrorFix = { action ->
                handleConnectingErrorFix(
                    action = action,
                    deviceId = route.deviceId,
                    navController = navController,
                    dependencies = dependencies,
                    scope = scope,
                    onNotifyDiagnosticsCopied = onNotifyDiagnosticsCopied
                )
            },
            onCopyDiagnostics = onNotifyDiagnosticsCopied
        )
    }
    composable<ViewerRoute> { entry ->
        val route = entry.toRoute<ViewerRoute>()
        val deviceName = dependencies.deviceStore.get(route.deviceId)?.displayName
            ?: stringResource(R.string.devices_unknown_model)
        ViewerBridgeScreen(
            deviceName = deviceName,
            onOpenMirrorSurface = { dependencies.onOpenMirrorSurface(route.deviceId) },
            onDisconnect = {
                scope.launch { dependencies.sessionGateway.disconnect() }
                navController.popBackStack(DevicesRoute, inclusive = false)
            }
        )
    }
}

private fun NavGraphBuilder.utilityDestinations(
    navController: NavHostController,
    dependencies: ViewerAppDependencies,
    autoConnectEnabled: Boolean,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    composable<RescueGuideRoute> {
        RescueGuideScreen(
            onPairWithUsb = { navController.navigate(AddDeviceRoute(PairingOption.USB.name)) }
        )
    }
    composable<SettingsRoute> {
        SettingsScreen(
            autoConnectEnabled = autoConnectEnabled,
            onAutoConnectChanged = dependencies.sessionGateway::setAutoConnectEnabled,
            onReopenOnboarding = { navController.navigate(OnboardingRoute) },
            onOpenDiagnostics = { navController.navigate(DiagnosticsRoute) }
        )
    }
    composable<DiagnosticsRoute> {
        DiagnosticsScreen(
            entries = dependencies.diagnosticEntriesProvider(),
            onCopy = { onNotifyDiagnosticsCopied() },
            onShare = dependencies.onShareDiagnostics
        )
    }
}

private fun handleConnectingErrorFix(
    action: ErrorFixAction,
    deviceId: String,
    navController: NavHostController,
    dependencies: ViewerAppDependencies,
    scope: CoroutineScope,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    when (action) {
        ErrorFixAction.OpenRescueGuide -> navController.navigate(RescueGuideRoute)

        ErrorFixAction.ConnectUsb ->
            navController.navigate(AddDeviceRoute(PairingOption.USB.name))

        ErrorFixAction.OpenAddDevice -> navController.navigate(AddDeviceRoute())

        ErrorFixAction.Retry -> dependencies.sessionGateway.retryNow()

        ErrorFixAction.CopyDiagnostics -> onNotifyDiagnosticsCopied()

        ErrorFixAction.OpenUnlockHelper ->
            navigateTopLevel(navController, TopLevelTab.Settings)

        ErrorFixAction.WakeDevice ->
            scope.launch { dependencies.sessionGateway.wakeDevice(deviceId) }

        ErrorFixAction.GiveUp -> {
            scope.launch { dependencies.sessionGateway.disconnect() }
            navController.popBackStack()
        }
    }
}

private inline fun <reified VM : ViewModel> singleFactory(
    crossinline create: () -> VM
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}
