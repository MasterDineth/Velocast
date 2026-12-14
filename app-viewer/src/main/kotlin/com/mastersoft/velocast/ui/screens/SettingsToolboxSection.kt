package com.mastersoft.velocast.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.R
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.designsystem.components.toolboxActionSpec
import com.mastersoft.velocast.designsystem.theme.Spacing
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.designsystem.theme.rememberVeloCastHaptics
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsUiState

private val ToolboxChipIconSize = 18.dp
private val ToolboxChipActionIconSize = 16.dp
private val ToolboxChevronSize = 20.dp

/**
 * Expandable Settings card allowing users to add or remove individual controls from the mirror
 * screen toolbox (`+/-` tonal toggle chips) and restore defaults.
 */
@Composable
internal fun ToolboxCustomizationSection(
    state: SettingsUiState,
    onPreferenceAction: (SettingsPreferenceAction) -> Unit
) {
    val haptics = rememberVeloCastHaptics()
    val totalCount = ToolboxAction.entries.size
    val enabledCount = state.enabledToolboxActions.size
    val isCustomized = enabledCount != totalCount

    SettingsExpressiveCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            ToolboxCustomizationHeader(
                enabledCount = enabledCount,
                totalCount = totalCount,
                isCustomized = isCustomized,
                expanded = state.toolboxExpanded,
                onToggle = {
                    haptics.tick()
                    onPreferenceAction(SettingsPreferenceAction.ToggleToolboxSection)
                }
            )
            if (state.toolboxExpanded) {
                SettingsSubtleDivider()
                ToolboxCustomizationBody(
                    enabledActions = state.enabledToolboxActions,
                    isCustomized = isCustomized,
                    onToggleAction = { action, nextEnabled ->
                        haptics.tick()
                        onPreferenceAction(
                            SettingsPreferenceAction.SetToolboxActionEnabled(action, nextEnabled)
                        )
                    },
                    onResetDefaults = {
                        haptics.tick()
                        onPreferenceAction(SettingsPreferenceAction.ResetToolboxActions)
                    }
                )
            }
        }
    }
}

@Composable
private fun ToolboxCustomizationHeader(
    enabledCount: Int,
    totalCount: Int,
    isCustomized: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val expandedState = stringResource(
        if (expanded) {
            com.mastersoft.velocast.designsystem.R.string.vc_state_expanded
        } else {
            com.mastersoft.velocast.designsystem.R.string.vc_state_collapsed
        }
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = expandedState }
            .padding(Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs)
        ) {
            Text(
                text = stringResource(R.string.settings_toolbox_section),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.settings_toolbox_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        ToolboxCountBadge(
            enabledCount = enabledCount,
            totalCount = totalCount,
            isCustomized = isCustomized
        )
        Icon(
            painter = painterResource(
                if (expanded) VeloCastIcons.ExpandLess else VeloCastIcons.ExpandMore
            ),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(ToolboxChevronSize)
        )
    }
}

@Composable
private fun ToolboxCountBadge(enabledCount: Int, totalCount: Int, isCustomized: Boolean) {
    Surface(
        shape = CircleShape,
        color = if (isCustomized) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (isCustomized) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    ) {
        Text(
            text = stringResource(R.string.settings_toolbox_count, enabledCount, totalCount),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xxs)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolboxCustomizationBody(
    enabledActions: Set<ToolboxAction>,
    isCustomized: Boolean,
    onToggleAction: (ToolboxAction, Boolean) -> Unit,
    onResetDefaults: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            ToolboxAction.entries.forEach { action ->
                val enabled = action in enabledActions
                ToolboxActionToggleChip(
                    action = action,
                    enabled = enabled,
                    onClick = { onToggleAction(action, !enabled) }
                )
            }
        }
        Text(
            text = stringResource(R.string.settings_toolbox_disconnect_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(
            onClick = onResetDefaults,
            enabled = isCustomized,
            shape = CircleShape,
            modifier = Modifier.defaultMinSize(
                minWidth = Spacing.minTouchTarget,
                minHeight = Spacing.minTouchTarget
            )
        ) {
            Text(text = stringResource(R.string.settings_toolbox_reset))
        }
    }
}

@Composable
private fun ToolboxActionToggleChip(action: ToolboxAction, enabled: Boolean, onClick: () -> Unit) {
    val spec = toolboxActionSpec(action, isAudioMuted = false)
    val label = stringResource(spec.labelRes)
    val stateDesc = stringResource(
        if (enabled) {
            R.string.settings_toolbox_action_added
        } else {
            R.string.settings_toolbox_action_removed
        }
    )
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (enabled) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (enabled) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier
            .defaultMinSize(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
            .semantics {
                toggleableState = ToggleableState(enabled)
                stateDescription = stateDesc
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(spec.iconRes),
                contentDescription = null,
                modifier = Modifier.size(ToolboxChipIconSize)
            )
            Text(text = label, style = MaterialTheme.typography.labelLarge)
            Icon(
                painter = painterResource(
                    if (enabled) VeloCastIcons.Remove else VeloCastIcons.Add
                ),
                contentDescription = null,
                modifier = Modifier.size(ToolboxChipActionIconSize)
            )
        }
    }
}
