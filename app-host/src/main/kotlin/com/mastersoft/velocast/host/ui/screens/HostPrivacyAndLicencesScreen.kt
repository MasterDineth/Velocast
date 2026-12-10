package com.mastersoft.velocast.host.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.designsystem.components.PrivacyHighlightItem
import com.mastersoft.velocast.designsystem.components.ThirdPartyLicenceItem
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.designsystem.theme.scrollBoundaryHaptics
import com.mastersoft.velocast.host.R

private val ContentMaxWidth = 640.dp
private val HeroBadgeSize = 48.dp
private val HeroIconSize = 26.dp
private val PrivacyIconBoxSize = 40.dp
private val PrivacyIconSize = 20.dp
private const val DIVIDER_ALPHA = 0.4f
internal const val HOST_PRIVACY_LIST_TAG = "host_privacy_list"

/** Dedicated in-app Privacy and Third-Party Licences screen for `:app-host` (`DOC-02`, `S17`). */
@Composable
fun HostPrivacyAndLicencesScreen(appVersion: String, modifier: Modifier = Modifier) {
    val privacyItems = hostPrivacyItems()
    val thirdPartyLicences = hostThirdPartyLicences()
    val haptics = rememberVeloCastHaptics()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxSize()
                .testTag(HOST_PRIVACY_LIST_TAG)
                .scrollBoundaryHaptics(haptics),
            contentPadding = PaddingValues(
                start = Spacing.md,
                end = Spacing.md,
                top = Spacing.md,
                bottom = Spacing.xxl
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg)
        ) {
            item(key = "hero") {
                HostPrivacyHeroCard(
                    appNameAndVersion = stringResource(R.string.host_about_version, appVersion),
                    appLicenceSummary = stringResource(R.string.host_about_licence_summary)
                )
            }
            item(key = "privacy") {
                HostPrivacyGuaranteesSection(
                    sectionTitle = stringResource(R.string.host_privacy_section_title),
                    items = privacyItems
                )
            }
            item(key = "licences") {
                HostThirdPartyLicencesSection(
                    sectionTitle = stringResource(R.string.host_licences_section_title),
                    items = thirdPartyLicences
                )
            }
        }
    }
}

@Composable
private fun HostPrivacyHeroCard(appNameAndVersion: String, appLicenceSummary: String) {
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
private fun HostPrivacyGuaranteesSection(sectionTitle: String, items: List<PrivacyHighlightItem>) {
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
                    HostPrivacyGuaranteeRow(
                        iconRes = icons.getOrElse(index) { VeloCastIcons.Info },
                        item = item
                    )
                }
            }
        }
    }
}

@Composable
private fun HostPrivacyGuaranteeRow(@DrawableRes iconRes: Int, item: PrivacyHighlightItem) {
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
private fun HostThirdPartyLicencesSection(
    sectionTitle: String,
    items: List<ThirdPartyLicenceItem>
) {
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
                    HostThirdPartyLicenceRow(item = item)
                }
            }
        }
    }
}

@Composable
private fun HostThirdPartyLicenceRow(item: ThirdPartyLicenceItem) {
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
