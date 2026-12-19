package com.mastersoft.velocast.ui.screens

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics

private const val DIVIDER_ALPHA = 0.4f
private val HubRowMinHeight = 64.dp
private val HubIconBoxSize = 40.dp
private val HubIconSize = 20.dp
private val HubChevronSize = 20.dp

/** Pure flat M3 Expressive tonal card used across Settings Hub and sub-screens. */
@Composable
internal fun SettingsExpressiveCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = 0.dp,
        content = content
    )
}

/** Subtle divider separating grouped rows inside a [SettingsExpressiveCard]. */
@Composable
internal fun SettingsSubtleDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DIVIDER_ALPHA)
    )
}

/** Grouped tonal section rendered on the Settings Hub. */
@Composable
internal fun SettingsHubGroup(@StringRes titleRes: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            text = stringResource(titleRes).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = Spacing.xxs)
                .semantics { heading() }
        )
        SettingsExpressiveCard {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

/** Presentation descriptor for a category navigation row on the Settings Hub. */
internal data class SettingsHubRowSpec(
    @DrawableRes val iconRes: Int,
    val iconContainer: Color,
    val iconTint: Color,
    val title: String,
    val subtitle: String,
    val trailingSummary: String,
    val trailingHighlight: Boolean = false,
    val trailingMonospace: Boolean = false
)

/** Interactive category navigation row (>= 64 dp height) on the Settings Hub. */
@Composable
internal fun SettingsHubRow(spec: SettingsHubRowSpec, onClick: () -> Unit) {
    val haptics = rememberVeloCastHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = HubRowMinHeight)
            .clickable(role = Role.Button) {
                haptics.tick()
                onClick()
            }
            .padding(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        SettingsHubIconBadge(spec.iconRes, spec.iconContainer, spec.iconTint)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = spec.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = spec.subtitle,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Normal),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        SettingsHubTrailing(
            summary = spec.trailingSummary,
            highlight = spec.trailingHighlight,
            monospace = spec.trailingMonospace
        )
    }
}

@Composable
private fun SettingsHubIconBadge(@DrawableRes iconRes: Int, container: Color, tint: Color) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = container,
        contentColor = tint,
        shadowElevation = 0.dp,
        modifier = Modifier.size(HubIconBoxSize)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(HubIconSize)
            )
        }
    }
}

@Composable
private fun SettingsHubTrailing(summary: String, highlight: Boolean, monospace: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xxs)
    ) {
        val baseStyle = MaterialTheme.typography.labelSmall
        Text(
            text = summary,
            style = if (monospace) baseStyle.copy(fontFamily = FontFamily.Monospace) else baseStyle,
            color = if (highlight) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(HubChevronSize)
        )
    }
}

/** Selectable option model for [SettingsChipGroup]. */
internal data class SettingsChipOption<T>(val value: T, val label: String)

/** Accessible selectable pill-chip group with >= 48 dp touch targets and tick haptics. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> SettingsChipGroup(
    label: String,
    options: List<SettingsChipOption<T>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberVeloCastHaptics()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            options.forEach { option ->
                SettingsSelectablePill(
                    label = option.label,
                    selected = option.value == selectedValue,
                    onClick = {
                        haptics.tick()
                        onSelect(option.value)
                    }
                )
            }
        }
    }
}

/** Individual flat tonal selectable pill chip (>= 48 dp height, zero drop shadow). */
@Composable
internal fun SettingsSelectablePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        shadowElevation = 0.dp,
        modifier = modifier
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            )
        }
    }
}

/** Full-width flat tonal pill action button (>= 48 dp height) with tick haptics. */
@Composable
internal fun SettingsPillActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val haptics = rememberVeloCastHaptics()
    FilledTonalButton(
        onClick = {
            haptics.tick()
            onClick()
        },
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
    ) {
        Text(text = label)
    }
}
