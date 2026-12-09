package com.mastersoft.velocast.ui.navigation

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.mastersoft.velocast.FeatureFlags
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons

private val FloatingNavElevation = 6.dp
private val FloatingNavBorderWidth = 1.dp
private val FloatingNavIconSize = 20.dp
private const val FLOATING_NAV_BORDER_ALPHA = 0.6f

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
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = Spacing.md,
                end = Spacing.md,
                top = Spacing.xs,
                bottom = Spacing.md
            )
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(
                width = FloatingNavBorderWidth,
                color = MaterialTheme.colorScheme.outlineVariant.copy(
                    alpha = FLOATING_NAV_BORDER_ALPHA
                )
            ),
            shadowElevation = FloatingNavElevation
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .padding(Spacing.xxs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                visibleTopLevelTabs(fileRecoveryEnabled).forEach { tab ->
                    FloatingNavTabItem(
                        tab = tab,
                        selected = destination.matchesTab(tab),
                        onClick = { onSelectTab(tab) },
                        modifier = Modifier.weight(1f)
                    )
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
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        selected = selected,
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .defaultMinSize(minHeight = Spacing.minTouchTarget)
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
