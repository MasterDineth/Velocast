package com.mastersoft.velocast.host.ui.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.host.R
import kotlinx.serialization.Serializable

/** Type-safe Compose Navigation destinations for `:app-host` (`S14`). */
@Serializable
data object FirstRunRoute

@Serializable
data class PrepareRoute(val focusItemId: String? = null)

@Serializable
data object PairingHelperRoute

@Serializable
data object StatusRoute

@Serializable
data object AdvancedRoute

@Serializable
data object HostPrivacyAndLicencesRoute

/** Top-level tabs presented in adaptive NavigationBar (Compact) / NavigationRail (Medium/Expanded). */
enum class HostTopLevelTab(
    val route: Any,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int
) {
    Status(
        route = StatusRoute,
        labelRes = R.string.host_nav_tab_status,
        iconRes = VeloCastIcons.PhoneRescue
    ),
    Prepare(
        route = PrepareRoute(),
        labelRes = R.string.host_nav_tab_prepare,
        iconRes = VeloCastIcons.CheckCircle
    ),
    Advanced(
        route = AdvancedRoute,
        labelRes = R.string.host_nav_tab_advanced,
        iconRes = VeloCastIcons.Optional
    )
}
