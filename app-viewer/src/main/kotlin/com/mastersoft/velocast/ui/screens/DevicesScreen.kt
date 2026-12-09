package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mastersoft.velocast.FeatureFlags
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.DeviceCard
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.components.EmptyState
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.ui.components.ForgetDeviceDialog
import com.mastersoft.velocast.ui.components.RenameDeviceDialog
import com.mastersoft.velocast.ui.components.ViewerErrorPanel
import com.mastersoft.velocast.ui.components.formatLastSeenText
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.LocalViewerBottomOverlayPadding
import com.mastersoft.velocast.ui.viewmodel.DeviceDetailsUiState
import com.mastersoft.velocast.ui.viewmodel.DeviceListItemUi
import com.mastersoft.velocast.ui.viewmodel.DevicesEvent
import com.mastersoft.velocast.ui.viewmodel.DevicesUiState
import com.mastersoft.velocast.ui.viewmodel.DevicesViewModel

private const val LIST_PANE_WEIGHT = 0.44f
private const val DETAIL_PANE_WEIGHT = 0.56f
private const val SKELETON_CARD_COUNT = 2
private const val SKELETON_TITLE_WIDTH_FRACTION = 0.55f
private const val SKELETON_BODY_WIDTH_FRACTION = 0.8f
private val SkeletonLineHeight = 16.dp
private val SkeletonButtonHeight = 48.dp
private val BannerCornerRadius = 16.dp

/** Stateful Devices home screen collecting [DevicesViewModel]. */
@Composable
fun DevicesScreen(
    viewModel: DevicesViewModel,
    widthSizeClass: WindowWidthSizeClass,
    onNavigateToAddDevice: () -> Unit,
    onNavigateToUsbPairing: () -> Unit,
    onNavigateToDeviceDetails: (String) -> Unit,
    onNavigateToPrepareCheck: (String) -> Unit,
    onNavigateToConnecting: (String) -> Unit,
    onNavigateToRescueGuide: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onShowDiagnosticsCopied: () -> Unit,
    modifier: Modifier = Modifier,
    fileRecoveryEnabled: Boolean = FeatureFlags.FILE_RECOVERY,
    onNavigateToFileRecovery: (String) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                DevicesEvent.NavigateToAddDevice -> onNavigateToAddDevice()
                DevicesEvent.NavigateToUsbPairing -> onNavigateToUsbPairing()
                is DevicesEvent.NavigateToDeviceDetails -> onNavigateToDeviceDetails(event.deviceId)
                is DevicesEvent.NavigateToConnecting -> onNavigateToConnecting(event.deviceId)
                DevicesEvent.NavigateToRescueGuide -> onNavigateToRescueGuide()
                DevicesEvent.NavigateToSettings -> onNavigateToSettings()
                DevicesEvent.ShowDiagnosticsCopied -> onShowDiagnosticsCopied()
            }
        }
    }

    DevicesContent(
        state = state,
        widthSizeClass = widthSizeClass,
        onConnect = viewModel::onConnect,
        onSelectDevice = viewModel::onSelectDevice,
        onOpenDetails = { deviceId ->
            if (widthSizeClass == WindowWidthSizeClass.Expanded) {
                viewModel.onSelectDevice(deviceId)
            } else {
                viewModel.onOpenDetails(deviceId)
            }
        },
        onAddDevice = viewModel::onAddDevice,
        onToggleAutoConnect = viewModel::onToggleAutoConnect,
        onStartRename = viewModel::setRenameDevice,
        onConfirmRename = viewModel::onConfirmRename,
        onDismissRename = { viewModel.setRenameDevice(null) },
        onStartForget = viewModel::setForgetDevice,
        onConfirmForget = viewModel::onConfirmForget,
        onDismissForget = { viewModel.setForgetDevice(null) },
        onErrorFix = viewModel::onErrorFix,
        onCopyDiagnostics = viewModel::onCopyDiagnostics,
        onOpenPrepareCheck = onNavigateToPrepareCheck,
        onOpenUnlockHelper = onNavigateToSettings,
        onOpenRescueGuide = onNavigateToRescueGuide,
        modifier = modifier,
        fileRecoveryEnabled = fileRecoveryEnabled,
        onOpenFileRecovery = onNavigateToFileRecovery
    )
}

/** Stateless Devices screen supporting loading, empty, list, and expanded list-detail modes. */
@Composable
fun DevicesContent(
    state: DevicesUiState,
    widthSizeClass: WindowWidthSizeClass,
    onConnect: (String) -> Unit,
    onSelectDevice: (String) -> Unit,
    onOpenDetails: (String) -> Unit,
    onAddDevice: () -> Unit,
    onToggleAutoConnect: (Boolean) -> Unit,
    onStartRename: (String) -> Unit,
    onConfirmRename: (String, String) -> Unit,
    onDismissRename: () -> Unit,
    onStartForget: (String) -> Unit,
    onConfirmForget: (String) -> Unit,
    onDismissForget: () -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    onOpenPrepareCheck: (String) -> Unit,
    onOpenUnlockHelper: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRescueGuide: () -> Unit = {},
    fileRecoveryEnabled: Boolean = FeatureFlags.FILE_RECOVERY,
    onOpenFileRecovery: (String) -> Unit = {}
) {
    Box(modifier = modifier.fillMaxSize()) {
        DevicesBody(
            state = state,
            widthSizeClass = widthSizeClass,
            onConnect = onConnect,
            onSelectDevice = onSelectDevice,
            onOpenDetails = onOpenDetails,
            onAddDevice = onAddDevice,
            onToggleAutoConnect = onToggleAutoConnect,
            onStartRename = onStartRename,
            onConfirmRename = onConfirmRename,
            onDismissRename = onDismissRename,
            onStartForget = onStartForget,
            onConfirmForget = onConfirmForget,
            onDismissForget = onDismissForget,
            onErrorFix = onErrorFix,
            onCopyDiagnostics = onCopyDiagnostics,
            onOpenPrepareCheck = onOpenPrepareCheck,
            onOpenUnlockHelper = onOpenUnlockHelper,
            onOpenRescueGuide = onOpenRescueGuide,
            fileRecoveryEnabled = fileRecoveryEnabled,
            onOpenFileRecovery = onOpenFileRecovery
        )

        if (!state.isLoading && state.devices.isNotEmpty()) {
            val haptics = rememberVeloCastHaptics()
            val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
            ExtendedFloatingActionButton(
                onClick = {
                    haptics.tick()
                    onAddDevice()
                },
                shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                icon = {
                    Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null)
                },
                text = { Text(text = stringResource(R.string.devices_add_button)) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(
                    start = Spacing.md,
                    top = Spacing.md,
                    end = Spacing.md,
                    bottom = Spacing.md + bottomOverlayPadding
                )
            )
        }
    }

    DevicesDialogs(
        state = state,
        onConfirmRename = onConfirmRename,
        onDismissRename = onDismissRename,
        onConfirmForget = onConfirmForget,
        onDismissForget = onDismissForget
    )
}

@Composable
private fun DevicesBody(
    state: DevicesUiState,
    widthSizeClass: WindowWidthSizeClass,
    onConnect: (String) -> Unit,
    onSelectDevice: (String) -> Unit,
    onOpenDetails: (String) -> Unit,
    onAddDevice: () -> Unit,
    onToggleAutoConnect: (Boolean) -> Unit,
    onStartRename: (String) -> Unit,
    onConfirmRename: (String, String) -> Unit,
    onDismissRename: () -> Unit,
    onStartForget: (String) -> Unit,
    onConfirmForget: (String) -> Unit,
    onDismissForget: () -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    onOpenPrepareCheck: (String) -> Unit,
    onOpenUnlockHelper: () -> Unit,
    onOpenRescueGuide: () -> Unit,
    fileRecoveryEnabled: Boolean,
    onOpenFileRecovery: (String) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    LaunchedEffect(state.activeError) {
        if (state.activeError != null) haptics.reject()
    }
    when {
        state.isLoading -> DevicesLoadingSkeleton()

        state.devices.isEmpty() -> DevicesEmptyState(onAddDevice, onOpenRescueGuide)

        widthSizeClass == WindowWidthSizeClass.Expanded -> ExpandedDevicesPane(
            state = state,
            onConnect = onConnect,
            onSelectDevice = onSelectDevice,
            onToggleAutoConnect = onToggleAutoConnect,
            onStartRename = onStartRename,
            onConfirmRename = onConfirmRename,
            onDismissRename = onDismissRename,
            onStartForget = onStartForget,
            onConfirmForget = onConfirmForget,
            onDismissForget = onDismissForget,
            onErrorFix = onErrorFix,
            onCopyDiagnostics = onCopyDiagnostics,
            onOpenPrepareCheck = onOpenPrepareCheck,
            onOpenUnlockHelper = onOpenUnlockHelper,
            fileRecoveryEnabled = fileRecoveryEnabled,
            onOpenFileRecovery = onOpenFileRecovery
        )

        else -> DevicesListColumn(
            state = state,
            onConnect = onConnect,
            onCardClick = onOpenDetails,
            onToggleAutoConnect = onToggleAutoConnect,
            onStartRename = onStartRename,
            onStartForget = onStartForget,
            onErrorFix = onErrorFix,
            onCopyDiagnostics = onCopyDiagnostics
        )
    }
}

@Composable
private fun DevicesEmptyState(onAddDevice: () -> Unit, onOpenRescueGuide: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            EmptyState(
                title = stringResource(R.string.devices_empty_title),
                message = stringResource(R.string.devices_empty_message),
                actionLabel = stringResource(R.string.devices_add_button),
                onActionClick = onAddDevice
            )
            TextButton(
                onClick = onOpenRescueGuide,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) { Text(text = stringResource(R.string.devices_open_rescue_guide)) }
        }
    }
}

@Composable
private fun DevicesDialogs(
    state: DevicesUiState,
    onConfirmRename: (String, String) -> Unit,
    onDismissRename: () -> Unit,
    onConfirmForget: (String) -> Unit,
    onDismissForget: () -> Unit
) {
    state.renameDialogDevice?.let { device ->
        RenameDeviceDialog(
            initialName = device.displayName,
            onConfirm = { newName -> onConfirmRename(device.id, newName) },
            onDismiss = onDismissRename
        )
    }

    state.forgetDialogDevice?.let { device ->
        ForgetDeviceDialog(
            deviceName = device.displayName,
            onConfirm = { onConfirmForget(device.id) },
            onDismiss = onDismissForget
        )
    }
}

@Composable
private fun DevicesListColumn(
    state: DevicesUiState,
    onConnect: (String) -> Unit,
    onCardClick: (String) -> Unit,
    onToggleAutoConnect: (Boolean) -> Unit,
    onStartRename: (String) -> Unit,
    onStartForget: (String) -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bottomOverlayPadding = LocalViewerBottomOverlayPadding.current
    val haptics = rememberVeloCastHaptics()
    LazyColumn(
        modifier = modifier.fillMaxSize().scrollBoundaryHaptics(haptics),
        contentPadding = PaddingValues(
            start = Spacing.md,
            top = Spacing.sm,
            end = Spacing.md,
            bottom = Spacing.xxxl + Spacing.xl + bottomOverlayPadding
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        if (state.autoConnectEnabled) {
            item(key = "auto_connect_banner") {
                AutoConnectBanner(onTurnOff = { onToggleAutoConnect(false) })
            }
        }
        state.activeError?.let { error ->
            item(key = "active_error") {
                ViewerErrorPanel(
                    error = error,
                    onFixAction = onErrorFix,
                    onCopyDiagnostics = onCopyDiagnostics
                )
            }
        }
        items(items = state.devices, key = { it.id }) { item ->
            val hint = resolveDeviceFixHint(item)
            DeviceCard(
                deviceName = item.displayName,
                modelName = item.modelName ?: stringResource(R.string.devices_unknown_model),
                lastSeenText = formatLastSeenText(item.lastSeenMs),
                status = item.status,
                fixHint = hint,
                primaryActionLabel = stringResource(R.string.action_connect),
                primaryActionEnabled = item.status != DeviceStatus.Connecting,
                onPrimaryAction = {
                    haptics.confirm()
                    onConnect(item.id)
                },
                onRename = { onStartRename(item.id) },
                onDetails = { onCardClick(item.id) },
                onForget = { onStartForget(item.id) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ExpandedDevicesPane(
    state: DevicesUiState,
    onConnect: (String) -> Unit,
    onSelectDevice: (String) -> Unit,
    onToggleAutoConnect: (Boolean) -> Unit,
    onStartRename: (String) -> Unit,
    onConfirmRename: (String, String) -> Unit,
    onDismissRename: () -> Unit,
    onStartForget: (String) -> Unit,
    onConfirmForget: (String) -> Unit,
    onDismissForget: () -> Unit,
    onErrorFix: (ErrorFixAction) -> Unit,
    onCopyDiagnostics: () -> Unit,
    onOpenPrepareCheck: (String) -> Unit,
    onOpenUnlockHelper: () -> Unit,
    fileRecoveryEnabled: Boolean,
    onOpenFileRecovery: (String) -> Unit
) {
    val selected = state.devices.firstOrNull { it.id == state.selectedDeviceId }
    Row(modifier = Modifier.fillMaxSize()) {
        DevicesListColumn(
            state = state,
            onConnect = onConnect,
            onCardClick = onSelectDevice,
            onToggleAutoConnect = onToggleAutoConnect,
            onStartRename = onStartRename,
            onStartForget = onStartForget,
            onErrorFix = onErrorFix,
            onCopyDiagnostics = onCopyDiagnostics,
            modifier = Modifier
                .weight(LIST_PANE_WEIGHT)
                .fillMaxHeight()
        )
        VerticalDivider(modifier = Modifier.fillMaxHeight())
        Box(
            modifier = Modifier
                .weight(DETAIL_PANE_WEIGHT)
                .fillMaxHeight()
        ) {
            if (selected == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(Spacing.xl),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.devices_select_detail_prompt),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                DeviceDetailsContent(
                    state = selected.toEmbeddedDetailsState(
                        state.activeError,
                        fileRecoveryEnabled
                    ),
                    onConnect = { onConnect(selected.id) },
                    onWake = {},
                    onOpenPrepareCheck = { onOpenPrepareCheck(selected.id) },
                    onOpenUnlockHelper = onOpenUnlockHelper,
                    onStartRename = { onStartRename(selected.id) },
                    onConfirmRename = { newName -> onConfirmRename(selected.id, newName) },
                    onDismissRename = onDismissRename,
                    onStartForget = { onStartForget(selected.id) },
                    onConfirmForget = { onConfirmForget(selected.id) },
                    onDismissForget = onDismissForget,
                    onErrorFix = onErrorFix,
                    onCopyDiagnostics = onCopyDiagnostics,
                    onBackToDevices = {},
                    onOpenFileRecovery = { onOpenFileRecovery(selected.id) }
                )
            }
        }
    }
}

private fun DeviceListItemUi.toEmbeddedDetailsState(
    activeError: com.mastersoft.velocast.ui.error.ViewerErrorUiModel?,
    fileRecoveryEnabled: Boolean
): DeviceDetailsUiState = DeviceDetailsUiState(
    isLoading = false,
    deviceFound = true,
    deviceId = id,
    displayName = displayName,
    modelName = modelName,
    status = status,
    method = method,
    lastSeenMs = lastSeenMs,
    unresolvedPrepareCount = unresolvedPrepareCount,
    isOffline = status == DeviceStatus.Offline,
    activeError = activeError,
    fileRecoveryEnabled = fileRecoveryEnabled
)

@Composable
private fun resolveDeviceFixHint(item: DeviceListItemUi): String? = when (item.fixHintRes) {
    R.string.devices_hint_needs_prepare ->
        stringResource(R.string.devices_hint_needs_prepare, item.unresolvedPrepareCount)

    null -> null

    else -> stringResource(item.fixHintRes)
}

@Composable
private fun AutoConnectBanner(onTurnOff: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(BannerCornerRadius),
        color = VeloCastTheme.colors.infoContainer,
        contentColor = VeloCastTheme.colors.onInfoContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.devices_auto_connect_banner),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onTurnOff,
                modifier = Modifier.defaultMinSize(
                    minWidth = Spacing.minTouchTarget,
                    minHeight = Spacing.minTouchTarget
                )
            ) {
                Text(text = stringResource(R.string.devices_auto_connect_turn_off))
            }
        }
    }
}

@Composable
private fun DevicesLoadingSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        repeat(SKELETON_CARD_COUNT) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.padding(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(SKELETON_TITLE_WIDTH_FRACTION)
                            .height(SkeletonLineHeight),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {}
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(SKELETON_BODY_WIDTH_FRACTION)
                            .height(SkeletonLineHeight),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {}
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SkeletonButtonHeight),
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {}
                }
            }
        }
    }
}
