package com.mastersoft.velocast.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.PrivacyHighlightItem
import com.mastersoft.velocast.designsystem.components.ThirdPartyLicenceItem
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics

private val ContentMaxWidth = 640.dp
private val HeroBadgeSize = 48.dp
private val HeroIconSize = 26.dp
private val PrivacyIconBoxSize = 40.dp
private val PrivacyIconSize = 20.dp
private const val DIVIDER_ALPHA = 0.4f

/** Dedicated in-app Privacy and Third-Party Licences screen for `:app-viewer` (`DOC-02`, `S17`). */
@Composable
fun PrivacyAndLicencesScreen(appVersion: String, modifier: Modifier = Modifier) {
    val privacyItems = viewerPrivacyItems()
    val thirdPartyLicences = viewerThirdPartyLicences()
    val haptics = rememberVeloCastHaptics()

    Column(
        modifier = modifier
            .fillMaxSize()
            .scrollBoundaryHaptics(haptics)
            .verticalScroll(rememberScrollState())
            .padding(
                start = Spacing.md,
                end = Spacing.md,
                top = Spacing.md,
                bottom = Spacing.xxl
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg)
        ) {
            PrivacyHeroCard(
                appNameAndVersion = stringResource(R.string.settings_about_version, appVersion),
                appLicenceSummary = stringResource(R.string.settings_about_licence_summary)
            )
            PrivacyGuaranteesSection(
                sectionTitle = stringResource(R.string.privacy_section_title),
                items = privacyItems
            )
            ThirdPartyLicencesSection(
                sectionTitle = stringResource(R.string.licences_section_title),
                items = thirdPartyLicences
            )
        }
    }
}

@Composable
private fun PrivacyHeroCard(appNameAndVersion: String, appLicenceSummary: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(HeroBadgeSize)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(VeloCastIcons.CheckCircle),
                            contentDescription = null,
                            modifier = Modifier.size(HeroIconSize)
                        )
                    }
                }
                Text(
                    text = appNameAndVersion,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
            }
            Text(
                text = appLicenceSummary,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun PrivacyGuaranteesSection(sectionTitle: String, items: List<PrivacyHighlightItem>) {
    val icons = listOf(
        VeloCastIcons.CloudOff,
        VeloCastIcons.CheckCircle,
        VeloCastIcons.Info,
        VeloCastIcons.ScreenOff
    )
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            text = sectionTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() }
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column {
                items.forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(
                                alpha = DIVIDER_ALPHA
                            )
                        )
                    }
                    PrivacyGuaranteeRow(
                        iconRes = icons.getOrElse(index) { VeloCastIcons.Info },
                        item = item
                    )
                }
            }
        }
    }
}

@Composable
private fun PrivacyGuaranteeRow(@DrawableRes iconRes: Int, item: PrivacyHighlightItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(PrivacyIconBoxSize)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(PrivacyIconSize)
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = item.body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ThirdPartyLicencesSection(sectionTitle: String, items: List<ThirdPartyLicenceItem>) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = sectionTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ) {
                Text(
                    text = items.size.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs)
                )
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column {
                items.forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(
                                alpha = DIVIDER_ALPHA
                            )
                        )
                    }
                    ThirdPartyLicenceRow(item = item)
                }
            }
        }
    }
}

@Composable
private fun ThirdPartyLicenceRow(item: ThirdPartyLicenceItem) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
    ) {
        Text(
            text = "${item.name} (${item.version})",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = item.coordinate,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = Spacing.xxs)
        ) {
            Text(
                text = item.licence,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs)
            )
        }
    }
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
