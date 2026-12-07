package com.mastersoft.velocast.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.PrivacyAndLicencesView
import com.mastersoft.velocast.designsystem.components.PrivacyHighlightItem
import com.mastersoft.velocast.designsystem.components.ThirdPartyLicenceItem

/** Dedicated in-app Privacy and Third-Party Licences screen for `:app-viewer` (`DOC-02`, `S17`). */
@Composable
fun PrivacyAndLicencesScreen(appVersion: String, modifier: Modifier = Modifier) {
    PrivacyAndLicencesView(
        appNameAndVersion = stringResource(R.string.settings_about_version, appVersion),
        appLicenceSummary = stringResource(R.string.settings_about_licence_summary),
        privacySectionTitle = stringResource(R.string.privacy_section_title),
        privacyItems = viewerPrivacyItems(),
        licencesSectionTitle = stringResource(R.string.licences_section_title),
        thirdPartyLicences = viewerThirdPartyLicences(),
        modifier = modifier
    )
}

@Composable
private fun viewerPrivacyItems(): List<PrivacyHighlightItem> = listOf(
    PrivacyHighlightItem(
        title = stringResource(R.string.privacy_item_offline_title),
        body = stringResource(R.string.privacy_item_offline_body)
    ),
    PrivacyHighlightItem(
        title = stringResource(R.string.privacy_item_storage_title),
        body = stringResource(R.string.privacy_item_storage_body)
    ),
    PrivacyHighlightItem(
        title = stringResource(R.string.privacy_item_transport_title),
        body = stringResource(R.string.privacy_item_transport_body)
    ),
    PrivacyHighlightItem(
        title = stringResource(R.string.privacy_item_diagnostics_title),
        body = stringResource(R.string.privacy_item_diagnostics_body)
    )
)

@Composable
private fun viewerThirdPartyLicences(): List<ThirdPartyLicenceItem> = listOf(
    ThirdPartyLicenceItem(
        name = stringResource(R.string.licence_androidx_name),
        coordinate = "androidx.core / appcompat / activity / navigation / lifecycle",
        version = "1.18.0 / 1.8.0 / 1.10.1 / 2.9.0",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.licence_compose_name),
        coordinate = "androidx.compose:compose-bom + material3",
        version = "2026.06.01",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.licence_material_name),
        coordinate = "com.google.android.material:material",
        version = "1.14.0",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.licence_kotlin_name),
        coordinate = "org.jetbrains.kotlinx:kotlinx-coroutines & kotlinx-serialization-json",
        version = "1.11.0 / 1.8.1",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.licence_conscrypt_name),
        coordinate = "org.conscrypt:conscrypt-android",
        version = "2.10.0",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.licence_bouncycastle_name),
        coordinate = "org.bouncycastle:bcprov-jdk18on & bcpkix-jdk18on",
        version = "1.87",
        licence = "MIT (Bouncy Castle Licence)"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.licence_curve25519_name),
        coordinate = "io.github.andreypfau:curve25519-kotlin",
        version = "0.0.8",
        licence = "Apache-2.0"
    ),
    ThirdPartyLicenceItem(
        name = stringResource(R.string.licence_zxing_name),
        coordinate = "com.google.zxing:core",
        version = "3.5.3",
        licence = "Apache-2.0"
    )
)
