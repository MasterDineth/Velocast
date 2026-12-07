package com.mastersoft.velocast.host.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.designsystem.components.PrivacyAndLicencesView
import com.mastersoft.velocast.designsystem.components.PrivacyHighlightItem
import com.mastersoft.velocast.designsystem.components.ThirdPartyLicenceItem
import com.mastersoft.velocast.host.R

/** Dedicated in-app Privacy and Third-Party Licences screen for `:app-host` (`DOC-02`, `S17`). */
@Composable
fun HostPrivacyAndLicencesScreen(
    appVersion: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    PrivacyAndLicencesView(
        headerTitle = stringResource(R.string.host_privacy_licences_title),
        onBack = onBack,
        backContentDescription = stringResource(R.string.host_nav_back),
        appNameAndVersion = stringResource(R.string.host_about_version, appVersion),
        appLicenceSummary = stringResource(R.string.host_about_licence_summary),
        privacySectionTitle = stringResource(R.string.host_privacy_section_title),
        privacyItems = hostPrivacyItems(),
        licencesSectionTitle = stringResource(R.string.host_licences_section_title),
        thirdPartyLicences = hostThirdPartyLicences(),
        modifier = modifier
    )
}

@Composable
private fun hostPrivacyItems(): List<PrivacyHighlightItem> = listOf(
    PrivacyHighlightItem(
        title = stringResource(R.string.host_privacy_item_offline_title),
        body = stringResource(R.string.host_privacy_item_offline_body)
    ),
    PrivacyHighlightItem(
        title = stringResource(R.string.host_privacy_item_storage_title),
        body = stringResource(R.string.host_privacy_item_storage_body)
    ),
    PrivacyHighlightItem(
        title = stringResource(R.string.host_privacy_item_screen_title),
        body = stringResource(R.string.host_privacy_item_screen_body)
    ),
    PrivacyHighlightItem(
        title = stringResource(R.string.host_privacy_item_diagnostics_title),
        body = stringResource(R.string.host_privacy_item_diagnostics_body)
    )
)

@Composable
private fun hostThirdPartyLicences(): List<ThirdPartyLicenceItem> = listOf(
    ThirdPartyLicenceItem(
        name = stringResource(R.string.host_licence_androidx_name),
        coordinate = "androidx.core / appcompat / activity / navigation / lifecycle",
        version = "1.18.0 / 1.8.0 / 1.10.1 / 2.9.0",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.host_licence_compose_name),
        coordinate = "androidx.compose:compose-bom + material3",
        version = "2026.06.01",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.host_licence_material_name),
        coordinate = "com.google.android.material:material",
        version = "1.14.0",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.host_licence_kotlin_name),
        coordinate = "org.jetbrains.kotlinx:kotlinx-coroutines & kotlinx-serialization-json",
        version = "1.11.0 / 1.8.1",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.host_licence_hiddenapibypass_name),
        coordinate = "org.lsposed.hiddenapibypass:hiddenapibypass",
        version = "6.1",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.host_licence_shizuku_name),
        coordinate = "dev.rikka.shizuku:api & provider & aidl & shared",
        version = "13.1.5",
        licence = "MIT"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.host_licence_libsu_name),
        coordinate = "com.github.topjohnwu.libsu:core",
        version = "6.0.0",
        licence = "Apache-2.0"
    )
)
