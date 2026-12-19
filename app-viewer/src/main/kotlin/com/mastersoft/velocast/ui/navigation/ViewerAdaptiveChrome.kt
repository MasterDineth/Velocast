package com.mastersoft.velocast.ui.navigation

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.mastersoft.velocast.FeatureFlags
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import kotlin.math.abs

private val FloatingNavBorderWidth = 1.dp
private val FloatingNavIconSize = 20.dp
private val TopBarBackButtonSize = 40.dp
private val TopBarBackIconSize = 20.dp
private val DefaultBottomBarOverlayClearance = 80.dp
private const val UNSELECTED_TAB_SCALE = 0.96f
private const val PILL_SPRING_DAMPING = 0.78f
private const val PILL_STRETCH_FACTOR = 0.14f

internal val LocalViewerBottomOverlayPadding = compositionLocalOf { 0.dp }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ViewerAdaptiveScaffold(
    destination: NavDestination?,
    widthSizeClass: WindowWidthSizeClass,
    fileRecoveryEnabled: Boolean,
    isTopLevel: Boolean,
    isMirrorViewer: Boolean,
    hideTopBar: Boolean,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: () -> Unit,
    onSelectTab: (TopLevelTab) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val hasFloatingBottomBar = isTopLevel && widthSizeClass == WindowWidthSizeClass.Compact
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val context = LocalContext.current
    var bottomBarOverlayPadding by remember { mutableStateOf(DefaultBottomBarOverlayClearance) }
    val overlayDp = if (hasFloatingBottomBar) bottomBarOverlayPadding else 0.dp
    val defaultSpec = LocalBringIntoViewSpec.current
    val bottomInsetPx = with(density) { overlayDp.toPx() }
    val overlaySpec = remember(defaultSpec, bottomInsetPx) {
        if (bottomInsetPx <= 0f) {
            defaultSpec
        } else {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(
                    offset: Float,
                    size: Float,
                    containerSize: Float
                ): Float = defaultSpec.calculateScrollDistance(
                    offset,
                    size,
                    (containerSize - bottomInsetPx).coerceAtLeast(size)
                )
            }
        }
    }

    CompositionLocalProvider(
        LocalViewerBottomOverlayPadding provides overlayDp,
        LocalBringIntoViewSpec provides overlaySpec
    ) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            contentWindowInsets = if (isMirrorViewer) WindowInsets(0) else WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                if (!hideTopBar) {
                    val title = resolveTopBarTitle(destination, context)
                    ViewerTopBar(title, !isTopLevel, onNavigateBack)
                }
            },
            bottomBar = {
                if (hasFloatingBottomBar) {
                    ViewerBottomBar(
                        destination = destination,
                        fileRecoveryEnabled = fileRecoveryEnabled,
                        modifier = Modifier.onSizeChanged { size ->
                            bottomBarOverlayPadding = with(density) { size.height.toDp() }
                        },
                        onSelectTab = onSelectTab
                    )
                }
            }
        ) { innerPadding ->
            val bodyPadding =
                resolveBodyPadding(innerPadding, hasFloatingBottomBar, layoutDirection)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bodyPadding)
                    .consumeWindowInsets(bodyPadding)
            ) {
                if (isTopLevel && widthSizeClass != WindowWidthSizeClass.Compact) {
                    ViewerNavigationRail(destination, fileRecoveryEnabled, onSelectTab)
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        }
    }
}

private fun resolveBodyPadding(
    innerPadding: PaddingValues,
    hasFloatingBottomBar: Boolean,
    layoutDirection: LayoutDirection
): PaddingValues = if (hasFloatingBottomBar) {
    PaddingValues(
        start = innerPadding.calculateStartPadding(layoutDirection),
        top = innerPadding.calculateTopPadding(),
        end = innerPadding.calculateEndPadding(layoutDirection)
    )
} else {
    innerPadding
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ViewerTopBar(title: String, canNavigateBack: Boolean, onBack: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    TopAppBar(
        title = { Text(text = title) },
        navigationIcon = {
            if (canNavigateBack) {
                IconButton(
                    onClick = {
                        haptics.tick()
                        onBack()
                    },
                    modifier = Modifier.defaultMinSize(
                        minWidth = Spacing.minTouchTarget,
                        minHeight = Spacing.minTouchTarget
                    )
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(TopBarBackButtonSize)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(VeloCastIcons.ArrowBack),
                                contentDescription = stringResource(R.string.nav_back),
                                modifier = Modifier.size(TopBarBackIconSize)
                            )
                        }
                    }
                }
            }
        }
    )
}

@Composable
internal fun ViewerBottomBar(
    destination: NavDestination?,
    fileRecoveryEnabled: Boolean = FeatureFlags.FILE_RECOVERY,
    modifier: Modifier = Modifier,
    onSelectTab: (TopLevelTab) -> Unit
) {
    val tabs = visibleTopLevelTabs(fileRecoveryEnabled)
    val selectedIndex = tabs.indexOfFirst { destination.matchesTab(it) }.coerceAtLeast(0)
    val animSpec = if (VeloCastTheme.motion.reduceMotion) {
        snap<Float>()
    } else {
        spring(dampingRatio = PILL_SPRING_DAMPING, stiffness = Spring.StiffnessMediumLow)
    }
    val animatedIndex by animateFloatAsState(selectedIndex.toFloat(), animSpec, label = "navPill")
    Surface(
        modifier = modifier.fillMaxWidth().navigationBarsPadding()
            .padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.md),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(FloatingNavBorderWidth, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 0.dp
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(Spacing.xxs)) {
            val gap = Spacing.xxs
            val slotWidth = (maxWidth - gap * (tabs.size.coerceAtLeast(1) - 1)) /
                tabs.size.coerceAtLeast(1)
            val directionSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
            val stepPx = with(LocalDensity.current) { (slotWidth + gap).toPx() }
            val haptics = rememberVeloCastHaptics()
            Box(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Box(
                    modifier = Modifier.align(Alignment.CenterStart).width(slotWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = directionSign * animatedIndex * stepPx
                            val distance = abs(animatedIndex - selectedIndex).coerceIn(0f, 1f)
                            scaleX = 1f + (distance * PILL_STRETCH_FACTOR)
                        }
                        .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEach { tab ->
                        FloatingNavTabItem(
                            tab = tab,
                            selected = destination.matchesTab(tab),
                            onClick = {
                                haptics.tick()
                                onSelectTab(tab)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingNavTabItem(
    tab: TopLevelTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val reduceMotion = VeloCastTheme.motion.reduceMotion
    val colorSpec = if (reduceMotion) snap<Color>() else tween(VeloCastTheme.motion.shortDurationMs)
    val targetFg = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val contentColor by animateColorAsState(targetFg, colorSpec, label = "navTabContent")
    val scaleSpec = if (reduceMotion) {
        snap()
    } else {
        spring<Float>(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)
    }
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else UNSELECTED_TAB_SCALE,
        animationSpec = scaleSpec,
        label = "navTabScale"
    )
    Surface(
        selected = selected,
        onClick = onClick,
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = contentColor,
        modifier = modifier
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics { role = Role.Tab }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.xxs, vertical = Spacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Icon(
                painter = painterResource(tab.iconRes),
                contentDescription = null,
                modifier = Modifier.size(FloatingNavIconSize)
            )
            Text(
                text = stringResource(tab.labelRes),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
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
    val haptics = rememberVeloCastHaptics()
    NavigationRail {
        visibleTopLevelTabs(fileRecoveryEnabled).forEach { tab ->
            NavigationRailItem(
                selected = destination.matchesTab(tab),
                onClick = {
                    haptics.tick()
                    onSelectTab(tab)
                },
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
        TopLevelTab.entries.filter { it != TopLevelTab.Files }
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
    TopLevelTab.Files -> this?.hasRoute<FileRecoveryRoute>() == true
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

internal fun resolveTopBarTitle(destination: NavDestination?, context: Context): String =
    destination?.let { resolveSettingsSubRouteTitle(it, context) } ?: when {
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
