package com.mastersoft.velocast.ui.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.ui.viewmodel.OnboardingGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerPairingGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerPrepareGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerSessionGateway
import kotlinx.serialization.Serializable

/** Pairing method choices presented inside the Add Old Phone wizard. */
enum class PairingOption {
    QR,
    CODE,
    USB
}

/** Type-safe Compose Navigation destinations for `:app-viewer` (`S13A`). */
@Serializable
data object OnboardingRoute

@Serializable
data object DevicesRoute

@Serializable
data class AddDeviceRoute(val initialOption: String = PairingOption.QR.name)

@Serializable
data class PrepareCheckRoute(val deviceId: String)

@Serializable
data class DeviceDetailsRoute(val deviceId: String)

@Serializable
data class ConnectingRoute(val deviceId: String)

@Serializable
data class ViewerRoute(val deviceId: String)

@Serializable
data object RescueGuideRoute

@Serializable
data object SettingsRoute

@Serializable
data object DiagnosticsRoute

/** Top-level destinations hosted in the bottom NavigationBar / NavigationRail. */
enum class TopLevelTab(
    val route: Any,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int
) {
    Devices(
        route = DevicesRoute,
        labelRes = R.string.nav_tab_devices,
        iconRes = VeloCastIcons.PhoneRescue
    ),
    Guide(
        route = RescueGuideRoute,
        labelRes = R.string.nav_tab_guide,
        iconRes = VeloCastIcons.Info
    ),
    Settings(
        route = SettingsRoute,
        labelRes = R.string.nav_tab_settings,
        iconRes = R.drawable.ic_settings
    )
}

/** Dependency container injected into [ViewerNavHost] for production and Compose UI tests. */
data class ViewerAppDependencies(
    val deviceStore: DeviceStore,
    val onboardingGateway: OnboardingGateway,
    val sessionGateway: ViewerSessionGateway,
    val pairingGateway: ViewerPairingGateway,
    val prepareGateway: ViewerPrepareGateway,
    val diagnosticEntriesProvider: () -> List<DiagnosticLogEntry> = { emptyList() },
    val onOpenMirrorSurface: (String) -> Unit = {},
    val onShareDiagnostics: (List<DiagnosticLogEntry>) -> Unit = {}
)
