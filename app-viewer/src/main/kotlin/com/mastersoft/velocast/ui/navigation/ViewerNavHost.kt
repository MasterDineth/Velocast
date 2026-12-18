package com.mastersoft.velocast.ui.navigation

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
import com.mastersoft.velocast.SESSION_THUMB_CACHE_DIR
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.screens.AddDeviceScreen
import com.mastersoft.velocast.ui.screens.ConnectingScreen
import com.mastersoft.velocast.ui.screens.DeviceDetailsScreen
import com.mastersoft.velocast.ui.screens.DevicesScreen
import com.mastersoft.velocast.ui.screens.DiagnosticsScreen
import com.mastersoft.velocast.ui.screens.FileRecoveryScreen
import com.mastersoft.velocast.ui.screens.MirrorViewerScreen
import com.mastersoft.velocast.ui.screens.OnboardingScreen
import com.mastersoft.velocast.ui.screens.PrepareCheckScreen
import com.mastersoft.velocast.ui.screens.PrivacyAndLicencesScreen
import com.mastersoft.velocast.ui.screens.RescueGuideScreen
import com.mastersoft.velocast.ui.screens.SettingsScreen
import com.mastersoft.velocast.ui.viewmodel.AddDeviceViewModel
import com.mastersoft.velocast.ui.viewmodel.ConnectingViewModel
import com.mastersoft.velocast.ui.viewmodel.DeviceDetailsViewModel
import com.mastersoft.velocast.ui.viewmodel.DevicesViewModel
import com.mastersoft.velocast.ui.viewmodel.DiagnosticsViewModel
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryViewModel
import com.mastersoft.velocast.ui.viewmodel.MirrorViewerViewModel
import com.mastersoft.velocast.ui.viewmodel.OnboardingViewModel
import com.mastersoft.velocast.ui.viewmodel.PrepareCheckViewModel
import com.mastersoft.velocast.ui.viewmodel.RescueGuideViewModel
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel
import java.io.File
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Top-level Compose Navigation graph and adaptive window-size shell for `:app-viewer`. */
@Composable
fun ViewerNavHost(
    windowSizeClass: WindowSizeClass,
    dependencies: ViewerAppDependencies,
    startDestination: Any = DevicesRoute,
    navController: NavHostController = rememberNavController(),
    openFileRecoveryNonce: Int = 0,
    modifier: Modifier = Modifier,
    nowMs: () -> Long = SystemClock::elapsedRealtime,
    onExitApp: (() -> Unit)? = null
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val prefs by dependencies.settingsGateway.preferencesFlow.collectAsStateWithLifecycle()
    val fileRecoveryEnabled = prefs.fileRecoveryEnabled
    val isTopLevel = destination.isTopLevelDestination(fileRecoveryEnabled)
    val isMirrorViewer = destination?.hasRoute<ViewerRoute>() == true
    val hideTopBar = destination == null || destination.hasRoute<OnboardingRoute>() ||
        isMirrorViewer || destination.hasRoute<FileRecoveryRoute>()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedMessage = stringResource(R.string.diagnostics_copied_feedback)
    val exitHint = stringResource(R.string.viewer_back_again_to_exit)
    val context = LocalContext.current
    val haptics = rememberVeloCastHaptics()
    val rootBackGuard = remember(nowMs) { DoubleBackGuard(nowMs = nowMs) }
    val showMessage: (String) -> Unit = { msg ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = msg, withDismissAction = true)
        }
    }
    val notifyDiagnosticsCopied: () -> Unit = {
        dependencies.sessionGateway.copyDiagnostics()
        showMessage(copiedMessage)
    }

    val isAtRootDevices = destination?.hasRoute<DevicesRoute>() == true &&
        navController.previousBackStackEntry == null
    BackHandler(enabled = isAtRootDevices) {
        if (rootBackGuard.onBackPressed()) {
            onExitApp?.invoke() ?: context.findHostActivity()?.finish()
        } else {
            haptics.tick()
            showMessage(exitHint)
        }
    }

    ViewerAdaptiveScaffold(
        destination = destination,
        widthSizeClass = windowSizeClass.widthSizeClass,
        fileRecoveryEnabled = fileRecoveryEnabled,
        isTopLevel = isTopLevel,
        isMirrorViewer = isMirrorViewer,
        hideTopBar = hideTopBar,
        snackbarHostState = snackbarHostState,
        onNavigateBack = { navController.popBackStack() },
        onSelectTab = { navigateTopLevel(navController, it) },
        modifier = modifier
    ) {
        ViewerNavGraph(
            navController = navController,
            startDestination = startDestination,
            widthSizeClass = windowSizeClass.widthSizeClass,
            dependencies = dependencies,
            openFileRecoveryNonce = openFileRecoveryNonce,
            fileRecoveryEnabled = fileRecoveryEnabled,
            onShowMessage = showMessage,
            onNotifyDiagnosticsCopied = notifyDiagnosticsCopied
        )
    }
}

@Composable
private fun RecoveryDeepLinkEffect(
    openFileRecoveryNonce: Int,
    navController: NavHostController,
    fileRecoveryEnabled: Boolean
) {
    LaunchedEffect(openFileRecoveryNonce) {
        if (openFileRecoveryNonce > 0) {
            val onRecovery = navController.currentBackStackEntry
                ?.destination
                ?.hasRoute<FileRecoveryRoute>() == true
            if (!onRecovery) {
                if (fileRecoveryEnabled) {
                    navigateTopLevel(navController, TopLevelTab.Files)
                } else {
                    navController.navigate(FileRecoveryRoute()) { launchSingleTop = true }
                }
            }
        }
    }
}

@Composable
private fun ViewerNavGraph(
    navController: NavHostController,
    startDestination: Any,
    widthSizeClass: androidx.compose.material3.windowsizeclass.WindowWidthSizeClass,
    dependencies: ViewerAppDependencies,
    openFileRecoveryNonce: Int,
    fileRecoveryEnabled: Boolean,
    onShowMessage: (String) -> Unit,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    RecoveryDeepLinkEffect(openFileRecoveryNonce, navController, fileRecoveryEnabled)
    val coordinatorState by dependencies.sessionGateway.coordinatorState
        .collectAsStateWithLifecycle()
    val copiedMessage = stringResource(R.string.diagnostics_copied_feedback)

    LaunchedEffect(coordinatorState) {
        val active = coordinatorState as? CoordinatorState.Active ?: return@LaunchedEffect
        val currentDestination = navController.currentBackStackEntry?.destination
        val onSessionOrOnboarding = currentDestination != null && (
            currentDestination.hasRoute<ConnectingRoute>() ||
                currentDestination.hasRoute<ViewerRoute>() ||
                currentDestination.hasRoute<FileRecoveryRoute>() ||
                currentDestination.hasRoute<OnboardingRoute>()
            )
        if (!onSessionOrOnboarding) {
            navController.navigate(ConnectingRoute(active.device.id)) {
                launchSingleTop = true
            }
        }
    }

    val reduceMotion = VeloCastTheme.motion.reduceMotion
    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = { viewerEnterTransition(reduceMotion) },
        exitTransition = { viewerExitTransition(reduceMotion) },
        popEnterTransition = { viewerPopEnterTransition(reduceMotion) },
        popExitTransition = { viewerPopExitTransition(reduceMotion) }
    ) {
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
            onShowMessage = onShowMessage,
            onNotifyDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
        fileRecoveryDestination(
            navController = navController,
            dependencies = dependencies,
            onShowMessage = onShowMessage,
            onNotifyDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
        utilityDestinations(
            navController = navController,
            dependencies = dependencies,
            onShowCopiedSnackbar = { onShowMessage(copiedMessage) }
        )
    }
}

private fun NavGraphBuilder.onboardingAndDevicesDestinations(
    navController: NavHostController,
    widthSizeClass: androidx.compose.material3.windowsizeclass.WindowWidthSizeClass,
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
        val prefs by dependencies.settingsGateway.preferencesFlow.collectAsStateWithLifecycle()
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
            onShowDiagnosticsCopied = onNotifyDiagnosticsCopied,
            fileRecoveryEnabled = prefs.fileRecoveryEnabled,
            onNavigateToFileRecovery = { navController.navigate(FileRecoveryRoute(it)) }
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
                    copyDiagnostics = { dependencies.sessionGateway.copyDiagnostics() },
                    recordDiagnosticEvent = dependencies.diagnosticsGateway::recordEvent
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
                    sessionGateway = dependencies.sessionGateway,
                    fileRecoveryEnabledFlow = dependencies.settingsGateway.preferencesFlow.map {
                        it.fileRecoveryEnabled
                    }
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
            onShowDiagnosticsCopied = onNotifyDiagnosticsCopied,
            onNavigateToFileRecovery = { navController.navigate(FileRecoveryRoute(it)) }
        )
    }
}

private fun NavGraphBuilder.connectingAndViewerDestinations(
    navController: NavHostController,
    dependencies: ViewerAppDependencies,
    onShowMessage: (String) -> Unit,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    composable<ConnectingRoute> { entry ->
        val route = entry.toRoute<ConnectingRoute>()
        val vm: ConnectingViewModel = viewModel(
            factory = singleFactory {
                ConnectingViewModel(
                    deviceId = route.deviceId,
                    deviceStore = dependencies.deviceStore,
                    sessionGateway = dependencies.sessionGateway
                )
            }
        )
        val deviceRemovedMessage = stringResource(R.string.device_removed_feedback)
        ConnectingScreen(
            viewModel = vm,
            onStreamingReady = { deviceId ->
                navController.navigate(ViewerRoute(deviceId)) {
                    popUpTo<ConnectingRoute> { inclusive = true }
                }
            },
            onReturnToDevices = { returnToDevices(navController) },
            onNavigateToRescueGuide = { navController.navigate(RescueGuideRoute) },
            onNavigateToAddDevice = { option ->
                navController.navigate(AddDeviceRoute(option.name))
            },
            onNavigateToSettings = { navigateTopLevel(navController, TopLevelTab.Settings) },
            onShowDiagnosticsCopied = onNotifyDiagnosticsCopied,
            onDeviceRemoved = { onShowMessage(deviceRemovedMessage) }
        )
    }
    composable<ViewerRoute> { entry ->
        val route = entry.toRoute<ViewerRoute>()
        val vm: MirrorViewerViewModel = viewModel(
            factory = singleFactory {
                MirrorViewerViewModel(
                    deviceId = route.deviceId,
                    deviceStore = dependencies.deviceStore,
                    mirrorGateway = dependencies.mirrorGateway,
                    copyDiagnosticsAction = { dependencies.sessionGateway.copyDiagnostics() }
                )
            }
        )
        MirrorViewerScreen(
            viewModel = vm,
            onReturnToDevices = { returnToDevices(navController) },
            onNavigateToRescueGuide = { navController.navigate(RescueGuideRoute) },
            onNavigateToSettings = { navigateTopLevel(navController, TopLevelTab.Settings) },
            onNavigateToAddDevice = { option ->
                navController.navigate(AddDeviceRoute(option.name))
            },
            onShowMessage = onShowMessage,
            onShowDiagnosticsCopied = onNotifyDiagnosticsCopied
        )
    }
}

private fun NavGraphBuilder.fileRecoveryDestination(
    navController: NavHostController,
    dependencies: ViewerAppDependencies,
    onShowMessage: (String) -> Unit,
    onNotifyDiagnosticsCopied: () -> Unit
) {
    composable<FileRecoveryRoute> { entry ->
        val route = entry.toRoute<FileRecoveryRoute>()
        val cacheDir = LocalContext.current.cacheDir
        val deviceRemovedMessage = stringResource(R.string.device_removed_feedback)
        val vm: FileRecoveryViewModel = viewModel(
            factory = singleFactory {
                FileRecoveryViewModel(
                    deviceId = route.deviceId,
                    deviceStore = dependencies.deviceStore,
                    gateway = dependencies.fileRecoveryGateway,
                    copyDiagnosticsAction = { dependencies.sessionGateway.copyDiagnostics() },
                    recordDiagnosticEvent = { cat, msg, lvl ->
                        dependencies.diagnosticsGateway.recordEvent(cat, msg, lvl)
                    },
                    notifier = dependencies.recoveryTransferNotifier,
                    thumbnailCacheDir = File(cacheDir, SESSION_THUMB_CACHE_DIR),
                    disconnectSessionAction = { dependencies.sessionGateway.disconnect() }
                )
            }
        )
        FileRecoveryScreen(
            viewModel = vm,
            onNavigateToRescueGuide = { navController.navigate(RescueGuideRoute) },
            onNavigateToAddDevice = { option ->
                navController.navigate(AddDeviceRoute(option.name))
            },
            onShowDiagnosticsCopied = onNotifyDiagnosticsCopied,
            onReturnToDevices = { returnToDevices(navController) },
            onDeviceRemoved = { onShowMessage(deviceRemovedMessage) }
        )
    }
}

private fun NavGraphBuilder.utilityDestinations(
    navController: NavHostController,
    dependencies: ViewerAppDependencies,
    onShowCopiedSnackbar: () -> Unit
) {
    composable<RescueGuideRoute> {
        val vm: RescueGuideViewModel = viewModel(factory = singleFactory { RescueGuideViewModel() })
        RescueGuideScreen(
            viewModel = vm,
            onPairWithUsb = { navController.navigate(AddDeviceRoute(PairingOption.USB.name)) },
            onOpenAddDevice = { navController.navigate(AddDeviceRoute()) },
            onOpenDevices = { navigateTopLevel(navController, TopLevelTab.Devices) }
        )
    }
    composable<SettingsRoute> {
        val vm: SettingsViewModel = viewModel(
            factory = singleFactory {
                SettingsViewModel(
                    deviceStore = dependencies.deviceStore,
                    settingsGateway = dependencies.settingsGateway,
                    appVersion = dependencies.appVersion
                )
            }
        )
        SettingsScreen(
            viewModel = vm,
            onReopenOnboarding = { navController.navigate(OnboardingRoute) },
            onOpenDiagnostics = { navController.navigate(DiagnosticsRoute) },
            onOpenPrivacyAndLicences = { navController.navigate(PrivacyAndLicencesRoute) }
        )
    }
    composable<PrivacyAndLicencesRoute> {
        PrivacyAndLicencesScreen(appVersion = dependencies.appVersion)
    }
    composable<DiagnosticsRoute> {
        val vm: DiagnosticsViewModel = viewModel(
            factory = singleFactory {
                DiagnosticsViewModel(diagnosticsGateway = dependencies.diagnosticsGateway)
            }
        )
        DiagnosticsScreen(
            viewModel = vm,
            onShowCopiedFeedback = onShowCopiedSnackbar,
            onNavigateToRescueGuide = { navController.navigate(RescueGuideRoute) },
            onNavigateToAddDevice = { option ->
                navController.navigate(AddDeviceRoute(option.name))
            },
            onNavigateToSettings = { navigateTopLevel(navController, TopLevelTab.Settings) }
        )
    }
}

private fun returnToDevices(navController: NavHostController) {
    val popped = navController.popBackStack<DevicesRoute>(inclusive = false)
    if (!popped) {
        navController.navigate(DevicesRoute) {
            popUpTo(navController.graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }
}

private inline fun <reified VM : ViewModel> singleFactory(
    crossinline create: () -> VM
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}
